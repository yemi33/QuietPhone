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
    private var needsReset = false

    @Synchronized
    override fun reconcileConsent(consent: TelemetryConsent, explicitGrant: Boolean): Boolean {
        if (consent != TelemetryConsent.GRANTED) {
            val sdk = analytics ?: return true
            needsReset = true
            return stopCollection(sdk)
        }

        return updateSdk("enable") {
            val firstActivation = analytics == null
            // The auto-init provider is removed; only a current grant can start Firebase.
            val sdk = analytics ?: run {
                if (FirebaseApp.initializeApp(context) == null) {
                    Log.e("QuietPhone", "Cannot enable telemetry: Firebase configuration is unavailable")
                    return false
                }
                FirebaseAnalytics.getInstance(context).also { analytics = it }
            }
            // An earlier process may have died after persisting denial but before the SDK reset.
            if ((firstActivation && explicitGrant) || needsReset) {
                if (!stopCollection(sdk) || !resetAfterDenial()) return false
            }
            sdk.setAnalyticsCollectionEnabled(true)
            sdk.setConsent(consentSettings(ConsentStatus.GRANTED))
            sdk.setUserProperty("qp_schema", TELEMETRY_SCHEMA_VERSION.toString())
            sdk.setUserProperty("qp_build", BuildConfig.VERSION_CODE.toString())
        }
    }

    @Synchronized
    override fun resetAfterDenial(): Boolean {
        val sdk = analytics ?: return true
        return updateSdk("reset") { sdk.resetAnalyticsData() }.also { needsReset = !it }
    }

    @Synchronized
    override fun send(payload: TelemetryPayload, isCurrent: () -> Boolean) {
        val params = Bundle().apply {
            payload.strings.forEach { (key, value) -> putString(key, value) }
            payload.integers.forEach { (key, value) -> putLong(key, value.toLong()) }
        }
        // Check the generation under the same lock as Firebase collection changes.
        if (isCurrent()) checkNotNull(analytics).logEvent(payload.name, params)
    }

    private fun stopCollection(sdk: FirebaseAnalytics): Boolean {
        val disabled = updateSdk("disable") { sdk.setAnalyticsCollectionEnabled(false) }
        val denied = updateSdk("deny") { sdk.setConsent(consentSettings(ConsentStatus.DENIED)) }
        return disabled && denied
    }

    private inline fun updateSdk(operation: String, action: () -> Unit): Boolean = try {
        action()
        true
    } catch (_: RuntimeException) {
        Log.e("QuietPhone", "Could not $operation Firebase Analytics")
        false
    }

    private fun consentSettings(analyticsStorage: ConsentStatus) = mapOf(
        ConsentType.ANALYTICS_STORAGE to analyticsStorage,
        ConsentType.AD_STORAGE to ConsentStatus.DENIED,
        ConsentType.AD_USER_DATA to ConsentStatus.DENIED,
        ConsentType.AD_PERSONALIZATION to ConsentStatus.DENIED,
    )
}
