#!/usr/bin/env bash
# End-to-end check of QuietPhone against fake spam apps, on a TEST emulator.
#
#   scripts/e2e.sh emulator-5556            # an emulator made for testing (AVD name starting with QPTest)
#   scripts/e2e.sh emulator-5554 --force    # any other emulator: it WILL be changed (fake apps, settings, PIN)
#
# It installs the debug app and three fake apps (adtest/), sets QuietPhone up as family would, then checks:
# ad blocking, ad covers, full-screen ads, suspicious apps, floating ads, install lock, settings protection,
# settings that apps change behind his back, home screen takeover, and caretaker texts.
# Exit code 0 only if every check passes. Real phones are refused.
set -u
S=${1:?usage: scripts/e2e.sh <emulator-serial> [--force]}
FORCE=${2:-}
ROOT=$(cd "$(dirname "$0")/.." && pwd)
SDK=${ANDROID_HOME:-$HOME/Library/Android/sdk}
ADB="$SDK/platform-tools/adb"
A() { "$ADB" -s "$S" "$@"; }
SH() { "$ADB" -s "$S" shell "$@"; }
T() { python3 "$ROOT/scripts/e2e_tool.py" "$@"; }
P=com.quietphone.app
W=1080; H=2400

case $S in emulator-*) ;; *) echo "Refusing: $S is not an emulator. This test changes the phone."; exit 2 ;; esac
AVD=$(A emu avd name 2>/dev/null | head -1 | tr -d '\r')
if [[ $AVD != QPTest* && $FORCE != --force ]]; then
  echo "Refusing: $S is AVD '$AVD', not a QPTest emulator. Pass --force to change it anyway."; exit 2
fi

PASS=0; FAIL=0; FAILED=()
ok()   { PASS=$((PASS+1)); printf '  \033[32mPASS\033[0m %s\n' "$1"; }
bad()  { FAIL=$((FAIL+1)); FAILED+=("$1"); printf '  \033[31mFAIL\033[0m %s  (%s)\n' "$1" "$2"; }
check() { local name=$1; shift; if "$@"; then ok "$name"; else bad "$name" "${WHY:-}"; fi; WHY=; }
section() { printf '\n\033[1m%s\033[0m\n' "$1"; }

covers()    { SH dumpsys window windows | T covers; }
full_cover() { covers | awk -v w=$W -v h=$H '$3-$1>=w && $4-$2>=h*9/10 {f=1} END {exit !f}'; }
small_covers() { covers | awk -v w=$W -v h=$H '!($3-$1>=w && $4-$2>=h*9/10)' ; }
not_full()  { ! full_cover; }
no_covers() { [[ -z $(covers) ]]; }
at_least()  { [[ $(covers | grep -c .) -ge $1 ]]; }
focused()   { focus | grep -q "$1"; }
not_focused() { ! focus | grep -q "$1"; }
logged()    { A logcat -d -s QuietPhone:D | grep -q "$1"; }
tapped()    { adtest | grep -q "$1"; }
not_tapped() { ! adtest | grep -q "$1"; }
alerted()   { SH run-as $P cat shared_prefs/alerts.xml 2>/dev/null | grep -q "$1"; }
focus()     { SH dumpsys window | grep -m1 mCurrentFocus; }
decided()   { A logcat -d -s QuietPhone:D | grep "Screen $1" | tail -1; }
adtest()    { A logcat -d -s ADTEST:I; }
alerts()    { SH run-as $P cat shared_prefs/alerts.xml 2>/dev/null | T alerts; }
shot()      { A exec-out screencap -p; }
sage_button() { shot | T button 86 107 67; }
# Wait up to $1 seconds for a command to succeed.
until_ok()  { local t=$1; shift; for ((i=0; i<t*4; i++)); do "$@" >/dev/null 2>&1 && return 0; sleep 0.25; done; return 1; }
press_shield_button() { local xy; xy=$(sage_button); [[ -n $xy ]] && SH input tap $xy; }
home()      { SH input keyevent 3; sleep 1; }
clear_screen() { press_shield_button; sleep 1; home; for p in com.fake.news com.fake.cleaner com.fake.home com.android.vending com.android.settings; do SH am force-stop $p; done; sleep 1; A logcat -c; }

section "Setting up $S ($AVD)"
read -r W H < <(SH wm size | awk -F'[ x]' '/Physical/ {print $3, $4}' | tr -d '\r')
if [[ ! -f $ROOT/app/build/outputs/apk/debug/app-debug.apk || ! -f $ROOT/adtest/build/outputs/apk/news/debug/adtest-news-debug.apk ]]; then
  (cd "$ROOT" && ./gradlew -q :app:assembleDebug :adtest:assembleDebug) || exit 1
fi
until [[ $(SH getprop sys.boot_completed | tr -d '\r') == 1 ]]; do sleep 2; done
for s in window_animation_scale transition_animation_scale animator_duration_scale; do SH settings put global $s 0; done
SH settings delete secure enabled_accessibility_services >/dev/null; sleep 1
A install -r -t "$ROOT/app/build/outputs/apk/debug/app-debug.apk" >/dev/null || { echo "install failed"; exit 1; }
for f in news cleaner launcher; do A install -r "$ROOT/adtest/build/outputs/apk/$f/debug/adtest-$f-debug.apk" >/dev/null; done
SH cmd package set-home-activity com.google.android.apps.nexuslauncher >/dev/null 2>&1
for perm in SEND_SMS POST_NOTIFICATIONS WRITE_SECURE_SETTINGS; do SH pm grant $P android.permission.$perm; done
SH appops set $P GET_USAGE_STATS allow; SH appops set $P ACTIVATE_VPN allow
SH appops set com.fake.cleaner SYSTEM_ALERT_WINDOW allow
SH am force-stop $P
SELF=${S#emulator-}   # texts go to this emulator itself
PIN=$(python3 -c "import hashlib,os;s=os.urandom(16);print(s.hex()+':'+hashlib.pbkdf2_hmac('sha256',b'2468',s,60000,32).hex())")
SH "run-as $P sh -c 'rm -rf shared_prefs files/hosts.txt; mkdir -p shared_prefs; cat > shared_prefs/quiet.xml'" <<EOF
<?xml version='1.0' encoding='utf-8' standalone='yes' ?>
<map><string name="pin">$PIN</string><string name="phone">$SELF</string><boolean name="enabled" value="true" /></map>
EOF
A logcat -c
SH settings put secure enabled_accessibility_services $P/$P.GuardService
SH settings put secure accessibility_enabled 1
home

section "Ad blocking (DNS)"
WHY="VPN not connected"; check "Ad blocking turns itself on with the guard" until_ok 20 sh -c "'$ADB' -s $S shell dumpsys connectivity | grep -q 'VPN CONNECTED extra: VPN:$P'"
WHY="ad domain still resolves"; check "Ad domain doubleclick.net is blocked" until_ok 10 sh -c "'$ADB' -s $S shell ping -c1 -W1 doubleclick.net 2>&1 | grep -qi 'unknown host'"
WHY="sub-domain still resolves"; check "Sub-domain stats.g.doubleclick.net is blocked" sh -c "'$ADB' -s $S shell ping -c1 -W1 stats.g.doubleclick.net 2>&1 | grep -qi 'unknown host'"
WHY="normal site did not resolve"; check "Normal site example.com still works" sh -c "'$ADB' -s $S shell ping -c1 -W2 example.com 2>&1 | grep -q 'PING example.com'"

section "Full-screen ad"
clear_screen
SH am start -n com.fake.news/com.google.android.gms.ads.AdActivity >/dev/null
WHY="no full-screen cover"; check "Full-screen ad is covered" until_ok 4 full_cover
WHY="$(decided com.fake.news)"; check "It was recognised as an ad" sh -c "'$ADB' -s $S logcat -d -s QuietPhone:D | grep -q 'AdActivity.*CLOSE_AD'"
MS=$(A logcat -d -s QuietPhone:D | grep -o 'Covered [0-9]* ms' | head -1 | grep -o '[0-9]*')
WHY="${MS:-?} ms"; check "Covered within 500 ms (${MS:-?} ms)" test "${MS:-9999}" -le 500
press_shield_button; sleep 2.5
WHY="$(focus)"; check "\"Close the ad\" closes it" sh -c "! '$ADB' -s $S shell dumpsys window | grep mCurrentFocus | grep -q AdActivity"
WHY="cover still up"; check "Cover goes away after closing" until_ok 3 no_covers
WHY="$(alerts | head -3)"; check "Caretaker told about the ad" sh -c "'$ADB' -s $S shell run-as $P cat shared_prefs/alerts.xml | grep -q 'full-screen ad was blocked in Daily Reader'"

section "Ads inside a page he opened"
clear_screen
SH am start -n com.fake.news/com.fake.cleaner.Main >/dev/null
until_ok 4 at_least 2; sleep 1.5
C=(); while read -r line; do C+=("$line"); done < <(small_covers | sort -n -k2)
WHY="covers: ${C[*]:-none}"; check "Banner and sponsored card are both covered (2 covers)" test ${#C[@]} -eq 2
WHY="a cover is full screen"; check "The page itself stays visible (no full-screen cover)" not_full
if [[ ${#C[@]} -ge 2 ]]; then
  read -r l1 t1 r1 b1 <<<"${C[0]}"; read -r l2 t2 r2 b2 <<<"${C[1]}"
  SH input tap $(((l1+r1)/2)) $(((t1+b1)/2)); sleep 0.4      # the banner ad
  SH input tap $(((l2+r2)/2)) $(((t2+b2)/2)); sleep 0.4      # the sponsored card
  SH input tap $(((l1+r1)/2)) $((t1-150)); sleep 0.4         # REAL BUTTON, just above the banner
  SH input tap $(((l2+r2)/2)) $((b2+150)); sleep 0.8         # OTHER BUTTON, just below the card
fi
WHY="$(adtest | tail -4)"
check "Tap on the banner ad never reaches it" sh -c "! '$ADB' -s $S logcat -d -s ADTEST:I | grep -q 'TAP WIN A PRIZE'"
check "Tap on the sponsored card never reaches it" sh -c "! '$ADB' -s $S logcat -d -s ADTEST:I | grep -q 'TAP SPONSORED CARD'"
check "Real button above the ad still works" sh -c "'$ADB' -s $S logcat -d -s ADTEST:I | grep -q 'TAP REAL BUTTON'"
check "Real button below the ad still works" sh -c "'$ADB' -s $S logcat -d -s ADTEST:I | grep -q 'TAP OTHER BUTTON'"

section "Payment form"
SH am start -n com.fake.news/com.fake.cleaner.Pay >/dev/null
WHY="$(alerts | head -2)"; check "Caretaker told about a card form" until_ok 6 sh -c "'$ADB' -s $S shell run-as $P cat shared_prefs/alerts.xml | grep -q 'card payment form is open in Daily Reader'"

section "Suspicious app that pops up by itself"
clear_screen
SH am start -n com.fake.cleaner/com.fake.cleaner.Main >/dev/null
WHY="no full-screen cover"; check "Uninvited BAD app (Super Cleaner) is covered" until_ok 5 full_cover
WHY="$(decided com.fake.cleaner)"; check "It was checked, not trusted" sh -c "'$ADB' -s $S logcat -d -s QuietPhone:D | grep -q 'com.fake.cleaner/.*CHECK_APP'"
WHY="$(alerts | head -2)"; check "Caretaker told about the suspicious app" until_ok 4 sh -c "'$ADB' -s $S shell run-as $P cat shared_prefs/alerts.xml | grep -q 'suspicious app came on screen and was blocked: Super Cleaner'"
press_shield_button; sleep 1.5
WHY="$(focus)"; check "\"Go to home screen\" goes home" sh -c "'$ADB' -s $S shell dumpsys window | grep mCurrentFocus | grep -q nexuslauncher"

section "Suspicious app he opened himself"
clear_screen
# A tap on the home screen (the Phone icon in the dock), then the app opens: the same as him opening it.
SH input tap $((W*147/1000)) $((H*835/1000)); sleep 0.6
SH am start -n com.fake.cleaner/com.fake.cleaner.Main >/dev/null; sleep 3
WHY="$(decided com.fake.cleaner)"; check "Opened by him: content kept (KEEP)" sh -c "'$ADB' -s $S logcat -d -s QuietPhone:D | grep -q 'com.fake.cleaner/.*KEEP'"
WHY="full-screen cover found"; check "No full-screen cover over his app" not_full
WHY="$(covers | wc -l) covers"; check "Its ads are still covered" until_ok 3 at_least 2

section "Floating ad over another app"
clear_screen
SH am start -n com.fake.news/com.fake.cleaner.Main >/dev/null; sleep 2
SH am start -n com.fake.cleaner/com.fake.cleaner.Floater >/dev/null; sleep 3
F=$(covers | awk '($3-$1)==800 && ($4-$2)==400')
WHY="covers: $(covers | tr '\n' ';')"; check "Floating ad window is covered exactly" test -n "$F"
WHY="full-screen cover found"; check "App underneath is not hidden" not_full
if [[ -n $F ]]; then read -r l t r b <<<"$F"; SH input tap $(((l+r)/2)) $(((t+b)/2)); sleep 0.6; fi
check "Tap on the floating ad never reaches it" sh -c "! '$ADB' -s $S logcat -d -s ADTEST:I | grep -q 'TAP FLOATING AD'"
SH am force-stop com.fake.cleaner

section "Install lock"
clear_screen
SH am start -a android.intent.action.VIEW -d "market://details?id=com.example.game" >/dev/null
WHY="$(decided com.android.vending)"; check "Play Store is blocked" until_ok 5 sh -c "'$ADB' -s $S logcat -d -s QuietPhone:D | grep -q 'com.android.vending/.*BLOCK_INSTALL'"
WHY="$(focus)"; check "Sent back to the home screen" until_ok 3 sh -c "'$ADB' -s $S shell dumpsys window | grep mCurrentFocus | grep -q nexuslauncher"
WHY="$(alerts | head -2)"; check "Caretaker told about the install try" until_ok 4 sh -c "'$ADB' -s $S shell run-as $P cat shared_prefs/alerts.xml | grep -q 'install screen was opened and blocked'"
clear_screen
SH am start -a android.intent.action.DELETE -d package:com.fake.news >/dev/null; sleep 2.5
WHY="$(decided packageinstaller)"; check "Uninstall screens stay open" sh -c "'$ADB' -s $S shell dumpsys window | grep mCurrentFocus | grep -q packageinstaller"
SH input keyevent 4

section "Settings protection"
for a in android.settings.ACCESSIBILITY_SETTINGS android.settings.action.MANAGE_OVERLAY_PERMISSION android.settings.MANAGE_UNKNOWN_APP_SOURCES \
         android.settings.ACTION_NOTIFICATION_LISTENER_SETTINGS android.settings.action.MANAGE_WRITE_SETTINGS android.settings.VPN_SETTINGS \
         android.settings.INPUT_METHOD_SETTINGS; do
  clear_screen
  SH am start -a $a >/dev/null
  WHY="$(A logcat -d -s QuietPhone:D | grep Screen | tail -1)"
  check "Blocked: ${a##*.}" until_ok 4 sh -c "'$ADB' -s $S logcat -d -s QuietPhone:D | grep -q BLOCK_SETTINGS"
done
clear_screen
SH am start -a android.settings.SETTINGS >/dev/null; sleep 2
WHY="$(decided com.android.settings)"; check "Main Settings stays open" sh -c "'$ADB' -s $S shell dumpsys window | grep mCurrentFocus | grep -q com.android.settings"
SH am start -a android.settings.WIFI_SETTINGS >/dev/null; sleep 2
WHY="$(focus)"; check "Wi-Fi settings stay open" sh -c "'$ADB' -s $S shell dumpsys window | grep mCurrentFocus | grep -q com.android.settings"
# Inside Settings, Accessibility opens as a generic "SubSettings" page, not its own screen.
clear_screen
SH am start -a android.settings.SETTINGS >/dev/null; sleep 2
for _ in 1 2 3 4; do SH input swipe $((W/2)) $((H*8/10)) $((W/2)) $((H/5)) 250; sleep 0.4; done; sleep 1
A logcat -c
SH input tap $((W*3/10)) $((H*865/1000)); sleep 2.5   # the Accessibility row, second from the bottom
if A logcat -d -s QuietPhone:D | grep -q 'SubSettings "Accessibility"'; then
  WHY="$(decided com.android.settings/com.android.settings.SubSettings)"
  check "Accessibility opened from inside Settings is blocked" sh -c "'$ADB' -s $S logcat -d -s QuietPhone:D | grep -q 'SubSettings \"Accessibility\": BLOCK_SETTINGS'"
else bad "Accessibility opened from inside Settings is blocked" "could not find the Accessibility row to tap"; fi

section "Settings changed behind his back"
clear_screen
SH settings put secure enabled_accessibility_services "$P/$P.GuardService:com.fake.cleaner/com.fake.cleaner.Spy"
WHY="$(SH settings get secure enabled_accessibility_services)"
check "Spam app's accessibility service is switched back off" until_ok 6 sh -c "! '$ADB' -s $S shell settings get secure enabled_accessibility_services | grep -q Spy"
check "QuietPhone's own service stays on" sh -c "'$ADB' -s $S shell settings get secure enabled_accessibility_services | grep -q GuardService"
WHY="$(alerts | head -2)"; check "Caretaker told it was changed back" until_ok 4 sh -c "'$ADB' -s $S shell run-as $P cat shared_prefs/alerts.xml | grep -q 'Super Cleaner tried to change a phone setting. It was changed back'"

section "Home screen takeover"
clear_screen
SH cmd package set-home-activity com.fake.home >/dev/null; sleep 0.5
home   # pressing Home opens the new home screen, and the guard looks again
WHY="$(alerts | head -2)"; check "Caretaker told the home screen changed" until_ok 8 sh -c "'$ADB' -s $S shell run-as $P cat shared_prefs/alerts.xml | grep -q 'home screen was changed to Pretty Home'"
WHY="no cover"; check "He is offered to bring back his home screen" until_ok 4 full_cover
SH cmd package set-home-activity com.google.android.apps.nexuslauncher >/dev/null

section "New installs"
SH pm uninstall com.fake.news >/dev/null; sleep 1
A install "$ROOT/adtest/build/outputs/apk/news/debug/adtest-news-debug.apk" >/dev/null
WHY="$(alerts | head -2)"; check "Caretaker told about a new app" until_ok 8 sh -c "'$ADB' -s $S shell run-as $P cat shared_prefs/alerts.xml | grep -q 'New app installed: Daily Reader'"

section "Caretaker texts"
LOG=$(alerts)
WHY="none sent"; check "Texts were really sent" grep -q '|SENT|' <<<"$LOG"
N=$(grep -c . <<<"$LOG"); U=$(awk -F'  ' '{$1=""; print}' <<<"$LOG" | sort -u | grep -c .)
WHY="$N texts, $U different"; check "No text was sent twice ($N texts)" test "$N" -eq "$U"
check "Every alert also shows on his phone" sh -c "'$ADB' -s $S shell dumpsys notification --noredact | grep -q 'telling your family'"

section "Clean up"
clear_screen
SH settings put secure enabled_accessibility_services "$P/$P.GuardService"
for f in com.fake.news com.fake.cleaner com.fake.home; do SH pm uninstall $f >/dev/null; done
echo "  Fake apps removed. QuietPhone stays installed and on."

printf '\n\033[1m%d passed, %d failed\033[0m\n' $PASS $FAIL
for f in "${FAILED[@]:+${FAILED[@]}}"; do echo "  - $f"; done
[[ $FAIL -eq 0 ]]
