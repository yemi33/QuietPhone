# QuietPhone

An Android app (Kotlin, Android 8 or newer) that protects an older person from ads, spam apps and accidental payments. English and Korean.

## Set up Grandpa's phone (about 15 minutes)

Explain the app to him first. It can see his screen, and it texts you about new apps, ads and payment screens.

1. On his phone, open Settings > About phone > Software information. Tap Build number 7 times.
2. In Developer options, turn on USB debugging. Connect the phone to your computer and accept the prompt.
3. Install the app from this folder. `QuietPhone.apk` is not stored on GitHub, so after cloning, build it first with `./gradlew :app:assembleDebug && cp app/build/outputs/apk/debug/app-debug.apk QuietPhone.apk`:

   ```bash
   ~/Library/Android/sdk/platform-tools/adb install -r QuietPhone.apk
   ```

4. Open QuietPhone. Choose a PIN and enter your phone number with country code, such as +82 or +1. Don't lose the PIN: the only reset is clearing the app's data.
5. Tap Turn on. Accept the notification and VPN requests.
6. Turn on QuietPhone in Settings > Accessibility > Installed apps. If Android says "Restricted setting", open App info for QuietPhone > three dots > Allow restricted settings.
7. Open Family settings in the app. Go through the checklist, tap Allow texting, then Send a test text. Check that it reaches you.
8. Tap Check my apps and clean up. Confirm each removal.
9. Set battery use for QuietPhone to Unrestricted. On Samsung, also add it to Never sleeping apps.
10. Open his bank app and make a call. If a bank app refuses to run, turn off QuietPhone's Accessibility access while using it.
11. Let QuietPhone undo risky changes made by other apps (optional):

    ```bash
    ~/Library/Android/sdk/platform-tools/adb shell pm grant com.quietphone.app android.permission.WRITE_SECURE_SETTINGS
    ```

12. Turn USB debugging off.

After installing an update, turn QuietPhone off and on in Accessibility. Android can leave the old copy switched on but not working. Then check that the app's home screen is green.

For Korean, set the phone to Korean, or on Android 13+ change only this app: Settings > Apps > QuietPhone > Language.

## Release build (for sharing, such as with Firebase App Distribution)

```bash
./scripts/release.sh
```

- **First run:** creates your release key in `~/QuietPhone-signing/` and asks you to choose its password.
- **Every run:** asks for that password and makes `QuietPhone-release.apk`.
- **Back up the key file and save the password.** Every update must be signed with the same key. Without it, he has to uninstall the app, which erases its settings.
- **Never commit the key.** `.gitignore` excludes `.jks` files.
- **Switching from a test build:** if he has the test build (`QuietPhone.apk`), uninstall it first. Android won't replace an app signed with a different key.

## What it can't do

- Ads inside YouTube, Facebook and games may not be recognized. Covers rely on labels, names and known ad screens.
- A cover appears a fraction of a second after the ad, so a very fast tap can get through.
- It may sometimes cover something that is not an ad. Fix: Family settings > Trust an app (only for flagged apps), or turn covers off.
- Payment alerts cover card forms, Google Play purchases and common pay apps. They alert you but don't stop the payment, except that the install lock also blocks Google Play screens. Other payments can be missed.
- Texts need a SIM with signal. They may cost money. Limit: 20 a day.
- It uses the phone's one VPN slot, so it can't run beside another VPN.
- He can still turn it off: menus inside Settings are often not blocked, and uninstalling is never blocked. You get a text if it is turned off, unless the app is removed or force-stopped.
- Settings protection only catches known screens, and phone makers name them differently. Test it on his phone.
- It can undo a new Accessibility service, notification reader or keyboard, if step 11 was done. It can only warn about the home screen and device admin, and can't undo "draw over apps".
- It can't stop another app from running. It covers that app's pop-ups and helps you remove it.
- Emergency: if a cover gets in the way, use Family settings > Turn off ad covers, or restart in safe mode.

## Strong lock (optional, not tested)

Makes Android itself refuse new apps. Needs a phone with no accounts signed in, which usually means a factory reset. **A factory reset erases the phone, so back up first.** Then, before adding his accounts:

```bash
~/Library/Android/sdk/platform-tools/adb shell dpm set-device-owner com.quietphone.app/.AdminReceiver
```

Then use Family settings > Strong lock. To undo it, tap Give up phone-owner control.

## Stretch goals

- **Remote uninstall.** You reply to an alert text with a secret code and the app's number, and his phone removes that app.
  - Removing it without him tapping OK needs the Strong lock. Without it, his phone would show the Uninstall question.
  - It must check the code and the number, since texts can be faked. Each code should work once.
  - It should only remove apps QuietPhone has flagged, and text back the result.
- Trust any app, not only flagged ones.

## Developing

- `app/` is QuietPhone. `adtest/` is a fake ad app for testing. Don't install it on his phone.
- The ad list is [StevenBlack/hosts](https://github.com/StevenBlack/hosts), refreshed every 3 days. Allowed lookups go to Cloudflare's 1.1.1.2, then to the network's own DNS.
- The APK is signed with this Mac's debug key. Build updates on the same Mac.

## Testing

Three layers. Run all three before sharing a new build.

| What | Command | Needs |
|---|---|---|
| Rules: bad-app scoring, what the guard does on each screen, ad ids and labels, power screens, texts, PIN | `./gradlew :app:testDebugUnitTest` | nothing |
| Family setup, PIN lock and every family setting | `./gradlew :app:connectedDebugAndroidTest` | an emulator |
| The real thing against fake spam apps: ad blocking, ad covers, pop-ups, floating ads, install lock, settings protection, home takeover, caretaker texts | `scripts/e2e.sh <emulator-serial>` | an emulator made for testing |

`scripts/e2e.sh` installs fake apps, changes settings and replaces QuietPhone's PIN, so it only runs on an emulator whose AVD name starts with `QPTest` (or with `--force`). It never runs on a real phone. It was written for a Pixel-style emulator with a Play Store image (API 37, 1080×2400); one check taps the Accessibility row in Settings by position.
