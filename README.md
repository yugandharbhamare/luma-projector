# Luma

A calm, ad-free home screen for Android projectors, which you can also control from your phone, by voice, and from Claude or ChatGPT.

![Luma's home screen: a mountain at dusk, a clock, and one row of apps](docs/images/home.jpg)

*Drawn by the simulated tests, so the app pictures are blank. On a projector they are the real ones.*

## What it does
- **Home screen:** one row of apps over slowly moving photos of real places. It opens with the remote's Home button and after a restart. The maker's own Home stays installed.
- **Phone remote:** scan a QR code and your phone becomes the remote, in its browser. There is no app to install and no cloud.
- **Siri:** one "Ask Projector" shortcut for iPhone.
- **Claude and ChatGPT:** find a video in the chat, play it, jump to a time, or open a setting by its name. Each assistant has its own rights, and the sensitive ones are off until you switch them on.
- **Mac screen:** start and stop mirroring from chat, with a small Mac app.
- **Light:** a 270 KB app with no libraries, and about 30 to 50 MB of memory. No root, and no system package is removed.

<img src="docs/images/phone.jpg" alt="The phone remote, with a search box, apps, arrows and volume" width="280">

## Does it work on my projector?
| Projector | Status |
|---|---|
| WZATCO Yuva Go Pro (Fully Automatic) | **Tested** |
| E GATE Atom 3X, Crossbeats Lumex Pro, WZATCO Yuva Go | **Likely, untested.** Public reports show closely related software |
| Other projectors with Android 13 or newer | **Needs porting** |
| Android 9 to 12 | **Limited.** No arrows or OK from the phone |

[Supported projectors](docs/supported-projectors.md) has the evidence and a one-minute check. For any model that isn't tested, follow the [porting guide](docs/porting.md): it tests what your projector allows, says what to change, and ends with a checklist.

> **Two warnings.** Never put the projector to sleep from code, because that froze the tested one until its power was cut. Never disable system packages, because one owner of a similar model reported a boot loop afterwards.

## Build
You need a Mac or Linux computer with:
- JDK 21, and `aapt2`, `zipalign` and `apksigner` (from Android's build tools, or on Ubuntu 24.04 `apt install aapt zipalign apksigner`)
- [R8 8.7.18](https://storage.googleapis.com/r8-releases/raw/8.7.18/r8lib.jar)
- Robolectric's Android 13 jar, `org.robolectric:android-all:13-robolectric-9030017`, from Maven Central. The simulated tests also need `android-all-instrumented`

```
export ANDROID_JAR=/path/to/android-all-13-robolectric-9030017.jar
export ANDROID_JAR_INSTRUMENTED=/path/to/android-all-instrumented-13-robolectric-9030017-i7.jar
export R8_JAR=/path/to/r8lib.jar
export KEY_PASS='<a password you choose>'

probe/build.sh                 # build/luma-probe.apk, the test app for your projector
home/build.sh                  # build/luma.apk

tests/run.sh                   # command rules
tests/robolectric/run.sh       # the probe on a simulated Android 13. Needs Maven, and run it before the next one
home/tests/run.sh              # Luma on a simulated Android 13
```
The first build makes your signing key, `build/luma.keystore`. **Keep that file and its password safe and out of Git.** Without them you can't update Luma, only uninstall it and start again.

## Install
1. Run the probe first if your projector isn't tested. The [porting guide](docs/porting.md) also shows how to install without a USB stick.
2. Install `luma.apk` and open Luma.
3. In the projector's Accessibility settings, turn on "Luma: Home button and phone remote".
4. Open **Connections** and scan the QR code with your phone's camera. The same page has the buttons for playback control and search in other apps.
5. Turn debugging off if you used it.

To go back, turn off the accessibility switch or uninstall Luma.

## Set up the extras
- **Your own videos:** `contract/videos.json` has sample films by Blender. Replace the titles and YouTube IDs, and keep each `id`, which the voice rules and `play_saved_video` use.
- **Siri:** [siri-shortcut.md](docs/siri-shortcut.md)
- **Claude and ChatGPT on your computer:** [mcp/README.md](mcp/README.md)
- **Claude and ChatGPT away from home:** deploy your own relay, as [mcp/README.md](mcp/README.md) describes. Then put `wss://<your relay>/projector` in `relay` in `home/res/values/values.xml` and build again. While it is empty, Luma hides that switch.
- **Your Mac's screen:** [mac/README.md](mac/README.md)

## Know the limits
- Home Wi-Fi traffic between the phone and Luma isn't encrypted. Someone able to record it could copy a phone's key.
- YouTube's own ads are up to YouTube. Luma only keeps its home screen free of them.
- Nothing can turn the projector on except its own remote or button.
- On the tested projector, Wi-Fi often adds half a second to a tap.
- "Tested" results come from one unit. `docs/` and `evidence/` say what was seen on it, simulated or not tried. Names, videos and device names in this repository are examples.

## Where things are
| Folder | What it holds |
|---|---|
| `home/` | The Luma app, with the phone page |
| `probe/` | The test app that shows what a projector allows |
| `core/`, `contract/` | Command rules, saved videos and test cases shared by every part |
| `mcp/` | The server for Claude and ChatGPT, and the relay for use away from home |
| `mac/` | The menu bar app that casts a Mac |
| `mcp-mock/` | A pretend projector for testing assistants. Controls nothing |
| `tools/`, `tests/` | Measuring scripts and simulated tests |
| `docs/` | [Supported projectors](docs/supported-projectors.md), [porting](docs/porting.md), [status](docs/status.md), [decisions](docs/decisions.md) and device findings |
| `evidence/` | Measurements from the tested projector |

## Licence
[MIT](LICENSE). The Mac app uses a method from [airplay-screen](https://github.com/drumandbytes/airplay-screen), also MIT ([its licence](mac/LICENSE-airplay-screen)). Wallpaper photos load from Wikimedia Commons and keep their own licences, which Luma shows with the photographer's name.

Not affiliated with WZATCO, E GATE, Crossbeats, or any other company named here.
