#!/usr/bin/env bash
# Builds build/luma.apk without Gradle. Needs the same tools as probe/build.sh.
set -euo pipefail
cd "$(dirname "$0")/.."
: "${ANDROID_JAR:?Set ANDROID_JAR}" "${R8_JAR:?Set R8_JAR}" "${KEY_PASS:?Set KEY_PASS to the signing key password}"
version=$(sed -n 's/.*versionName="\([^"]*\)".*/\1/p' home/AndroidManifest.xml)
grep -q "name=\"version\"[^>]*>$version<" home/res/values/values.xml || { echo "The version in values.xml is not $version"; exit 1; }
out=build/home
rm -rf "$out" && mkdir -p "$out/classes" "$out/dex" "$out/gen" "$out/assets"
cp contract/videos.json home/phone.html home/icon.png home/places.json "$out/assets/"
aapt2 compile --dir home/res -o "$out/res.zip"
aapt2 link -I "$ANDROID_JAR" --manifest home/AndroidManifest.xml -A "$out/assets" --java "$out/gen" -o "$out/base.apk" "$out/res.zip"
javac -nowarn --release 11 -Xlint:-options -cp "$ANDROID_JAR" -d "$out/classes" $(find core/src home/src "$out/gen" -name '*.java')
java -cp "$R8_JAR" com.android.tools.r8.D8 --release --min-api 28 --lib "$ANDROID_JAR" --output "$out/dex" \
    $(find "$out/classes" -name '*.class')
(cd "$out/dex" && zip -q -X ../base.apk classes.dex)
zipalign -f 4 "$out/base.apk" "$out/aligned.apk"

# Updates must be signed with this same key, so keep a copy of it outside the repository.
key=build/luma.keystore
[ -f "$key" ] || keytool -genkeypair -keystore "$key" -storepass "$KEY_PASS" -keypass "$KEY_PASS" -alias luma \
    -keyalg RSA -keysize 2048 -validity 9125 -dname "CN=Luma" 2>/dev/null
apksigner sign --ks "$key" --ks-pass env:KEY_PASS --out build/luma.apk "$out/aligned.apk"
apksigner verify --min-sdk-version 28 build/luma.apk
ls -l build/luma.apk
