# Bring Luma to your projector

For any projector that isn't "Tested" in [supported projectors](supported-projectors.md). Plan for an evening. Most of Luma is ordinary Android and needs no change. What differs is the maker's software: its Home, settings pages and mirroring.

## Rules that protect your projector
1. **Never make it sleep or lock from code.** On the tested projector the lamp and fan kept running, Wi-Fi died and its remote stopped working, so the power had to be cut. Luma only opens Android's own power menu.
2. **Never disable or uninstall system packages**, the maker's Home included.
3. **Don't call the maker's hidden controls** for lamp, fan or focus motor. [maker-controls.md](maker-controls.md) lists what was found on one model and never tried.
4. **Turn debugging off when you finish.** Then check that ports 5555 and 3333 are closed: `nc -vz <projector address> 5555`.

## 1. Get in
You can do everything without a cable or a USB stick.

- **Install over Wi-Fi:** put the APK alone in an empty folder on your computer, run `python3 -m http.server 8000` there, and open `http://<computer's address>:8000` in the projector's browser. Allow installs for the browser only.
- **Find Developer options:** makers often hide them. Try pressing the Android version or Build number seven times in Settings, About. If there is no such page, install the probe and press button 18.
- **adb over Wi-Fi:** in Developer options, open Wireless debugging, choose "Pair device with pairing code", then run `adb pair <address:port>` and `adb connect <address:port>`. The two ports differ. `adb mdns services` lists them. A projector with only an "ADB" switch may use port 5555 or 3333.

## 2. Run the probe
Build it with `probe/build.sh` (tools are in the [README](../README.md#build)), install it and follow the [projector checklist](projector-checklist.md). These answers decide what you can expect:

| Test | If it works | If it doesn't |
|---|---|---|
| Button 3: a video opens and plays | Exact videos will work | Install YouTube for TV and try again |
| Button 10, then 11: keys move in YouTube | The phone remote will work | Below Android 13 it can't. Pause, volume and opening apps still can |
| Button 4: a video opens from behind another app | Voice and assistants can start videos at any time | Allow button 10 first. It made the difference on the tested projector |
| Button 6, then 8 and 9: pause, resume and jump | Playback controls will work | A greyed-out switch: App info, three dots, "Allow restricted settings" |
| Button 23: Home opens the probe | Luma can take over the Home button | See "Home" below |
| Restart: are the permissions still on? | Luma will start by itself | You will have to open it after each start |

## 3. Change what is specific to the maker
Find your projector's names first:
```
adb shell cmd package resolve-activity --brief -a android.intent.action.MAIN -c android.intent.category.HOME   # its Home
adb shell cmd package resolve-activity --brief -a android.settings.SETTINGS                                   # its settings
adb shell pm list packages | grep -iE "setting|launcher|share|cast|mirror|bt"
adb shell dumpsys activity activities | grep -i resumed    # the page in front, while you open pages with the remote
```

| Part | Where | What to do |
|---|---|---|
| **Home** | `HomeAccess.java` | Usually nothing. It asks Android which app is Home and covers that one. If it finds the wrong app, for example a fallback Home, correct `stockHome` |
| **Settings app** | `MAKER` and `SETTINGS_NAMES` in `Control.java`, `<queries>` in `home/AndroidManifest.xml` | Replace `com.jixin.settings5` with yours |
| **Settings pages** | `PAGES` and `INSIDE_SETTINGS` in `Control.java` | Point focus, projection and aspect ratio to your maker's pages, or move them to `INSIDE_SETTINGS`, which opens Settings instead. A page that doesn't exist gives a polite error, not a crash |
| **Safety of OK** | `SETTINGS` and the word lists in `SearchBox.java` | Add your settings package if its name doesn't contain "settings". Assistants are refused OK on words such as reset or erase. The words are mostly English, so add your language |
| **Mirroring** | `Control.java` (`com.eshare`), `Capabilities.java` | If your projector uses something other than EShare, put its package there. Mac casting (`mac/`) needs an AirPlay receiver |
| **Apps in the first row** | `SUGGESTED` and `VIDEO` in `Apps.java` | Put your streaming apps first. The owner can also change them on screen |
| **Search inside apps** | `SEARCH_LINKS` in `Remote.java` | Sony LIV and Prime Video have a tested link. For another app, try its link with `adb shell am start -a android.intent.action.VIEW -d "<link>"` |
| **What Luma says is possible** | `Capabilities.java` | Correct every line that isn't true on your projector |
| **Picture size** | `home/src`, `home/res` | Check `adb shell wm size`. The tested projector draws apps at 1280x720. Look at the text size and margins on yours |

Then replace the sample videos in `contract/videos.json`, and raise `versionCode` in the manifest with every build.

### Common problems
| You see | Try |
|---|---|
| The maker's Home flashes or stays | Check that "Luma: Home button and phone remote" is on under Accessibility. Test after a restart too |
| `luma.local` doesn't open | Wait two or three minutes after a start. Phone and projector must be on the same Wi-Fi, not a guest network. Otherwise use the projector's address with `:8765` |
| Taps take half a second or more | Measure with `tools/latency.py`. On the tested projector its Wi-Fi delays packets, and no app setting helped ([evidence](../evidence/2026-12-26-reply-time.md)) |
| The picture stutters | "Check speed and memory" on the phone page. Luma drops frames, then holds the photo still, when the projector struggles |
| Screen reading finds nothing | Some apps, YouTube and Prime Video among them, draw their own screen and tell Android nothing |

## 4. Check it works
Do this with debugging off, on the real projector.

- [ ] Home on the remote opens Luma, from YouTube, HDMI and the maker's settings
- [ ] Luma opens by itself after the power was off
- [ ] The maker's Home still opens from HDMI in Luma
- [ ] Volume, focus, keystone, HDMI and the physical remote work as before
- [ ] A phone is added by scanning the QR code and moves around every screen
- [ ] A video plays from the phone, then pauses, resumes and jumps
- [ ] Android's power menu opens, and Power off stops the lamp and fan
- [ ] Memory stays under about 50 MB after 5 minutes
- [ ] Turning off Luma's accessibility switch brings the maker's Home back

## Go back
Turn off Luma's accessibility switches, or uninstall Luma. The maker's Home returns, because it was never changed.

## Port it with Claude or another coding assistant
Open this repository in Claude Code, on a computer on the projector's Wi-Fi, and paste:

> Help me bring Luma to my projector: [brand and model]. Read README.md, docs/supported-projectors.md and docs/porting.md first, and follow the rules in the porting guide without exception. Build the probe and give me one short set of steps at a time to test it. Record results in docs/device-matrix.md as seen on the device, simulated, documented or untested. Then change only what section 3 lists, run the tests, and take me through the checklist in section 4. Ask me before any public deployment, paid resource or system change.
