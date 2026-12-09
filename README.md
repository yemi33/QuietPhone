<h1 align="center">QuietPhone</h1>

<p align="center">
  <b>A calmer, safer smartphone for elderly people, especially those who tap every ad.</b><br>
  Blocks ads, covers the ones that get through, stops junk apps from installing,<br>
  and texts family when something needs a look. English and 한국어.
</p>

<p align="center">
  <img src="docs/home-en.png" width="270" alt="QuietPhone home screen in English: You're protected">
  &nbsp;&nbsp;
  <img src="docs/home-ko.png" width="270" alt="QuietPhone home screen in Korean: 안전하게 보호하고 있어요">
</p>

---

## Why

QuietPhone is mostly for **elderly people with smartphones**, and for the family members who look after their phones from afar.

Many older people are new to smartphones and tap whatever appears on the screen. A "Your phone is infected!" banner becomes a "cleaner" app, which shows more ads, which leads to more apps. Ad blockers alone don't fix this: ads still slip through, and the person can still tap "Install".

QuietPhone is built around one idea: **if they're going to tap it anyway, make sure the tap lands on nothing.**

## What it does

| | |
|---|---|
| 🛡️ **Blocks ads** | Known ad and tracker domains get "no such site" through a DNS-only VPN that never leaves the phone. Web pages, calls and messages don't pass through it. |
| 🧱 **Covers ads that get through** | Full-screen ads get a calm cover with one big "Close the ad" button. Banners and "Sponsored" cards inside apps get a solid patch, so a tap does nothing while the rest of the page keeps working. |
| 🔍 **Finds junk apps** | Scores every installed app on clues like "not from a store", "no icon", "draws over other apps", "took over the home screen", "cleaner/booster/battery" names. Guided cleanup removes the bad ones one by one. |
| 🚫 **Pushes back pop-up apps** | A suspicious app that puts itself on screen gets covered. An app they opened themselves keeps working, with only its ads covered. |
| 🔒 **Locks installs** | Play Store and installer screens are blocked unless family opens a 15-minute window. Uninstalling is never blocked. |
| ⚙️ **Guards settings** | Screens junk apps use to gain power (Accessibility, device admin, "display over other apps", unknown sources, VPN, keyboards and more) are covered. New accessibility services, notification readers and keyboards from added apps are switched back off. |
| 🏠 **Notices home screen takeovers** | If an app makes itself the launcher, they're offered their old home screen back. |
| 💬 **Texts family** | A new app, a blocked install, a full-screen ad, a payment screen, protection turned off: family gets a short text. Repeats are limited, with at most 20 texts a day. |
| 👨‍👩‍👧 **Family settings behind a PIN** | Switches, 15-minute unlocks, trusted apps, allowed sites and a pause button. They close whenever the app is left. |

## How it works

```
                ┌──────────────────────── the phone ─────────────────────────┐
 ad domain ───▶ │ AdBlockService (VpnService)  DNS only → "no such domain"   │
                │                                                            │
 new screen ──▶ │ GuardService (AccessibilityService)                        │
                │   ScreenRules.decide → block settings / block install /    │
                │                        close ad / keep / check the app     │
                │   scan() → small covers over ad views, floating windows    │
                │   Watch  → undo new accessibility services, keyboards …    │
                │                                                            │
 new app ─────▶ │ Risk.judge → OK / CHECK / BAD                              │
                │                                                            │
                │ Alerts → SMS to family (rate-limited, retried, logged)     │
                └────────────────────────────────────────────────────────────┘
```

- **Covers** are `TYPE_ACCESSIBILITY_OVERLAY` windows placed over the exact bounds of ad views. They're found by view id (`adContainer`, `nativeAdView` …), by labels ("Ad", "Sponsored", "광고") and by known ad SDK screens (AdMob, AppLovin, Unity, Meta, Pangle, Mintegral). They appear about 80 to 150 ms after the screen changes.
- **Decisions are pure functions** (`ScreenRules`, `Risk`, `AdRules`, `Watch.unwanted`, `Alerts.shouldSend`), so almost all behaviour is unit-tested without a phone.
- **The ad list** is [StevenBlack/hosts](https://github.com/StevenBlack/hosts), refreshed every 3 days. Allowed lookups go to Cloudflare's malware-blocking 1.1.1.2, then the network's own DNS.

## Privacy

- Nothing on the screen is saved or sent anywhere. Field *names* are read to spot card forms; what is typed is never read.
- No accounts or QuietPhone server. Default builds include no analytics; only DNS lookups and texts to the number family enters leave the phone. An [optional build mode](docs/telemetry.md) includes Firebase Analytics with collection off by default.
- The person can always see that family was told: every text also shows as a notification on their own phone.

## Set it up on their phone (about 15 minutes)

> Explain the app to them first. It can see their screen, and it texts you about new apps, ads and payment screens.

1. On their phone, open **Settings › About phone › Software information** and tap **Build number** 7 times.
2. In **Developer options**, turn on **USB debugging**. Connect the phone to your computer and accept the prompt.
3. Build and install:

   ```bash
   ./gradlew :app:assembleDebug
   adb install -r app/build/outputs/apk/debug/app-debug.apk
   ```

4. Open QuietPhone. Choose a PIN and enter your number with country code (+82, +1 …). **Don't lose the PIN:** the only reset is clearing the app's data.
5. Tap **Turn on** and accept the notification and VPN requests.
6. Turn on QuietPhone in **Settings › Accessibility › Installed apps**. If Android says "Restricted setting", open **App info › ⋮ › Allow restricted settings** first.
7. Open **Family settings**, go through the checklist, tap **Allow texting**, then **Send a test text**.
8. Tap **Check my apps** and clean up.
9. Set battery use for QuietPhone to **Unrestricted**. On Samsung, also add it to **Never sleeping apps**.
10. Try their bank app and a phone call. If a bank app refuses to run, turn off QuietPhone's Accessibility access while using it.
11. *(Optional)* Let QuietPhone undo risky changes made by other apps:

    ```bash
    adb shell pm grant com.quietphone.app android.permission.WRITE_SECURE_SETTINGS
    ```

12. Turn USB debugging off.

After installing an update, turn QuietPhone off and on in Accessibility: Android can leave the old copy switched on but not working. The app's home screen should say **You're protected**.

**Korean:** set the phone to Korean, or on Android 13+ change only this app in **Settings › Apps › QuietPhone › Language**.

### Strong lock (optional, not tested)

Makes Android itself refuse new apps. It needs a phone with no accounts signed in, which usually means a factory reset. **A factory reset erases the phone, so back up first.** Then, before adding accounts:

```bash
adb shell dpm set-device-owner com.quietphone.app/.AdminReceiver
```

Then use **Family settings › Strong lock**. To undo it, tap **Give up phone-owner control**.

## Sharing a build (for example, Firebase App Distribution)

```bash
./scripts/release.sh
```

- The first run creates your release key in `~/QuietPhone-signing/` and asks you to choose its password. Later runs ask for that password and produce `QuietPhone-release.apk`.
- **Back up the key and the password.** Every update must be signed with the same key; without it, the app has to be uninstalled, which erases its settings.
- The key never goes into the repo: `.gitignore` excludes `.jks` files.
- If the phone has a debug build, uninstall it first. Android won't replace an app signed with a different key.

`./scripts/release.sh` defaults to analytics disabled and needs no Firebase JSON.
`./scripts/release.sh --analytics-enabled` checks both variant configs against the
[approved Firebase projects](docs/telemetry.md#build-and-verify) before prompting for the signing key.

## CI / Release

- **CI** runs on pull requests and pushes to `main`: JDK 25, Gradle caching, `:app:testDebugUnitTest`, and an analytics-disabled debug APK. It also compiles both analytics-enabled variants and checks their merged manifests using disposable, nonfunctional configs. No Firebase secrets are needed. The `adtest` module has no unit tests. Emulator tests, including `scripts/e2e.sh`, remain manual.
- **Release** runs automatically with analytics disabled on pushed `v*` tags. Analytics-enabled releases require the [protected production setup](docs/telemetry.md#analytics-enabled-tag-releases) and are dispatched from protected `main` with a tag pointing to the exact dispatched commit. Both modes run unit tests and `:app:assembleRelease`; publishing `app-release-unsigned.apk` requires [protected release tags](docs/telemetry.md#protect-release-tags). Release notes state the build mode.
- GitHub builds use no signing secrets. The unsigned APK must be signed before installation; signed builds remain local via `scripts/release.sh` with your existing key and password.

## What it can't do

- Ads inside YouTube, Facebook and games may not be recognised. Covers rely on labels, names and known ad screens.
- A cover appears a fraction of a second after the ad, so a very fast tap can get through.
- It may sometimes cover something that isn't an ad. Fix it in **Family settings › Trust an app** (for flagged apps), or turn covers off.
- Payment alerts cover card forms, Google Play purchases and common pay apps. They tell family but don't stop the payment, apart from the install lock blocking Google Play screens.
- Texts need a SIM with signal and may cost money.
- It uses the phone's one VPN slot, so it can't run alongside another VPN.
- The person can still turn it off: menus inside Settings aren't all blocked, and uninstalling never is. Family gets a text when it's turned off, unless the app is removed or force-stopped.
- Settings protection only knows common screen names, and phone makers name them differently. Test it on the real phone.
- It can't stop another app from running. It covers that app's pop-ups and helps remove it.
- **If a cover gets in the way:** Family settings › turn off ad covers, or restart the phone in safe mode.

## Testing

Run all three layers before sharing a new build.

| Layer | Command | Needs |
|---|---|---|
| **Rules:** bad-app scoring, what the guard does on each screen, ad ids and labels, power screens, texts, PIN | `./gradlew :app:testDebugUnitTest` | nothing |
| **Family screens:** setup, PIN lock, every family setting | `./gradlew :app:connectedDebugAndroidTest` | an emulator |
| **End to end:** the real guard against three fake spam apps: ad blocking, covers, pop-ups, floating ads, install lock, settings protection, home takeover, texts | `scripts/e2e.sh <emulator-serial>` | an emulator made for testing |

`scripts/e2e.sh` installs fake apps, changes settings and replaces QuietPhone's PIN. It only runs on an emulator whose AVD name starts with `QPTest` (or with `--force`), never on a real phone. It was written for a Pixel-style emulator with a Play Store image (API 37, 1080×2400); one check taps the Accessibility row in Settings by position.

## Project layout

```
app/       QuietPhone (Kotlin, Jetpack Compose, minSdk 26)
  ScreenRules.kt   what to do with each new screen        GuardService.kt   covers, settings watch
  Risk.kt          app scoring                             AdBlockService.kt DNS-only VPN
  AdRules.kt       ad ids, labels, power screens           Alerts.kt         texts to family
adtest/    fake spam apps for testing: news, cleaner, launcher. Never install them on a real phone.
scripts/   release.sh (signed build), e2e.sh (end-to-end checks)
```

## Ideas for later

- **Remote uninstall:** family replies to an alert text with a one-time code and the app's number, and the phone removes that app. It needs the strong lock to remove apps without a tap, must verify the code (texts can be faked), and should only remove apps QuietPhone flagged.
- Trust any app, not only flagged ones.

## License

[MIT](LICENSE)
