#!/usr/bin/env bash
# Runs Luma Home on Robolectric's Android 13 framework and saves pictures in build/home. Run home/build.sh first.
# tests/robolectric/run.sh must have run once, because it fetches the libraries.
set -euo pipefail
cd "$(dirname "$0")/../.."
: "${ANDROID_JAR:?Set ANDROID_JAR}"
lib=build/robolectric/lib out=build/home/test
mkdir -p "$out/com/android/tools"
printf '%s\n' "android_merged_manifest=$PWD/home/AndroidManifest.xml" "android_resource_apk=$PWD/build/home/base.apk" \
    "android_merged_assets=$PWD/build/home/assets" \
    "android_custom_package=dev.luma.home" > "$out/com/android/tools/test_config.properties"
javac -nowarn -Xlint:-options -d "$out" -cp "build/home/classes:$lib/*:$ANDROID_JAR" home/tests/HomeTest.java \
    $(find tests/robolectric/shim -name '*.java')
java -Drobolectric.offline=true -Drobolectric.dependency.dir="$PWD/build/robolectric/sdk" \
    -cp "$out:build/home/classes:$lib/*:$ANDROID_JAR" org.junit.runner.JUnitCore dev.luma.home.HomeTest
