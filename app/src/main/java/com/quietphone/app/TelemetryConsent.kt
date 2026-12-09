package com.quietphone.app

import android.content.Context
import android.content.SharedPreferences
import java.util.logging.Logger

internal enum class TelemetryConsent { UNKNOWN, DENIED, GRANTED }

internal class TelemetryConsentStore(private val preferences: SharedPreferences) {
    fun read(): TelemetryConsent {
        val values = try {
            preferences.all
        } catch (_: RuntimeException) {
            log.warning("Could not read telemetry consent")
            return TelemetryConsent.UNKNOWN
        }
        if (values[VERSION] != DISCLOSURE_VERSION) return TelemetryConsent.UNKNOWN
        return when (values[STATE]) {
            "granted" -> TelemetryConsent.GRANTED
            "denied" -> TelemetryConsent.DENIED
            else -> TelemetryConsent.UNKNOWN
        }
    }

    fun write(consent: TelemetryConsent): Boolean {
        if (commit { putString(STATE, consent.name.lowercase()).putInt(VERSION, DISCLOSURE_VERSION) }) return true

        log.warning("Could not persist telemetry consent; clearing stored state")
        // A failed commit can still update SharedPreferences' in-memory state.
        if (!commit { remove(STATE).remove(VERSION) }) log.warning("Could not clear stored telemetry consent")
        return false
    }

    private fun commit(change: SharedPreferences.Editor.() -> SharedPreferences.Editor): Boolean = try {
        preferences.edit().change().commit()
    } catch (_: RuntimeException) {
        false
    }

    companion object {
        const val DISCLOSURE_VERSION = 1
        private const val FILE_NAME = "quiet_telemetry_consent"
        private const val STATE = "consent"
        private const val VERSION = "disclosure_version"
        private val log = Logger.getLogger("QuietPhone")

        fun open(context: Context): TelemetryConsentStore =
            TelemetryConsentStore(context.getSharedPreferences(FILE_NAME, Context.MODE_PRIVATE))
    }
}
