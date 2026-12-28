# The maker's own controls

Read on 27 December 2026 from copies of `com.jixin.dispatcher` and saved package dumps. **Nothing here was called on the projector.** None of it is documented by the maker, so using any of it needs the owner's explicit yes. A firmware update can break it.

## How it is reached
`ContentResolver.call(content://<authority>, "<method>", null, extras)`. The dump shows the providers exported without a permission, and no check of the caller was seen. The dispatcher runs as the system user. The stock Home finds authorities through `content://jx.servicesmanager.provider/servicesManager`, method `queryAuthority`, extra `serviceName`.

| Control | Authority | Methods and arguments |
|---|---|---|
| Lamp level | `jx.device.provider` | `screenBrightness`; `adjustScreenBrightness`, `value`: int, range not known |
| Lamp off and on | `jx.device.provider` | `standbyScreen`, `wakeupScreen`, `isStandbyScreen`. Off also sets `jx.temp.temperature.is.pause`, effect on heat control not known |
| Temperature | `jx.device.provider` | `temperature`, returns `value`: float |
| Picture mode | `jx.pqmode.provider` | `always` (list), `currentMode`, `changeMode` with `mode`: standard, vivid, soft, movie, sport, definition, game |
| Brightness, contrast, hue, sharpness | `jx.pqmode.provider` | get and set, int. Extra names inferred, ranges not known |
| Colour temperature | none found | Only in the vendor library |
| Auto focus and keystone | `jx.focussettings.provider` | `all`, `isShow`, `enabled`, `enable`, `disable`, `exec`, with `key`: autoFocus, trapezoidAuto, trapezoidTB, autoBalance, autoAvoidance, autoCurtain |
| Manual focus | `jx.focusmanual.provider` | `cw`, `ccw`, `stopCWOrCCW`, `isLimit`. Moves the lens motor, so always stop it |
| Manual keystone | `jx.keystone.provider` | `enable`, `disable`, `reset`, `readCurrentScreenPoint`, `write`, 16 corner nudges |
| Zoom | `jx.keystone.provider` | `enlargeScreen`, `reduceScreen`, `readCurrentScreenPercentage`, `readMinScreenPercentage`, `writeScreenPercentage` (float) |
| 4:3 or full | `jx.keystone.provider` | `isScreenOrigin`, `isScreen4W3H`, `scaleScreen4W3H`, `reset` |
| Orientation | `jx.projectortype.provider` | `orthographicForward`, `orthographicRear`, `hoistingForward`, `hoistingRear` |
| Inputs | `jx.inputsource.provider` | `all` lists them, plus CEC and ARC switches. No switch to an input |
| Fan | `jx.fan.provider` | `currentRpm`, `changeRpm`, `changeAllRpm`. **Never change it from Luma** |
| Speaker level and output | `jx.sound.provider` | `currentHornPower`, `hornPowerClosedInterval` (range), `changeHornPower`, `allSoundChannel`, `changeSoundChannel` |
| Sound mode | `jx.soundeffects.provider` | `all`, `currentSoundEffects`, `changeSoundEffects` |
| When mains power returns | `jx.poweronmode.provider` | `isStandby`, `isImmediacy`, `isLast`, and `changeTo...` for each |
| Sleep timer, scheduled on or off | none found | The settings app is not among the copies |

**Never expose:** `standbyPower` (sends the power key), the boot logo, launcher and language methods in `jx.device.provider`, fan changes, and `SYSTEM_SHUTDOWN` in the dispatcher. Never pass on a method name that came from an assistant.

## Settings screens
`com.jixin.settings5` opens `jixin.intent.action.` + `FOCUS_SETTINGS`, `PROJECTION_TYPE`, `INPUT_SOURCE`, `INPUT_SOURCE_SELECT`, `INPUT_SOURCE_LIST`, `ASPECT_RATIO_CALE`, `BRIGHNESS_MODE` (maker's spelling) or `SETTINGS`. Opening a screen for the user to choose in is the gentler option. Behaviour not tried.

## HDMI
`com.droidlogic.tvinput` registers Android TV inputs Hdmi1 to Hdmi4 and others, treated as passthrough. That does not show which ports exist. TvInputManager's live list was not read. No HDMI target was found in the stock Home's tile code.

## Before any write
Read the current values and ranges first, from Luma itself and not from adb, to prove that Luma has access.
