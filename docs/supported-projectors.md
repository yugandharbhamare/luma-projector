# Supported projectors

Luma was built and measured on **one** projector. Everything else here is a prediction from public reports. If your model isn't "Tested", run the probe in [the porting guide](porting.md) first.

## What Luma needs
| Need | Why | Without it |
|---|---|---|
| Android 13 or newer (API 33) | Arrows and OK in other apps, for the phone remote and assistants | On Android 9 to 12 the app installs, but arrows and OK don't work. Untested there |
| Installing apps from outside the store | Luma is an APK you build | No Luma |
| Accessibility services that you can switch on | Opens Luma over the maker's Home, presses keys | Luma is only an ordinary app that you open by hand |
| Notification access | Pause, resume, jump, playback state | Those controls don't work |
| Wi-Fi shared with your phone | Phone page at `http://luma.local:8765` | The projector's own remote still works |

About 1 GB of memory is enough. Projectors that aren't Android, or that can't install APKs, won't work.

## Models
| Projector | Status | Evidence |
|---|---|---|
| **WZATCO Yuva Go Pro (Fully Automatic)** | **Tested** with Luma 0.27 | Android 13, board `t950s_be311`, Home `com.jixin.launcher5`. See the [device matrix](device-matrix.md) |
| E GATE Atom 3X | **Likely, untested** | One owner reports the same board, Android build and Home app ([device info](https://github.com/AbdurRashidMondal/egate-atom-3x-firmware/blob/main/docs/device-info.md)). Focus is manual, so there is no autofocus page to open |
| Crossbeats Lumex Pro | **Likely, untested** | One report shows the same board and Android build, `com.jixin` software with a different Home app, and the same EShare mirroring, although it is described there as running Whale OS ([report](https://github.com/udhaykumarbala/cleanyourtv-app/issues/2973)) |
| WZATCO Yuva Go | **Likely, untested** | One owner reports Amlogic, 32-bit Android 13 and `com.jixin` software ([write-up](https://blog.selvalogesh.com/posts/projector-debloat-clean-launcher/)) |
| Unbranded projectors with board `t950s_be311` but no `com.jixin` packages, including some sold as HY300 or HY320 | **Needs porting** | Same chip, different maker's software ([example 1](https://github.com/vballestrini/t950s-projector-optimizer), [example 2](https://github.com/tqhit/cleanyourprojector/issues/2)) |
| Other Android 13 or newer projectors | **Needs porting**, unknown | Run the probe |
| Projectors with Android 9 to 12 | **Limited**, untested | No arrows or OK from the phone or assistants |

Model names are not proof. Makers change boards and software under the same name, so check your own unit.

## Check yours in a minute
With adb connected (the [porting guide](porting.md) says how):
```
adb shell getprop ro.build.version.sdk      # 33 or higher
adb shell getprop ro.product.model          # t950s_be311 is the tested board
adb shell pm list packages | grep jixin     # any result: same maker's software as the tested projector
adb shell cmd package resolve-activity --brief -a android.intent.action.MAIN -c android.intent.category.HOME
```
Without adb, install the probe and press button 1.

## Safety
- **Some budget projectors ship with an open root shell or malware.** The authors of both examples above report root access over the network without a prompt, and one reports a malware chain. Check yours before you pair it with an assistant or sign in to accounts.
- **Don't disable system packages.** One Atom 3X owner [reported a boot loop](https://github.com/AbdurRashidMondal/egate-atom-3x-firmware/blob/main/docs/troubleshooting.md) after disabling 14 of them. Luma doesn't need it.
- **Never install another model's firmware**, even when the board name matches.

## Add your projector
Open an issue with the model, the results of the commands above, and what worked in the [porting checklist](porting.md#4-check-it-works). Leave out serial numbers, network names and addresses. A model becomes "Tested" when the whole checklist passes on a real unit.
