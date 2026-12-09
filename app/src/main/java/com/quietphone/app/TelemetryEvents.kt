package com.quietphone.app

sealed interface TelemetryEvent {
    data class AnalyticsEnabled(val source: ConsentSource) : TelemetryEvent
    data class AppState(val state: AppVisibility) : TelemetryEvent
    data class SetupStep(val step: SetupMilestone, val result: SetupResult) : TelemetryEvent
    data class Permission(val permission: PermissionKind, val state: PermissionState) : TelemetryEvent
    data class GuardState(val state: GuardStatus, val source: GuardSource) : TelemetryEvent
    data class CoverShown(val reason: CoverReason, val surface: CoverSurface, val count: CountBucket) : TelemetryEvent
    data class CoverAction(val reason: CoverReason, val action: CoverButton) : TelemetryEvent
    data class FamilyUnlock(val result: UnlockResult) : TelemetryEvent
    data class FamilyClosed(val reason: FamilyCloseReason) : TelemetryEvent
    data class UnlockWindow(val target: UnlockTarget, val action: WindowAction) : TelemetryEvent
    data class SettingChanged(val setting: Setting, val state: SettingState) : TelemetryEvent
    data class PaymentDetected(val source: PaymentSource) : TelemetryEvent
    data class AlertOutcome(
        val kind: AlertKind,
        val stage: AlertStage,
        val result: AlertResult,
        val attempt: AlertAttempt? = null,
    ) : TelemetryEvent
    data class Cleanup(val action: CleanupAction, val count: CountBucket) : TelemetryEvent
    data class Removal(val source: RemovalSource, val result: RemovalResult) : TelemetryEvent
    data class InstallObserved(val source: InstallSource, val risk: InstallRisk) : TelemetryEvent
    data class ProtectionState(val component: ProtectionComponent, val state: ProtectionStatus) : TelemetryEvent
    data class GuardFailure(
        val operation: GuardOperation,
        val recoverable: Boolean,
        val code: GuardFailureCode = GuardFailureCode.UNKNOWN,
    ) : TelemetryEvent
    data class Error(val component: ErrorComponent, val code: ErrorCode = ErrorCode.UNKNOWN) : TelemetryEvent

    enum class ConsentSource { SETUP, PRIVACY, FAMILY }
    enum class AppVisibility { FOREGROUND, BACKGROUND }
    enum class SetupMilestone { STARTED, PIN_SAVED, PROTECTION_READY }
    enum class SetupResult { SHOWN, COMPLETED }
    enum class PermissionKind { ACCESSIBILITY, VPN, NOTIFICATIONS, SMS, USAGE, SECURE_SETTINGS }
    enum class PermissionState { REQUESTED, GRANTED, DENIED, REVOKED }
    enum class GuardStatus { CONNECTED, INTERRUPTED, DISCONNECTED, UNAVAILABLE }
    enum class GuardSource { SERVICE, UI, VPN_CHECK }
    enum class CoverReason { AD, INSTALL_STORE, SETTINGS, FLOATING_OVERLAY, HOME_TAKEOVER, UNSAFE_APP }
    enum class CoverSurface { SHIELD, PATCH }
    enum class CoverButton { CLOSE, BACK, HOME, RESTORE_HOME, DISMISS }
    enum class UnlockResult { SUCCESS, REJECTED, LOCKED_OUT, CANCELLED }
    enum class FamilyCloseReason { BACKGROUND, BACK, TIMEOUT }
    enum class UnlockTarget { INSTALLS, SETTINGS }
    enum class WindowAction { OPENED, EXPIRED, RELOCKED }
    enum class Setting { COVERS, INSTALL_LOCK, SETTINGS_LOCK, ALERTS, PAUSE, STRONG_LOCK, TRUSTED_APP, ALLOWED_SITE }
    enum class SettingState { ON, OFF, ADDED, REMOVED }
    enum class PaymentSource { BILLING, PAY_APP, CARD_FORM }
    enum class AlertKind { INSTALL, INSTALL_TRY, AD, UNSAFE_APP, PAYMENT, HOME, SETTINGS, PROTECTION, TEST, UNKNOWN }
    enum class AlertStage { SUPPRESSED, QUEUED, ATTEMPT, RESULT, RETRY }
    enum class AlertResult { OFF, COOLDOWN, DAILY_CAP, UNAVAILABLE, SUBMITTED, SENT_CALLBACK, FAILED, UNKNOWN }
    enum class AlertAttempt(val number: Int) { FIRST(1), SECOND(2), THIRD(3) }
    enum class CleanupAction { STARTED, FINISHED, CANCELLED }
    enum class RemovalSource { GUIDED, MANUAL }
    enum class RemovalResult { REQUESTED, REMOVED, CANCELLED, UNKNOWN }
    enum class InstallSource { BROADCAST, CATCH_UP }
    enum class InstallRisk { OK, CHECK, BAD }
    enum class ProtectionComponent { VPN, PAUSE }
    enum class ProtectionStatus { STARTED, STOPPED, REVOKED, PAUSED, RESUMED }
    enum class GuardOperation { OVERLAY_ADD, OVERLAY_UPDATE, OVERLAY_REMOVE, GLOBAL_ACTION, SETTINGS_WATCH, RATING_REFRESH, SCAN }
    enum class GuardFailureCode { PERMISSION, WINDOW_UNAVAILABLE, REJECTED, UNKNOWN }
    enum class ErrorComponent { VPN, LIST_UPDATE, CLEANUP, PERMISSION }
    enum class ErrorCode { PERMISSION, NETWORK, UNAVAILABLE, UNKNOWN }

    enum class CountBucket {
        ZERO, ONE, TWO_FIVE, SIX_PLUS;

        companion object {
            fun fromCount(count: Int): CountBucket = when (count) {
                0 -> ZERO
                1 -> ONE
                in 2..5 -> TWO_FIVE
                in 6..Int.MAX_VALUE -> SIX_PLUS
                else -> throw IllegalArgumentException("Telemetry count cannot be negative")
            }
        }
    }
}

internal data class TelemetryPayload(
    val name: String,
    val strings: Map<String, String>,
    val integers: Map<String, Int>,
)

internal const val TELEMETRY_SCHEMA_VERSION = 1

internal fun TelemetryEvent.toPayload(): TelemetryPayload = when (this) {
    is TelemetryEvent.AnalyticsEnabled -> payload("qp_analytics_enabled", "source" to source)
    is TelemetryEvent.AppState -> payload("qp_app_state", "state" to state)
    is TelemetryEvent.SetupStep -> payload("qp_setup_step", "step" to step, "result" to result)
    is TelemetryEvent.Permission -> payload("qp_permission", "permission" to permission, "state" to state)
    is TelemetryEvent.GuardState -> payload("qp_guard_state", "state" to state, "source" to source)
    is TelemetryEvent.CoverShown -> payload("qp_cover_shown", "reason" to reason, "surface" to surface, "count_bucket" to count)
    is TelemetryEvent.CoverAction -> payload("qp_cover_action", "reason" to reason, "action" to action)
    is TelemetryEvent.FamilyUnlock -> payload("qp_family_unlock", "result" to result)
    is TelemetryEvent.FamilyClosed -> payload("qp_family_closed", "reason" to reason)
    is TelemetryEvent.UnlockWindow -> payload("qp_unlock_window", "target" to target, "action" to action)
    is TelemetryEvent.SettingChanged -> payload("qp_setting_changed", "setting" to setting, "state" to state)
    is TelemetryEvent.PaymentDetected -> payload("qp_payment_detected", "source" to source)
    is TelemetryEvent.AlertOutcome -> payload(
        "qp_alert_outcome", "kind" to kind, "stage" to stage, "result" to result,
        number = attempt?.let { "attempt" to it.number },
    )
    is TelemetryEvent.Cleanup -> payload("qp_cleanup", "action" to action, "count_bucket" to count)
    is TelemetryEvent.Removal -> payload("qp_removal", "source" to source, "result" to result)
    is TelemetryEvent.InstallObserved -> payload("qp_install_observed", "source" to source, "risk" to risk)
    is TelemetryEvent.ProtectionState -> payload("qp_protection_state", "component" to component, "state" to state)
    is TelemetryEvent.GuardFailure -> payload(
        "qp_guard_failure", "operation" to operation, "code" to code,
        number = "recoverable" to if (recoverable) 1 else 0,
    )
    is TelemetryEvent.Error -> payload("qp_error", "component" to component, "code" to code)
}

private fun payload(
    name: String,
    vararg dimensions: Pair<String, Enum<*>>,
    number: Pair<String, Int>? = null,
): TelemetryPayload {
    val version = "schema_version" to TELEMETRY_SCHEMA_VERSION
    return TelemetryPayload(
        name,
        dimensions.associate { (key, value) -> key to value.name.lowercase() },
        if (number == null) mapOf(version) else mapOf(version, number),
    )
}
