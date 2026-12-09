package com.quietphone.app

import android.app.job.JobScheduler
import android.content.ComponentName
import android.content.Context
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import android.util.Log
import com.google.android.gms.measurement.AppMeasurementJobService
import com.google.android.gms.measurement.AppMeasurementReceiver
import com.google.android.gms.measurement.AppMeasurementService
import com.google.firebase.FirebaseApp
import com.google.firebase.analytics.FirebaseAnalytics
import com.google.firebase.analytics.FirebaseAnalytics.ConsentStatus
import com.google.firebase.analytics.FirebaseAnalytics.ConsentType

internal fun createTelemetryBackend(context: Context): TelemetrySink = TelemetryBackend(context.applicationContext)

private class TelemetryBackend(private val context: Context) : TelemetrySink {
    private val uploadJob = ComponentName(context, AppMeasurementJobService::class.java)
    private val uploadComponents = listOf(
        uploadJob,
        ComponentName(context, AppMeasurementService::class.java),
        ComponentName(context, AppMeasurementReceiver::class.java),
    )
    @Volatile private var analytics: FirebaseAnalytics? = null

    override fun reconcileConsent(consent: TelemetryConsent): Boolean {
        if (consent != TelemetryConsent.GRANTED) {
            val sdk = analytics
            analytics = null
            // Android must stop dispatching upload work before the dispatcher persists denial.
            stopUploadComponents()
            sdk?.let {
                it.setAnalyticsCollectionEnabled(false)
                it.setConsent(consentSettings(ConsentStatus.DENIED))
                it.resetAnalyticsData()
            }
            return true
        }

        setUploadComponentsEnabled(true)
        if (FirebaseApp.initializeApp(context) == null) {
            stopUploadComponents()
            Log.e("QuietPhone", "Cannot enable telemetry: Firebase configuration is unavailable")
            return false
        }
        val sdk = FirebaseAnalytics.getInstance(context)
        sdk.setConsent(consentSettings(ConsentStatus.GRANTED))
        sdk.setAnalyticsCollectionEnabled(true)
        sdk.setUserProperty("qp_schema", TELEMETRY_SCHEMA_VERSION.toString())
        sdk.setUserProperty("qp_build", BuildConfig.VERSION_CODE.toString())
        analytics = sdk
        return true
    }

    private fun stopUploadComponents() {
        setUploadComponentsEnabled(false)
        val scheduler = context.getSystemService(JobScheduler::class.java)
        scheduler.allPendingJobs.forEach { job ->
            if (job.service == uploadJob) scheduler.cancel(job.id)
        }
    }

    private fun setUploadComponentsEnabled(enabled: Boolean) {
        val pm = context.packageManager
        val state = if (enabled) PackageManager.COMPONENT_ENABLED_STATE_ENABLED
            else PackageManager.COMPONENT_ENABLED_STATE_DISABLED
        val flags = PackageManager.DONT_KILL_APP or
            if (!enabled && Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) PackageManager.SYNCHRONOUS else 0
        for (component in uploadComponents) {
            val overridden = pm.getComponentEnabledSetting(component) == PackageManager.COMPONENT_ENABLED_STATE_ENABLED
            // The manifest default is disabled; do not write overrides for a fresh install.
            if (overridden != enabled) pm.setComponentEnabledSetting(component, state, flags)
        }
    }

    override fun send(payload: TelemetryPayload) {
        val sdk = analytics ?: return
        val params = Bundle().apply {
            payload.strings.forEach { (key, value) -> putString(key, value) }
            payload.integers.forEach { (key, value) -> putLong(key, value.toLong()) }
        }
        sdk.logEvent(payload.name, params)
    }

    private fun consentSettings(analyticsStorage: ConsentStatus) = mapOf(
        ConsentType.ANALYTICS_STORAGE to analyticsStorage,
        ConsentType.AD_STORAGE to ConsentStatus.DENIED,
        ConsentType.AD_USER_DATA to ConsentStatus.DENIED,
        ConsentType.AD_PERSONALIZATION to ConsentStatus.DENIED,
    )
}
