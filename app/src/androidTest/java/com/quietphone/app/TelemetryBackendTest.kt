package com.quietphone.app

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.VpnService
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import androidx.test.rule.ServiceTestRule
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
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

    private fun assertMeasurementOff(event: TelemetryEvent) {
        assertTrue(context.applicationContext is QuietPhoneApp)
        assertEquals(TelemetryConsent.UNKNOWN, TelemetryConsentStore.open(context).read())
        ProcessTelemetry.record(event)
        InstrumentationRegistry.getInstrumentation().waitForIdleSync()
        // On fresh app data the pinned SDK must not create its measurement state or event queue.
        assertFalse(File(context.dataDir, "shared_prefs/com.google.android.gms.measurement.prefs.xml").exists())
        assertFalse(context.getDatabasePath("google_app_measurement_local.db").exists())
    }
}
