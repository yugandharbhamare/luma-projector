# Status

**Stage 0, 26 December 2026.** Everything that doesn't need the projector is built. Stage 0 is not passed until the projector results are in.

**Probe installed on the projector, 26 December 2026** (owner confirmed). The device report is in the [device matrix](device-matrix.md), and button 3 opened the correct Part 6 video. Button 11 moved around YouTube with every key. The first measurements are in [the baseline](../evidence/2026-12-26-stock-home-baseline.md).

| Part | State |
|---|---|
| 0A baseline | Launch, return and smoothness measured on the **device**. Idle measured on the third try, with YouTube still loaded. After-video runs and Home recovery not done |
| 0B probe | On the **device**: exact video, launch over other apps, arrow keys, playback control, restart and a 60-minute connection all work. Home replacement, Wi-Fi interruption, process loss and update not tested |
| 0C assistants | Mock works over stdio and local HTTP. Claude Code finds its tools. iPhone clients **untested** |

## Test results
| Test | Result |
|---|---|
| `tests/run.sh`, shared cases and playback claims | 63 checks, 0 failed |
| `tests/robolectric/run.sh`, real app code on simulated Android 13 | 11 of 11 passed |
| `npm test` in `mcp-mock/` | 12 of 12 passed |
| Android emulator | Not run. This build machine has no hardware virtualisation |

The simulated tests can't show whether YouTube opens, Android blocks a launch, arrow keys move anything, or the receiver survives.

## Reproduce
```
export ANDROID_JAR=... R8_JAR=... ANDROID_JAR_INSTRUMENTED=...
probe/build.sh                 # build/luma-probe.apk
tests/run.sh
tests/robolectric/run.sh
cd mcp-mock && npm ci && npm test
```
Built with JDK 21, aapt2 and apksigner from Ubuntu 24.04, R8 8.7.18, and Robolectric's Android 13 jars (`android-all` and `android-all-instrumented`, 13-robolectric-9030017). The probe signing key stays on the build machine, so a rebuilt probe may need the old one uninstalled first.

To try the mock in Claude Code on the Mac: `claude mcp add luma-mock -- node "$PWD/mcp-mock/server.js"`. Then ask it to play Part 6 on the projector, and record whether it asked for approval. Remove it with `claude mcp remove luma-mock`. Never expose the mock through a tunnel, because it has no sign-in.

## Rollback
Nothing has changed on the projector. After testing, follow "Undo everything" in [projector-checklist.md](projector-checklist.md).

## Luma 0.4 (Stages 2 and 3, started 27 December)
Built from `home/`. The 0.1 Home screen, the Home button and startup work on the **device** (owner). Pairing, Part 6 and the app buttons work from the owner's iPhone with 0.2 (**device**). Pause and resume were slow and unreliable there. 0.3 changes them: 9 simulated tests pass, and one pause took 0.9 s and one resume 0.8 s on the **device**. The owner's Siri Shortcuts all worked on 27 December (owner report; by voice or by tap is not yet confirmed), also after a restart. 0.4 adds YouTube search, which works on the **device** from the phone page (owner), and one Ask Projector shortcut, which works on the owner's iPhone and the **device** (owner). The owner made it with the Shortcuts app's description box; the text is in `docs/siri-shortcut.md`.

- Each phone has its own random key. The projector stores only its hash, and removing one phone leaves the others working.
- A phone can use the projector like the remote: arrows, OK, Back, Home, volume, mute, pause, resume, YouTube search, any installed app, Projector Settings, and HDMI through the stock Home. Since 0.8 it can type into another app only as a search. It cannot send links or turn the projector on. Ask Projector understands the same requests except arrows, OK and Back.
- Commands need POST, Luma's own address and a paired key. A pairing code works once and only while it is on screen.
- **Limit:** home Wi-Fi traffic to Luma is not encrypted. Someone able to record it could copy a phone's key.
- HDMI opens the stock Home, because no direct route is known.
- The signing key is kept outside the repository, in a private place. Without it an update needs an uninstall first.

**0.5 (27 December; works on the device, owner):** the phone page becomes a full remote. 10 simulated tests and the page test in Chrome against a stand-in pass. The owner said "this works" without naming each control. Quick taps travel together in order, taps older than 2.5 s are dropped on the phone, and a repeated request presses once.

**0.6 (27 December, not yet on the device):** the phone page is redesigned as one screen: a pad to tap or swipe, app pictures, play or pause, 10-second skips, volume, and one box for searches and commands. 10 simulated tests and the page test in Chrome pass. Skips and play or pause outside YouTube use Android's ordinary media keys, so each app decides. The microphone button opens the Ask Projector shortcut. That hand-over, the Home Screen icon and the real app pictures are untested on an iPhone.

**0.7 (27 December, installed; the owner has used its search, speed not yet reported):** 0.6 was never installed; 0.7 includes it. The background is a photo of a real place that drifts slowly, on Home and on the phone, with glass panels on it. A new place loads from Wikimedia Commons every 30 minutes while Home is on screen, from the fixed list in `home/places.json` (four places so far, not yet looked at; more are being chosen). The last 12 stay on the projector for when the internet is down. Motion stops when another app is in front. The glass uses a small copy of each photo that was blurred once, because live blur is too heavy for this projector. If more than 10% of at least 300 frames take over two screen refreshes, the photo stands still until Luma restarts. Volume is a slider that moves from where it is. The phone page can show Luma's memory and slow frames. 12 simulated tests and the page test pass; speed on the projector is not measured.

**0.8 (27 December, installed; the owner reported that only the first photo moves and that search still went to YouTube):** the search box searches in the app that is open, a warm frame marks the selected item in other apps, and the wallpaper can be changed or kept from Home and the phone. Search and marker need a second accessibility switch, "Luma: search and marker in other apps", which is off until the owner turns it on and is the first part of Luma that can look at the screen. It looks only when a phone searches or presses a key, stores nothing, and refuses pages that mention passwords, sign-in or payments. 13 simulated tests and the page test pass. **Untested:** whether Prime Video, JioHotstar and Sony LIV show Luma their search box and selection at all. YouTube draws its own screen, so the frame probably can't appear there.

**0.9 (27 December, installed; the owner reported that search still failed outside YouTube and that arrows from the phone are hard to control):** the phone page has three steps: apps and projector settings; then search and arrows for a streaming app; then arrows, play, skips and volume while it plays. Other apps get only the arrows and an optional video step. Each search names its app and never falls back to YouTube. Motion: the likely causes were the speed limit in 0.7, which stopped the photo for good after 15 seconds, and a new chain of frames started with every photo. Now a struggling projector first gets half as many frames, then a still photo, and each new photo tries again. Places: 31 checked by eye, and every other photo is a new find from Wikimedia Commons' featured landscapes, filtered by size, licence, brightness and detail, but not seen by anyone first. 13 simulated tests and the page test pass.

**0.10 to 0.12 (27 December, installed and tested over Wireless debugging):**
- **Search, verified on the device:** Sony LIV and Prime Video open their own results through a link (Prime asks for the profile first). YouTube as before. JioHotstar is signed out, so it is untested. Netflix there is an old phone version that cannot be opened.
- **Touch area in the shape of the screen, verified on the device through the same requests the phone sends:** in Sony LIV and the projector's Settings the selection jumps to the tile touched, in 0.1 to 0.2 s on the projector. YouTube and Prime Video hide their tiles, so sliding sends arrow steps. The page itself passes a browser test, but was not tried on an iPhone.
- **Wallpaper motion, verified on the device:** three new photos in a row all moved. After a minute without the remote, the photo draws half as often: 6.5% of one core instead of 15%.
- **Delay:** ordinary Wi-Fi traffic to the projector is held for about half a second before it reaches Luma. See evidence/2026-12-27-search-and-delay.md. A web page cannot avoid it.

**0.14 to 0.16 (27 December, 0.16 installed and tested over Wireless debugging, `evidence/2026-12-27-one-screen-remote.md`):**
- The phone page is one screen with arrows on Home and in every app. Taps leave at once and are kept in order.
- `/do/watch` plays an exact YouTube video. It works on the device.
- A QR code on Phones opens the remote and adds the phone. Read from a screenshot, not yet scanned with a phone. A second iPhone was added in Safari and works (owner).
- An outgoing connection to Luma's relay, for Claude and ChatGPT away from home. The owner approved it. The switch is off until the owner turns it on, so it is untested.
- **Limit:** ordinary Wi-Fi taps from the Mac still took up to 2 to 6 s at worst, and some were dropped as too old.

**Luma Probe was uninstalled on 27 December (owner).** It was reinstalled later to reach Developer options. After a restart Luma opened by itself without it (owner).

## Next action
1. Slow replies: documented limit of about 0.5 s, sometimes 2 to 4 s (`evidence/2026-12-26-reply-time.md`). Try 2.4 GHz only if the owner wants to.
2. `luma.local` works from the Mac and one iPhone, also after a restart (**device**). Still to try: a one-minute Wi-Fi interruption, Safari, Shortcuts and a second iPhone.
3. Home: works on the **device** with probe 0.9, also after a restart (`evidence/2026-12-27-home-replacement.md`). Volume, focus, keystone and HDMI work normally with it (owner).
4. Receiver: a force stop.
5. Ports 3333 and 5555 were closed on 27 December. Show the state of USB and wireless debugging in a later Luma version.
6. With debugging on briefly: repeat the baseline after 30 minutes of video. Then turn it off and restart.
7. Turn on the relay switch and test Claude on the iPhone (approved by the owner on 27 December).

**0.17 to 0.20 (27 December, 0.20 installed):**
- One entry for each phone, behind "Added phones". A QR scan never asks for a code. Checked on the **device** with two fresh browsers.
- 0.18's "Turn off" used Android's sleep and froze the projector (owner). Its power had to be cut at the wall. 0.19 removed it.
- 0.20's power button opens Android's own power menu. On the **device** (owner), Power off there stopped the lamp and fan, and the projector's own remote started it again. The log ended before the shutdown, so a clean shutdown is not shown there. It cannot be turned on over Wi-Fi.
- 17 simulated tests and the page test pass.

**0.21 (27 December, built, not installed):** phase 1 of chat control. Claude and ChatGPT get arrows, scrolling, typing, mute, wallpapers, settings pages, a full status and a list of what is possible, with checked replies and separate rights. 22 simulated tests pass. **Untested on the device:** the package name of Android's power menu, whether the maker's settings pages open, the HDMI list, typing in real apps, and speed and memory.

**0.21 on the device (27 December, over Wireless debugging):** installed over 0.20, all 7 added connections and permissions kept, assistants' rights off, no Luma crash. Memory 26 to 32 MB, as before. Android's older count says 0% slow frames and its newer one 100% on both versions, so smoothness is not settled. Android lists HDMI 1 and AV 1 as inputs. The power menu's package name is not checked yet. Two debugging settings switched on by themselves during the test, cause not known.

**0.22:** the names Connections and Settings, and the corrected settings pages. 22 simulated tests and the page test pass.

**0.22 on the device (27 December):** installed over 0.21. New names show, 7 connections and permissions kept, phone page loads, relay connected, no Luma crash, sound page opens without a chooser. Memory about 48 MB counting 36 MB swapped out (one reading, two minutes after the install), just under the 50 MB limit, so measure again after normal use. The redirects to Settings are tested in simulation only.

**0.23 on the device (27 December):** installed over 0.22. 7 connections and permissions kept, relay connected, no Luma crash. Memory 27 and 32 MB counting swap, about 6 minutes after the install, so the 48 MB seen with 0.22 did not last. The iPhone icon and the scan-first page still need a check on a real iPhone.

**0.24 to 0.25.2 on the device (27 December):** each installed over the one before, with permissions and connections kept and no Luma crash in the minutes checked. 0.24 lets an assistant read the screen, 0.25 choose a setting by name; see [screen understanding](screen-understanding.md). Memory counting swap, 5 minutes after the install: 46 MB (0.25), 31.6 MB (0.25.1) and 34.4 MB (0.25.2), limit 50. Idle on Luma Home with 0.24 took 6.2% of a processor core, over the goal of 1%, probably because the wallpaper moves; behind Settings it took 0.1%. Not measured again since. 26 simulated tests and the page test pass.

**0.26 and 0.27 on the device (27 December):** permissions and connections kept, no Luma crash in the minutes checked. 0.26 adds [casting the Mac](../evidence/2026-12-27-mac-casting.md), 0.27 jumping to a time in a video. Memory counting swap: 0.26 took 35 to 42 MB with the Mac connected; 0.27 took 50.0 MB one minute after the install and 28.8 MB after five, limit 50. 0.26 used 5.3% of a processor core on Luma Home, still over the goal of 1%. 28 simulated tests and the page test pass.
