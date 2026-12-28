#!/usr/bin/env bash
# Runs the shared command cases and the luma.local packet checks on a desktop JVM. Needs ANDROID_JAR to be the
# Robolectric android-all jar, because the SDK's android.jar only has stubs for org.json.
set -euo pipefail
cd "$(dirname "$0")/.."
: "${ANDROID_JAR:?Set ANDROID_JAR}"
rm -rf build/tests && mkdir -p build/tests/json build/tests/classes
(cd build/tests/json && unzip -q "$ANDROID_JAR" 'org/json/*')
javac -d build/tests/classes -cp build/tests/json core/src/dev/luma/core/*.java \
    $(find tests/java -name '*.java')
java -cp build/tests/classes:build/tests/json RouterTest contract
java -cp build/tests/classes dev.luma.core.NameResponderTest
