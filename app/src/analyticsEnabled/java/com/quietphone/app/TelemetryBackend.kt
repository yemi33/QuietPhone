package com.quietphone.app

import android.content.Context
import android.os.Bundle
import android.util.Log
import com.google.firebase.FirebaseApp
import com.google.firebase.analytics.FirebaseAnalytics
import com.google.firebase.analytics.FirebaseAnalytics.ConsentStatus
import com.google.firebase.analytics.FirebaseAnalytics.ConsentType

internal fun createTelemetryBackend(context: Context): TelemetrySink = TelemetryBackend(context.applicationContext)

private class TelemetryBackend(private val context: Context) : TelemetrySink {
    private var analytics: FirebaseAnalytics? = null

    override fun reconcileConsent(consent: TelemetryConsent): Boolean {
        if (consent != TelemetryConsent.GRANTED) {
            analytics?.let {
                it.setAnalyticsCollectionEnabled(false)
                it.setConsent(consentSettings(ConsentStatus.DENIED))
                it.resetAnalyticsData()
            }
            return true
        }

        // The manifest removes Firebase's auto-init provider, so only a current grant can start it.
        if (FirebaseApp.initializeApp(context) == null) {
            Log.e("QuietPhone", "Cannot enable telemetry: Firebase configuration is unavailable")
            return false
        }
        val sdk = FirebaseAnalytics.getInstance(context)
        analytics = sdk
        sdk.setConsent(consentSettings(ConsentStatus.GRANTED))
        sdk.setAnalyticsCollectionEnabled(true)
        sdk.setUserProperty("qp_schema", TELEMETRY_SCHEMA_VERSION.toString())
        sdk.setUserProperty("qp_build", BuildConfig.VERSION_CODE.toString())
        return true
    }

    override fun send(payload: TelemetryPayload) {
        val params = Bundle().apply {
            payload.strings.forEach { (key, value) -> putString(key, value) }
            payload.integers.forEach { (key, value) -> putLong(key, value.toLong()) }
        }
        checkNotNull(analytics).logEvent(payload.name, params)
    }

    private fun consentSettings(analyticsStorage: ConsentStatus) = mapOf(
        ConsentType.ANALYTICS_STORAGE to analyticsStorage,
        ConsentType.AD_STORAGE to ConsentStatus.DENIED,
        ConsentType.AD_USER_DATA to ConsentStatus.DENIED,
        ConsentType.AD_PERSONALIZATION to ConsentStatus.DENIED,
    )
}
