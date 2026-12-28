#!/usr/bin/env bash
# Starts the built probe on Robolectric's Android 13 framework. Run probe/build.sh first.
# Needs Maven, and ANDROID_JAR plus ANDROID_JAR_INSTRUMENTED from Maven Central (org.robolectric).
set -euo pipefail
cd "$(dirname "$0")/../.."
: "${ANDROID_JAR:?Set ANDROID_JAR}" "${ANDROID_JAR_INSTRUMENTED:?Set ANDROID_JAR_INSTRUMENTED}"
out=build/robolectric
mkdir -p "$out/classes" "$out/sdk"
[ -d "$out/lib" ] || mvn -q -B -f tests/robolectric/pom.xml dependency:copy-dependencies -DoutputDirectory="$PWD/$out/lib"
ln -sf "$ANDROID_JAR_INSTRUMENTED" "$out/sdk/$(basename "$ANDROID_JAR_INSTRUMENTED")"
mkdir -p "$out/classes/com/android/tools"
cat > "$out/classes/com/android/tools/test_config.properties" <<P
android_merged_manifest=$PWD/probe/AndroidManifest.xml
android_merged_assets=$PWD/build/probe/assets
android_resource_apk=$PWD/build/probe/base.apk
android_custom_package=dev.luma.probe
P
javac -nowarn -Xlint:-options -d "$out/classes" -cp "build/probe/classes:$out/lib/*:$ANDROID_JAR" tests/robolectric/ProbeSmokeTest.java $(find tests/robolectric/shim -name "*.java")
java -Drobolectric.offline=true -Drobolectric.dependency.dir="$PWD/$out/sdk" \
    -cp "$out/classes:build/probe/classes:$out/lib/*:$ANDROID_JAR" org.junit.runner.JUnitCore dev.luma.probe.ProbeSmokeTest
