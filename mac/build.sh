#!/usr/bin/env bash
# Builds build/Luma Mac.app with Apple's command line tools. "./build.sh test" adds the test steps in Testing.swift.
# macOS remembers permissions by the signature, so every build must be signed with the same identity: set SIGN_IDENTITY to
# the name or hash of a code signing certificate in the keychain. Without it, each new build needs its permissions again.
set -euo pipefail
cd "$(dirname "$0")"
app="build/Luma Mac.app"
rm -rf "$app" && mkdir -p "$app/Contents/MacOS" "$app/Contents/Resources"
flags=(); [ "${1:-}" = test ] && flags=(-D TESTING)
swiftc -O -swift-version 5 -target arm64-apple-macos14.0 ${flags[@]+"${flags[@]}"} -o "$app/Contents/MacOS/luma-mac" Sources/*.swift
cp Info.plist "$app/Contents/"
cp LICENSE-airplay-screen "$app/Contents/Resources/"
codesign --force --options runtime --sign "${SIGN_IDENTITY:--}" "$app"
codesign --verify --strict "$app"
codesign -d -r- "$app" 2>&1 | tail -1
