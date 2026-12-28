# Can Luma be the Home screen? 27 December 2026

Probe 0.4 on the projector, Home test switched on.

| Check | Result |
|---|---|
| Remote's Home button with the Home test on | The projector's own Home opened, with no choice offered (owner) |
| Android's "Default home app" page (button 14) | Exists, but lists only "Desktop", the projector's own Home (photo) |
| Home apps that Android reports to the probe | Only `com.jixin.launcher5` |
| The same Home test on standard Android 13 code | Registers as a Home app (**simulated**, probe 0.6 test) |

## Probe 0.6

| Check | Result |
|---|---|
| Home test found by its name | Yes |
| Home test found as a Home app inside the probe's own package | Yes |
| Home test in Android's list of all Home apps | No, only the stock Home |
| Android's own question, "Set Luma Probe as your default home app?" (button 22) | Appears, but offers only "Desktop", so nothing can be set (photo) |

**Conclusion:** the probe is set up correctly, and the projector's firmware leaves other Home apps out. Luma can't become the Home app through Android's standard settings here.

Not tried: setting it over adb, which needs debugging and may meet the same filter, and disabling the stock Home, which needs the owner's approval and could leave the projector without a Home.

## What the owner chose instead
Luma opens itself when the stock Home appears. Probe 0.8 tests it: button 23 turns it on (off by default), and button 24 opens the stock Home until Luma is opened again. While it is on, Android tells the probe only when the stock Home's own window appears. It hears nothing about other apps and never reads the screen. Checked in simulation only.

## Probe 0.8 on the projector, reported by the owner
- Home on the remote, from YouTube: Luma opened. The stock Home was not seen to flash.
- Button 24: the stock Home opened and stayed.
- Home on the remote with Luma open: stayed in Luma.
- The journal shows Luma covering the stock Home three times out of three, after 402, 94 and 78 ms.

## After a restart, probe 0.8

Luma opened by itself. The owner counted under 10 seconds, probably from when the picture appeared.

| Time after Android started | Event |
|---|---|
| 42.3 s | Arrow-key permission connected |
| 43.0 s | Luma asked to open over the stock Home |
| 43.1 s | Receiver started |
| 44.1 s | Luma on screen |
| 45.7 s | luma.local ready |
| 149.3 s | BOOT_COMPLETED, too late to be useful |

No errors. The address changed again and luma.local followed it. Not yet tested: Home from Prime and from HDMI, and the volume, focus and keystone controls.

## Fault found on the device, probe 0.8

After the restart, Home from Prime and from the keystone settings showed the stock Home. The owner had to press Home twice. The journal has no `home_covered` line after the startup one, and the arrow-key permission stayed connected.

Likely cause, not proven: at startup Android may name a placeholder as the Home app, and 0.8 then listened to that package only. Button 24 also kept the stock Home allowed until Luma was opened again.

Probe 0.9 remembers the real Home app, lets the next return Home open Luma after button 24, and records which Home it listens to. Simulated tests pass. **Not yet tested on the device.**

## Probe 0.9 after a restart: works on the device

Luma was on screen 41 s after Android started. The stock Home then appeared and was covered four more times, taking 136, 484, 791 and 265 ms. The owner confirmed that Luma opened. The journal does not name the app that was open before each Home press.

Android named the right Home app at this startup, so the placeholder explanation above is not supported. Button 24 in 0.8 fits better: it kept the stock Home allowed until Luma was opened again. That is fixed in 0.9. No errors.

The owner confirmed on the projector that volume, focus, keystone and HDMI still work normally, and that Home returns to Luma from HDMI.
