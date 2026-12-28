# Projector checklist (Stage 0A and 0B)

Tick off what you see. "Didn't work" is a useful result. If anything looks wrong, go to **Undo everything** at the end.

## A. Look around first (10 minutes, installs nothing)
1. Settings > About: photograph the Android version, build number and storage. Cover the serial number.
2. Find the YouTube app and note its version. Open Part 6 by hand once, to confirm sign-in and Premium.
3. Look for **Default apps > Home app** in Settings. Note whether it exists and what is selected.
4. Note which app store is installed.

## B. Install the test app without adb
This projector hides Android's build number and Developer options, so start without adb. Any small USB stick formatted as FAT32 or exFAT should do.

**No USB stick:** put `luma-probe.apk` alone in an empty folder on the Mac and run `python3 -m http.server 8000` there. Open `http://<Mac address>:8000` in the projector's browser, download the file and open it. Press Ctrl+C on the Mac afterwards. Allow installs for the browser only, then continue at step 4.

**With a USB stick:**
1. On the Mac, copy `luma-probe.apk` to the stick and eject it.
2. Plug it into the projector's USB port. Open the file manager, then the stick, then `luma-probe.apk`.
3. If Android says it can't install unknown apps, allow it **for the file manager only**. Turn that off again after installing.
4. Open **Luma Probe**. Installing it does not change Home or grant any permission.
5. Press button 1. Then press button 5, and note the address and code on the right.
6. On the Mac, on the same Wi-Fi: `LUMA_CODE=<code> python3 tools/receiver_watch.py <address> --fetch`. This saves the device report over Wi-Fi, without adb.

**Then look for the hidden settings.** This is optional and only helps the baseline.
1. Button 17 opens Android's own About page, if the firmware still has it. Press OK on **Build number** seven times.
2. Button 18 opens Developer options. Look for **Wireless debugging**.
3. If a screen is missing, the app says so. Tell me, and carry on without adb.

## C. Baseline

### Without adb
Do this on the original Home screen.

| Measurement | How | Quality |
|---|---|---|
| Android version, RAM, storage, display, Home app, YouTube version | Button 1 | Good |
| Free memory over 5 minutes | Turn on the receiver, go to stock Home and wait 6 minutes. Then `--fetch` | Good. Includes the probe's own small use, which is logged too |
| Start after a restart, five times | iPhone slow-motion video, from the logo to a usable Home | Rough, and it includes Android's own start |
| Return to Home, ten times | iPhone slow-motion video of the Home key and the screen together. Count frames | Rough |
| Smoothness | iPhone slow-motion video while moving around Home | By eye only |
| CPU use, other apps' memory, exact dropped frames, listening ports | Android doesn't show these to ordinary apps | **Not possible without adb** |

Repeat the memory and video steps after 30 minutes of video.

### With adb, if section B turned up Wireless debugging
Pair with `adb pair <address:port>` and the code shown, then `adb connect <address:port>` with the separate connect port. Restart the projector, wait two minutes, then run:
```
tools/baseline.sh info
tools/baseline.sh launch
tools/baseline.sh idle
tools/baseline.sh navigation
```
Play a video for 30 minutes, then repeat the last three with the label `after-30-min-video`. The receiver must be off for these.

## D. Test the projector

Test in this order, so each result is seen with permissions denied first.

| # | Do this | Record |
|---|---|---|
| 1 | Button 1, device report | Done |
| 2 | Button 3, open video | Right video? Played by itself, or stopped at a title page? Seconds to first picture? Sound? |
| 3 | Button 4, then switch to YouTube, another streaming app, HDMI and stock Home, one run each | Did Part 6 open over it? Any prompt? |
| 4 | Button 7, then open Part 6 | Should say `no session` or `unavailable` without permission |
| 5 | Button 6, allow **playback status**, then repeat 3 and 4 | Did either change? |
| 6 | Button 8 with Part 6 playing | Paused, then resumed? |
| 7 | Button 9 with Part 6 playing | Jumped to 1:00? |
| 8 | Button 11 with YouTube open | Nothing should move |
| 9 | Button 10, allow **arrow keys**, then repeat 8 | Which of Down, Right, Up, Left, OK, Back, Home really moved something? |
| 10 | The same keys on the physical remote | Any that stopped working? |
| 11 | Only if step 3 failed: button 12, then repeat step 3 | Does it open now? |
| 12 | Button 13, then button 14 | Is there a Home chooser? Does the Home key open the probe? Can you pick stock Home again? |

If a permission is greyed out, open App info for Luma Probe, press the three dots and choose **Allow restricted settings**. Android 13 does this to apps installed outside a store. Record whether the menu exists.

## E. Receiver, about 75 minutes
1. Button 5. The screen shows an address and a code.
2. On the Mac: `LUMA_CODE=<code> python3 tools/receiver_watch.py <address> --minutes 60`
3. Play Part 6 and other videos. During the hour, switch apps a few times and turn Wi-Fi off for one minute.
4. Force-stop the probe from App info, wait a minute, then open it again. A force stop is expected to keep the receiver off until then.
5. Turn debugging **off** if it is on, pull the power, start again and don't open the probe. Run the watch for 5 minutes.
6. Check that the permissions from D are still on.
7. From the Mac: the same command with `--play` while another app is open, again after 30 minutes idle, and once right after a restart.
8. Finish with `--fetch`, which saves the report and test log into `evidence/`.

## F. The name luma.local (probe 0.3)
Install 0.3 over 0.2, without uninstalling, so this also tests an update.

1. Open Luma Probe. Are both permissions still allowed? Did the receiver come back by itself?
2. The right side should show **Name: luma.local**. Any other text there is the finding.
3. On the Mac: `curl http://luma.local:8765/` should say "Luma Probe is here". Time 20 lookups.
4. On each iPhone, on home Wi-Fi: open `http://luma.local:8765` in Safari, then fetch it in Shortcuts.
5. Restart the projector, wait 5 minutes without opening the probe, and repeat 3 and 4. The IP address should differ and the name should not.
6. Turn the projector's Wi-Fi off for one minute and on again. Repeat 3.
7. If the name is unreliable: button 20 opens Android's Wi-Fi IP settings, if the firmware has them. Look for a static address, but don't save one yet.

## Undo everything
1. Settings > Default apps > Home app: choose the original.
2. Uninstall Luma Probe (button 19). This removes its permissions, code and log, and Android returns to stock Home.
3. Turn off anything you enabled: the "adb enabled" switch, wireless debugging, Developer options, and the file manager's permission to install apps.
4. Press Home, and check focus, keystone, HDMI and volume with the physical remote.
