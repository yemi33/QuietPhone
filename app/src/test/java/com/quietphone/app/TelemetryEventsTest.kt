package com.quietphone.app

import com.quietphone.app.TelemetryEvent.*
import org.junit.Assert.*
import org.junit.Test

class TelemetryEventsTest {
    @Test fun completeCatalogueUsesOnlyApprovedNamesAndParameters() {
        val catalogue = mapOf(
            AnalyticsEnabled(ConsentSource.SETUP) to expected("analytics_enabled", "source" to "setup"),
            AppState(AppVisibility.FOREGROUND) to expected("app_state", "state" to "foreground"),
            SetupStep(SetupMilestone.PIN_SAVED, SetupResult.COMPLETED) to expected("setup_step", "step" to "pin_saved", "result" to "completed"),
            Permission(PermissionKind.SECURE_SETTINGS, PermissionState.REVOKED) to expected("permission", "permission" to "secure_settings", "state" to "revoked"),
            GuardState(GuardStatus.CONNECTED, GuardSource.VPN_CHECK) to expected("guard_state", "state" to "connected", "source" to "vpn_check"),
            CoverShown(CoverReason.FLOATING_OVERLAY, CoverSurface.PATCH, CountBucket.TWO_FIVE) to expected(
                "cover_shown", "reason" to "floating_overlay", "surface" to "patch", "count_bucket" to "two_five",
            ),
            CoverAction(CoverReason.HOME_TAKEOVER, CoverButton.RESTORE_HOME) to expected("cover_action", "reason" to "home_takeover", "action" to "restore_home"),
            FamilyUnlock(UnlockResult.LOCKED_OUT) to expected("family_unlock", "result" to "locked_out"),
            FamilyClosed(FamilyCloseReason.BACKGROUND) to expected("family_closed", "reason" to "background"),
            UnlockWindow(UnlockTarget.INSTALLS, WindowAction.RELOCKED) to expected("unlock_window", "target" to "installs", "action" to "relocked"),
            SettingChanged(Setting.ALLOWED_SITE, SettingState.ADDED) to expected("setting_changed", "setting" to "allowed_site", "state" to "added"),
            PaymentDetected(PaymentSource.CARD_FORM) to expected("payment_detected", "source" to "card_form"),
            AlertOutcome(AlertKind.INSTALL_TRY, AlertStage.RESULT, AlertResult.SENT_CALLBACK, AlertAttempt.SECOND) to expected(
                "alert_outcome", "kind" to "install_try", "stage" to "result", "result" to "sent_callback", number = "attempt" to 2,
            ),
            Cleanup(CleanupAction.FINISHED, CountBucket.SIX_PLUS) to expected("cleanup", "action" to "finished", "count_bucket" to "six_plus"),
            Removal(RemovalSource.GUIDED, RemovalResult.REMOVED) to expected("removal", "source" to "guided", "result" to "removed"),
            InstallObserved(InstallSource.CATCH_UP, InstallRisk.CHECK) to expected("install_observed", "source" to "catch_up", "risk" to "check"),
            ProtectionState(ProtectionComponent.VPN, ProtectionStatus.STARTED) to expected("protection_state", "component" to "vpn", "state" to "started"),
            GuardFailure(GuardOperation.OVERLAY_UPDATE, true, GuardFailureCode.WINDOW_UNAVAILABLE) to expected(
                "guard_failure", "operation" to "overlay_update", "code" to "window_unavailable", number = "recoverable" to 1,
            ),
            TelemetryEvent.Error(ErrorComponent.LIST_UPDATE, ErrorCode.NETWORK) to expected("error", "component" to "list_update", "code" to "network"),
        )
        val cases = TelemetryEvent::class.java.declaredClasses.filter(TelemetryEvent::class.java::isAssignableFrom)
        assertEquals(cases.toSet(), catalogue.keys.map { it.javaClass }.toSet())
        assertTrue(catalogue.size < 25)
        assertEquals(catalogue.size, catalogue.values.map { it.name }.toSet().size)
        for ((event, expected) in catalogue) {
            assertEquals(expected, event.toPayload())
            val constructor = event.javaClass.constructors.single { !it.isSynthetic }
            val dimensions = constructor.parameterTypes.map {
                when {
                    it.isEnum -> requireNotNull(it.enumConstants).toList()
                    it == Boolean::class.javaPrimitiveType -> listOf(true, false)
                    else -> throw AssertionError("Non-allow-listed event constructor argument: $it")
                }
            }
            val combinations = dimensions.fold(listOf(emptyList<Any>())) { combinations, values ->
                combinations.flatMap { prefix -> values.map { prefix + it } }
            }
            for (arguments in combinations) {
                val eventCase = requireNotNull(TelemetryEvent::class.java.cast(constructor.newInstance(*arguments.toTypedArray())))
                val payload = eventCase.toPayload()
                assertEquals(expected.name, payload.name)
                assertTrue(payload.name.startsWith("qp_"))
                val keys = payload.strings.keys + payload.integers.keys
                assertTrue(keys.size < 10)
                assertEquals(payload.strings.size + payload.integers.size, keys.size)
                (keys + payload.name).forEach(::assertValidName)
                assertEquals(1, payload.integers["schema_version"])
                assertTrue(payload.strings.values.all { it.length <= 100 && lowerSnakeCase.matches(it) })
                assertTrue(payload.integers.values.all { it in 0..3 })
            }
        }
    }

    @Test fun unknownInputsHaveOnlyAnExplicitFixedFallback() {
        assertThrows(IllegalArgumentException::class.java) { GuardFailureCode.valueOf("com.example.PrivateException") }
        assertThrows(IllegalArgumentException::class.java) { AlertKind.valueOf("com.example.PrivateApp") }
        assertEquals(
            expected("guard_failure", "operation" to "scan", "code" to "unknown", number = "recoverable" to 0),
            GuardFailure(GuardOperation.SCAN, recoverable = false).toPayload(),
        )
        assertEquals(
            expected("error", "component" to "vpn", "code" to "unknown"),
            TelemetryEvent.Error(ErrorComponent.VPN).toPayload(),
        )
        assertEquals(
            expected("alert_outcome", "kind" to "unknown", "stage" to "result", "result" to "unknown"),
            AlertOutcome(AlertKind.UNKNOWN, AlertStage.RESULT, AlertResult.UNKNOWN).toPayload(),
        )
    }

    @Test fun countBucketsDoNotTransmitExactCounts() {
        val cases = mapOf(0 to "zero", 1 to "one", 2 to "two_five", 5 to "two_five", 6 to "six_plus", Int.MAX_VALUE to "six_plus")
        for ((count, bucket) in cases) {
            val event = Cleanup(CleanupAction.STARTED, CountBucket.fromCount(count))
            assertEquals(expected("cleanup", "action" to "started", "count_bucket" to bucket), event.toPayload())
        }
        assertThrows(IllegalArgumentException::class.java) { CountBucket.fromCount(-1) }
    }

    private fun expected(
        name: String,
        vararg strings: Pair<String, String>,
        number: Pair<String, Int>? = null,
    ) = TelemetryPayload("qp_$name", strings.toMap(), mapOf("schema_version" to 1) + listOfNotNull(number))

    private val lowerSnakeCase = Regex("[a-z][a-z0-9]*(?:_[a-z0-9]+)*")

    private fun assertValidName(name: String) {
        assertTrue(name.length <= 40 && lowerSnakeCase.matches(name))
        assertFalse(listOf("firebase_", "google_", "ga_").any(name::startsWith))
    }
}
