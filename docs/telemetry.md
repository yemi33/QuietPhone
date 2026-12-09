# QuietPhone telemetry boundary

Normal builds contain no Analytics SDK. `-PqpAnalytics=true` includes an
optional Firebase Analytics backend. Collection stays off unless a user
explicitly opts in. `QuietPhoneApp` initializes `ProcessTelemetry` before
the first activity, service, or receiver. The only instrumented custom event
is `qp_analytics_enabled`. See the [privacy policy](privacy-policy.md).

## Build and verify

- Default (no Firebase config required): `./gradlew :app:assembleDebug
  :app:assembleRelease :app:testDebugUnitTest`.
- The Firebase project owner must supply the Android config for
  `com.quietphone.app` from **separate development and production projects**.
  Place them at `app/src/debug/google-services.json` and
  `app/src/release/google-services.json`, respectively. Both are required in
  enabled mode. Do not use `app/google-services.json`; the build rejects it and
  never substitutes a config from another variant or location. Do not commit
  either file. Once supplied, run `./gradlew -PqpAnalytics=true
  :app:assembleDebug :app:assembleRelease :app:testDebugUnitTest`. No build
  type, package name, signing setting, or existing build task changes.
- Use a dedicated test emulator with fresh QuietPhone data. Run
  `./gradlew -PqpAnalytics=true :app:connectedDebugAndroidTest
  -Pandroid.testInstrumentationRunnerArguments.class=com.quietphone.app.TelemetryBackendTest`.
  To isolate each entry point, clear app data on that emulator between runs and
  append `#<testMethod>` to the class argument. The tests exercise activity,
  VPN-service binding, and receiver delivery without a grant and check for
  absent SDK measurement state and the installed privacy defaults. With the
  development project, also check verbose `FA`/`FA-SVC` logcat and Firebase
  DebugView for no event logging or upload before consent. Never use production
  config for telemetry testing.
- Run `AnalyticsConsentTest` and `FamilySettingsTest` separately from the
  fresh-data `TelemetryBackendTest` when analytics is enabled. The consent UI
  test deliberately initializes and resets the SDK, which can leave SDK files
  even after collection is off.

### Development DebugView walkthrough

On a dedicated test emulator, build and install the **debug** APK with the
development Firebase config described above. Start on an install without a
saved analytics choice. Run `adb shell setprop debug.firebase.analytics.app
com.quietphone.app`, then:

1. Finish setup, choose **Keep analytics off**, and use protection. DebugView
   should show no events from the device.
2. Open **Privacy** from home without entering a PIN, switch analytics on, and
   choose **Allow analytics**. Look for exactly one custom
   `qp_analytics_enabled` with `source=privacy` and `schema_version=1`.
   Firebase's own automatic events may also appear after consent.
3. Toggle analytics off from home **Privacy**, force-stop
   (`adb shell am force-stop com.quietphone.app`), and relaunch. The switch
   should still be off and no new events should be logged. While off, use
   protection again, including while offline if testing local storage.
4. Regrant from **Family settings**. Expect only the new custom grant event
   with `source=family`, not historical or denied-period events. To verify
   `source=setup`, run the opt-in on a separate fresh install.
5. Turn analytics off and run
   `adb shell setprop debug.firebase.analytics.app .none.` after the demo.

Pins: Google Services plugin `4.4.4` and Firebase Android BoM `34.7.0`
(`firebase-analytics` `23.0.0`, main module). Manifest keys follow Google's
[Android collection controls](https://firebase.google.com/docs/analytics/android/configure-data-collection)
and [app consent guidance](https://developers.google.com/tag-platform/security/guides/app-consent?platform=android).
The enabled manifest declares disabled/denied defaults and strips the SDK's
AD_ID permission and auto-init provider through manifest merging. Without
a current grant, the backend does not initialize Firebase. A grant enables collection then grants
analytics storage; ads storage, ads user data, ads
personalization, ad ID collection, and automatic screen reporting stay off.

## Custom events (schema v1)

Only the opt-in event is wired in this slice. The rest of the catalog describes
typed events reserved for later work; none of them is emitted.

Every event has integer `schema_version=1`. Other dimensions are fixed enum
strings except where noted. `count_bucket` is `zero`, `one`, `two_five`, or
`six_plus`; never send the raw count. Unknown failure codes are `unknown`.

| Event | Allowed parameters besides `schema_version` | Meaning |
| --- | --- | --- |
| `qp_analytics_enabled` | `source=setup/privacy/family` | Explicit grant, after collection is enabled. |
| `qp_app_state` | `state=foreground/background` | UI lifecycle transition, not a service start. |
| `qp_setup_step` | `step=started/pin_saved/protection_ready`, `result=shown/completed` | Setup milestone after consent; ready means the guard and VPN are both running. |
| `qp_permission` | `permission=accessibility/vpn/notifications/sms/usage/secure_settings`, `state=requested/granted/denied/revoked` | A request, result, or observed change; returning from Settings does not prove grant. |
| `qp_guard_state` | `state=connected/interrupted/disconnected/unavailable`, `source=service/ui/vpn_check` | Actual guard connection changes or observed unavailability, not repeated polling. |
| `qp_cover_shown` | `reason=ad/install_store/settings/floating_overlay/home_takeover/unsafe_app`, `surface=shield/patch`, `count_bucket` | Successful attachment, not a redraw or update. |
| `qp_cover_action` | Same `reason` as `qp_cover_shown`, `action=close/back/home/restore_home/dismiss` | Actual cover-button action. |
| `qp_family_unlock` | `result=success/rejected/locked_out/cancelled` | Outcome of a family-settings unlock. |
| `qp_family_closed` | `reason=background/back/timeout` | Existing family-settings closure. |
| `qp_unlock_window` | `target=installs/settings`, `action=opened/expired/relocked` | Observed unlock-window transition. |
| `qp_setting_changed` | `setting=covers/install_lock/settings_lock/alerts/pause/strong_lock/trusted_app/allowed_site`, `state=on/off/added/removed` | Successful settings change, without the trusted app or site. |
| `qp_payment_detected` | `source=billing/pay_app/card_form` | Screen heuristic, not a purchase or revenue event. |
| `qp_alert_outcome` | `kind=install/install_try/ad/unsafe_app/payment/home/settings/protection/test/unknown`, `stage=suppressed/queued/attempt/result/retry`, `result=off/cooldown/daily_cap/unavailable/submitted/sent_callback/failed/unknown`, optional integer `attempt=1/2/3` | Logical alert transition; `sent_callback` does not mean delivered. |
| `qp_cleanup` | `action=started/finished/cancelled`, `count_bucket` | Guided cleanup progress without an app list. |
| `qp_removal` | `source=guided/manual`, `result=requested/removed/cancelled/unknown` | Removal requested or outcome observed; advancing the cleanup queue is not success. |
| `qp_install_observed` | `source=broadcast/catch_up`, `risk=ok/check/bad` | Existing deduplicated install observation, not an inventory scan. |
| `qp_protection_state` | `component=vpn/pause`, `state=started/stopped/revoked/paused/resumed` | Observed VPN or pause transition, not packet traffic. |
| `qp_guard_failure` | `operation=overlay_add/overlay_update/overlay_remove/global_action/settings_watch/rating_refresh/scan`, `code=permission/window_unavailable/rejected/unknown`, integer `recoverable=0/1` | Failure classified at the guard boundary. |
| `qp_error` | `component=vpn/list_update/cleanup/permission`, `code=permission/network/unavailable/unknown` | Other coarse recoverable failure. |

## Data boundary and consent

Never submit Android contexts, intents, accessibility events/nodes/windows,
screen contents or titles, view IDs, URIs, URLs, DNS names, package/class names,
app lists, arbitrary strings, phone numbers, PINs or hashes, SMS bodies,
exceptions or their messages/stacks, exact timestamps, or identifiers. Do not
serialize settings, alert logs, or logcat, or hash forbidden values. Classify
outcomes when they occur using only enum categories; unclassified failures use
the fixed `unknown` code. No custom identifiers are set. After a grant, the
backend sets only `qp_schema` (schema version) and `qp_build` (Android version
code) as user properties.

Consent lives in the private `quiet_telemetry_consent` SharedPreferences file,
separate from protection preferences. A missing, invalid, or stale disclosure
version starts off. Unknown, denied, and disabled-backend states drop all
events immediately. Grants persist the choice, enable SDK collection, grant
only analytics storage, set the two user properties, and queue one opt-in
event. Restoring a saved grant at startup emits no opt-in event. Revocation
closes the local gate, persists denial, disables SDK collection and denies all
consents, discards the app queue, and resets local SDK analytics data. An event
already submitted to Firebase before revocation cannot be recalled. A failed write
keeps the process off, reports failure to the consent owner, and attempts to
clear stored consent. If storage also refuses the cleanup, the caller must
treat persistence as unresolved; a previously saved grant may remain on disk.
Do not buffer or replay events from before a grant, and do not emit a decline
or revoke event.

## Volume policy

Producers make a non-blocking offer into a 128-event in-memory queue. A full
queue drops the new event; its overflow counter stays in memory and is not
itself reported. One worker rechecks the consent generation before sending,
and sink failures do not affect protection or cause retries.

| Limit | Scope |
| --- | --- |
| One per 30 seconds | Cover shown, per reason and surface. Cover actions are separate. |
| One per 10 minutes | Payment detection, per source. |
| One per 5 minutes | Guard failure per operation and code; other errors per component and code. |
| One per 10 minutes | Suppressed alert, per kind and result. Repeats coalesce into the first event; there is no delayed summary. |
| 200 per rolling hour | All custom sink attempts in this process, including failed attempts. |

Limits use monotonic time. Revocation clears the queue and category cooldowns;
the anonymous process-wide attempt budget is not replenished by regrant. A
restart resets all limits and discards queued events. These are **lower-bound
measurements**: consent, transition deduplication, throttling, overflow, and
backend failures all reduce recorded event volumes. They are not exact counts
of ads, payments, texts, or overall protection use.
