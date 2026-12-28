#!/usr/bin/env bash
# Builds build/luma-probe.apk without Gradle. Needs JDK 17+, aapt2, zipalign, apksigner and:
#   ANDROID_JAR  android.jar for API 33 (or the Robolectric android-all 13 jar)
#   R8_JAR       r8lib.jar, or the lib/d8.jar from Android build tools
set -euo pipefail
cd "$(dirname "$0")/.."
: "${ANDROID_JAR:?Set ANDROID_JAR}" "${R8_JAR:?Set R8_JAR}" "${KEY_PASS:?Set KEY_PASS to the signing key password}"
out=build/probe
rm -rf "$out" && mkdir -p "$out/classes" "$out/dex" "$out/assets"
cp contract/videos.json probe/speed.html "$out/assets/"

aapt2 compile --dir probe/res -o "$out/res.zip"
aapt2 link -I "$ANDROID_JAR" --manifest probe/AndroidManifest.xml -A "$out/assets" -o "$out/base.apk" "$out/res.zip"
javac -nowarn --release 11 -Xlint:-options -cp "$ANDROID_JAR" -d "$out/classes" \
    $(find core/src probe/src -name '*.java')
java -cp "$R8_JAR" com.android.tools.r8.D8 --release --min-api 28 --lib "$ANDROID_JAR" --output "$out/dex" \
    $(find "$out/classes" -name '*.class')
(cd "$out/dex" && zip -q -X ../base.apk classes.dex)
zipalign -f 4 "$out/base.apk" "$out/aligned.apk"

# A throwaway local key. Reinstalling over a probe signed on another machine needs an uninstall first.
key=build/probe.keystore
[ -f "$key" ] || keytool -genkeypair -keystore "$key" -storepass "$KEY_PASS" -keypass "$KEY_PASS" -alias probe \
    -keyalg RSA -keysize 2048 -validity 3650 -dname "CN=Luma Probe" 2>/dev/null
apksigner sign --ks "$key" --ks-pass env:KEY_PASS --out build/luma-probe.apk "$out/aligned.apk"
apksigner verify --min-sdk-version 28 build/luma-probe.apk
ls -l build/luma-probe.apk
