#!/bin/bash
# Builds QuietPhone-release.apk, signed with your own release key.
# The first run creates the key. Keep the key and its password safe: every update must use the same key.
set -euo pipefail
cd "$(dirname "$0")/.."

ANALYTICS=false
case "$#" in
  0) ;;
  1)
    if [ "$1" != "--analytics-enabled" ]; then
      echo "Usage: $0 [--analytics-enabled]" >&2
      exit 2
    fi
    python3 scripts/check-analytics-config.py
    ANALYTICS=true
    ;;
  *)
    echo "Usage: $0 [--analytics-enabled]" >&2
    exit 2
    ;;
esac

KEY="${QP_KEYSTORE:-$HOME/QuietPhone-signing/quietphone-release.jks}"
if [ -z "${JAVA_HOME:-}" ] && [ -d "/Applications/Android Studio.app/Contents/jbr/Contents/Home" ]; then
  export JAVA_HOME="/Applications/Android Studio.app/Contents/jbr/Contents/Home"
fi
KEYTOOL="${JAVA_HOME:+$JAVA_HOME/bin/}keytool"

if [ ! -f "$KEY" ]; then
  echo "No release key yet. Creating one at: $KEY"
  echo "Choose a password of at least 6 characters, and save it in your password manager."
  mkdir -p "$(dirname "$KEY")"
  chmod 700 "$(dirname "$KEY")"
  "$KEYTOOL" -genkeypair -keystore "$KEY" -storetype PKCS12 -alias quietphone \
    -keyalg RSA -keysize 4096 -validity 10000 -dname "CN=QuietPhone"
  chmod 600 "$KEY"
  echo
  echo "Key created. Back it up now, for example to a USB drive. If it is lost, updates mean uninstalling first."
fi

if [ -z "${QP_KEY_PASSWORD:-}" ]; then
  read -rsp "Password for the release key: " QP_KEY_PASSWORD
  echo
fi
export QP_KEYSTORE="$KEY" QP_KEY_PASSWORD

# No configuration cache, so the password is never written into Gradle's cache.
./gradlew --no-configuration-cache "-PqpAnalytics=$ANALYTICS" -q :app:testDebugUnitTest :app:assembleRelease
cp app/build/outputs/apk/release/app-release.apk QuietPhone-release.apk

SDK="${ANDROID_HOME:-$HOME/Library/Android/sdk}"
APKSIGNER="$(ls -d "$SDK"/build-tools/*/apksigner 2>/dev/null | sort -V | tail -1)"
if [ -n "$APKSIGNER" ]; then
  "$APKSIGNER" verify QuietPhone-release.apk && echo "Signature checked."
  "$APKSIGNER" verify --print-certs QuietPhone-release.apk | grep "SHA-256"
fi
echo "Done: QuietPhone-release.apk"
