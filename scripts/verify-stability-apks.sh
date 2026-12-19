#!/usr/bin/env bash
set -euo pipefail
cd "$(dirname "$0")/.."
: "${ANDROID_HOME:?Set ANDROID_HOME to the Android SDK}"
tools="$ANDROID_HOME/build-tools/37.0.0"
app=app/build/outputs/apk/debug/app-debug.apk
test=app/build/outputs/apk/androidTest/debug/app-debug-androidTest.apk

for apk in "$app" "$test"; do
    "$tools/apksigner" verify --verbose --print-certs "$apk"
    "$tools/zipalign" -c -P 16 4 "$apk"
done

badging=$("$tools/aapt" dump badging "$app")
grep -F "package: name='inc.fun.joyride.debug'" <<< "$badging"
grep -F "sdkVersion:'33'" <<< "$badging"
grep -F "native-code: 'arm64-v8a'" <<< "$badging"
test_badging=$("$tools/aapt" dump badging "$test")
grep -F "package: name='inc.fun.joyride.debug.test'" <<< "$test_badging"
# The Android test APK must use the same signer as the candidate.
cert() {
    "$tools/apksigner" verify --print-certs "$1" | sed -nE 's/^(Signer #1|V[0-9.]+ Signer):? certificate SHA-256 digest: ([[:xdigit:]]{64})$/\2/p' | sort -u
}
app_cert=$(cert "$app")
test_cert=$(cert "$test")
[[ "$app_cert" =~ ^[[:xdigit:]]{64}$ && "$app_cert" == "$test_cert" ]]

mkdir -p stability-dist
cp "$app" stability-dist/joyride-stability.apk
cp "$test" stability-dist/joyride-stability-androidTest.apk
printf '%s\n' "$app_cert" > stability-dist/signing-certificate-sha256.txt
(
    cd stability-dist
    sha256sum ./*.apk > SHA256SUMS
    sha256sum -c SHA256SUMS
)
