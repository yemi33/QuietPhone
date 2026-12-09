package com.quietphone.app

import android.app.job.JobInfo
import android.app.job.JobScheduler
import android.content.BroadcastReceiver
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.VpnService
import android.os.PersistableBundle
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import androidx.test.rule.ServiceTestRule
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

@RunWith(AndroidJUnit4::class)
class TelemetryBackendTest {
    @get:Rule val service = ServiceTestRule()
    private val context = InstrumentationRegistry.getInstrumentation().targetContext

    @Test fun activityEntryPointDoesNotStartMeasurementBeforeConsent() {
        ActivityScenario.launch(MainActivity::class.java).use {
            assertMeasurementOff(TelemetryEvent.AppState(TelemetryEvent.AppVisibility.FOREGROUND))
        }
    }

    @Test fun vpnServiceEntryPointDoesNotStartMeasurementBeforeConsent() {
        service.bindService(Intent(context, AdBlockService::class.java).setAction(VpnService.SERVICE_INTERFACE))
        assertMeasurementOff(TelemetryEvent.ProtectionState(
            TelemetryEvent.ProtectionComponent.VPN, TelemetryEvent.ProtectionStatus.STARTED,
        ))
    }

    @Test fun receiverEntryPointDoesNotStartMeasurementBeforeConsent() {
        val delivered = CountDownLatch(1)
        context.sendOrderedBroadcast(Intent(context, SmsResult::class.java), null, object : BroadcastReceiver() {
            override fun onReceive(context: Context, intent: Intent) {
                delivered.countDown()
            }
        }, null, 0, null, null)
        assertTrue("SMS result receiver broadcast did not finish", delivered.await(5, TimeUnit.SECONDS))
        assertMeasurementOff(TelemetryEvent.AppState(TelemetryEvent.AppVisibility.BACKGROUND))
    }

    @Test fun installedManifestDeniesCollectionAndDisablesFirebaseAutoInit() {
        val pm = context.packageManager
        @Suppress("DEPRECATION")
        val app = pm.getApplicationInfo(context.packageName, PackageManager.GET_META_DATA)
        @Suppress("DEPRECATION")
        val permissions = pm.getPackageInfo(context.packageName, PackageManager.GET_PERMISSIONS).requestedPermissions.orEmpty()
        assertEquals(QuietPhoneApp::class.java.name, app.className)
        assertNull(pm.resolveContentProvider("${context.packageName}.firebaseinitprovider", 0))
        assertFalse("com.google.android.gms.permission.AD_ID" in permissions)
        assertFalse("android.permission.ACCESS_ADSERVICES_AD_ID" in permissions)
        assertUploadComponentsEnabled(false)
        for (key in listOf(
            "firebase_analytics_collection_enabled",
            "google_analytics_default_allow_analytics_storage",
            "google_analytics_default_allow_ad_storage",
            "google_analytics_default_allow_ad_user_data",
            "google_analytics_default_allow_ad_personalization_signals",
            "google_analytics_adid_collection_enabled",
            "google_analytics_automatic_screen_reporting_enabled",
        )) {
            if (BuildConfig.QP_ANALYTICS) {
                assertEquals(key, false, app.metaData?.getBoolean(key, true))
            } else {
                assertFalse(key, app.metaData?.containsKey(key) == true)
            }
        }
    }

    @Test fun revokingConsentCancelsAPendingMeasurementJob() {
        assumeRestartPhase("revoke")
        assertTrue(ProcessTelemetry.setConsent(TelemetryConsent.GRANTED))
        assertUploadComponentsEnabled(true)

        // Model the pinned SDK's on-disk grant without depending on SDK workers or Play Services.
        previousMeasurementPreferences().writeText("""
            <map>
                <boolean name="measurement_enabled" value="true" />
                <boolean name="measurement_enabled_from_api" value="true" />
                <string name="consent_settings">G101</string>
                <int name="consent_source" value="-20" />
            </map>
        """.trimIndent())

        val scheduler = context.getSystemService(JobScheduler::class.java)
        val upload = JobInfo.Builder(measurementJobId(), measurementComponent("AppMeasurementJobService"))
            .setMinimumLatency(TimeUnit.HOURS.toMillis(1))
            .setExtras(PersistableBundle().apply { putString("action", "com.google.android.gms.measurement.UPLOAD") })
            .build()
        assertEquals(JobScheduler.RESULT_SUCCESS, scheduler.schedule(upload))
        assertEquals(upload.service, scheduler.getPendingJob(upload.id)?.service)

        assertTrue(ProcessTelemetry.setConsent(TelemetryConsent.DENIED))
        assertEquals(TelemetryConsent.DENIED, TelemetryConsentStore.open(context).read())
        assertUploadComponentsEnabled(false)
        assertNull(scheduler.getPendingJob(upload.id))
    }

    @Test fun coldStartWithDenialLeavesStaleSdkGrantInert() {
        assumeRestartPhase("restart")
        assertEquals(TelemetryConsent.DENIED, TelemetryConsentStore.open(context).read())
        assertEquals(previousMeasurementPreferences().readText(), measurementPreferences().readText())
        assertUploadComponentsEnabled(false)
        assertNull(context.getSystemService(JobScheduler::class.java).getPendingJob(measurementJobId()))
    }

    private fun assumeRestartPhase(phase: String) {
        assumeTrue(BuildConfig.QP_ANALYTICS && InstrumentationRegistry.getArguments().getString("telemetryRestartPhase") == phase)
    }

    private fun assertUploadComponentsEnabled(expected: Boolean) {
        val pm = context.packageManager
        for (name in listOf("AppMeasurementJobService", "AppMeasurementService")) {
            val intent = Intent().setComponent(measurementComponent(name))
            assertEquals(name, expected, pm.queryIntentServices(intent, 0).isNotEmpty())
        }
        val receiver = Intent().setComponent(measurementComponent("AppMeasurementReceiver"))
        assertEquals("AppMeasurementReceiver", expected, pm.queryBroadcastReceivers(receiver, 0).isNotEmpty())
    }

    private fun measurementComponent(name: String) =
        ComponentName(context.packageName, "com.google.android.gms.measurement.$name")

    private fun measurementJobId() = "measurement${context.packageName}".hashCode()
    private fun measurementPreferences() = File(context.dataDir, "shared_prefs/com.google.android.gms.measurement.prefs.xml")
    private fun previousMeasurementPreferences() = File(context.filesDir, "measurement-before-revoke.xml")

    private fun assertMeasurementOff(event: TelemetryEvent) {
        assertTrue(context.applicationContext is QuietPhoneApp)
        assertEquals(TelemetryConsent.UNKNOWN, TelemetryConsentStore.open(context).read())
        ProcessTelemetry.record(event)
        InstrumentationRegistry.getInstrumentation().waitForIdleSync()
        // On fresh app data the pinned SDK must not create its measurement state or event queue.
        assertFalse(measurementPreferences().exists())
        assertFalse(context.getDatabasePath("google_app_measurement_local.db").exists())
    }
}
