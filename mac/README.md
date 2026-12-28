# Luma Mac

A menu bar app that shows this Mac on the projector when Luma asks for it. Needs macOS 14 or later, and Luma 0.26 on the projector. Tested on macOS 26 only.

## Set up
1. Open Luma Mac. Allow Accessibility and Local Network when macOS asks.
2. On the projector, open Connections. Type its code into Luma Mac.
3. On the projector, open Added connections, choose the assistant, and switch on **Casting your Mac**.
4. The first cast makes macOS ask what to show. Choose to mirror, and switch on **Set as Default**. While that question waits, macOS is connected but shows nothing.

## Build
`SIGN_IDENTITY=<certificate> ./build.sh` makes `build/Luma Mac.app` with Apple's command line tools. Always use the same certificate, or macOS forgets the permissions. `./build.sh test` adds the steps in `Sources/Testing.swift`, which run without Luma.

## After a macOS update
The app reads System Settings, Displays (`Sources/SettingsPane.swift`). If it no longer finds the page or the list of screens, run the steps `describe` and `menu` of a test build. They print what the page contains now.
