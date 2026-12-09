# QuietPhone privacy policy

## Protection and optional analytics are separate

QuietPhone does not require an account. Its protection runs on the phone. DNS lookups for allowed sites can go to the DNS provider, and if family texts are configured and permitted, alerts go by SMS to the family number you choose. Turning analytics on or off does not change protection or family alerts.

Standard builds do not include the Firebase Analytics SDK. Builds that include it start with analytics off, including after an upgrade from a version without analytics. You can keep it off after setup or explicitly allow it after reading the disclosure. **Privacy** on the home screen lets the phone owner turn it off at any time without the family PIN. There is also a switch in **Family settings**.

## What is sent if you opt in

- QuietPhone sends one custom event per opt-in, `qp_analytics_enabled`. It contains only where you opted in (`setup`, `privacy`, or `family`) and the numeric `schema_version` (`1`). QuietPhone also sets the `qp_schema` and `qp_build` properties (the schema version and Android app version code). Declining or turning analytics off does not send an event.
- [Google Firebase Analytics](https://firebase.google.com/support/privacy) can collect automatic events, such as first open, app updates, sessions, or engagement, as well as associated app and device information (for example, app version, Android version, device model, and language). The SDK uses a pseudonymous Analytics app-instance ID; QuietPhone does not assign an account or user ID. Advertising ID collection, advertising consents, and automatic screen reporting stay off.
- Analytics never includes accessibility screen contents or titles, what you type, PINs or PIN hashes, phone numbers, texts, DNS lookups or browsing history, other app names or installed-app lists, payment information, or raw logs. QuietPhone does not send data read by its accessibility service to Firebase.

## Retention, offline data, and deletion

The retention policy for user-level and event-level Analytics data is **two months**. Before sharing an analytics-enabled build, the project owner must verify the two-month setting and turn off retention resets on new user activity in the Analytics property. These controls do not apply to aggregate reports that do not contain individual event data.

While analytics is on, the SDK can store data on the phone and upload it later when a connection is available. Turning analytics off closes QuietPhone's collection gate, saves the choice on the phone, and clears pending local app and SDK analytics data and resets the Analytics app-instance ID. Off periods are not collected for later replay. Revocation cannot recall an upload already sent to Google and is not a request to delete data already on its servers.

For privacy questions or deletion requests, [contact the QuietPhone maintainers on GitHub](https://github.com/yemi33/QuietPhone/issues/new). Do not post personal information, identifiers, or screenshots in a public issue; ask the maintainers for a private route if needed. Without an account or custom ID, the maintainers may not be able to match previously uploaded data to you.
