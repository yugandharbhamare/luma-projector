# Device matrix

Labels: **device** (seen on the real thing), **simulated**, **documented**, **blocked**, **untested**.

## Projector
| Item | Value | Label |
|---|---|---|
| Model | WZATCO Yuva Go Pro Fully Automatic, black, ASIN B0DRJB9417 | documented |
| Android | 13 (SDK 33), security patch 2023-04-05 | device |
| Firmware | `lzs2-userdebug 13 TQ2A.230405.003.E1 10 test-keys`, tagged release-keys. Reports itself as Google `t950s_be311`, Amlogic | device |
| Architecture | 32-bit only (armeabi-v7a) | device |
| RAM | 958 MB total, 249 MB available with the probe open. Flagged as a low-RAM device | device |
| App storage | 4,121 MB total, 1,621 MB free | device |
| Display | Physically 1920x1080 at 60 Hz, with the interface overridden to 1280x720 at 200 dpi | device |
| Android TV | Yes | device |
| Home app | `com.jixin.launcher5`, the only one that offers itself as Home | device |
| App store | Google Play for TV | device |
| YouTube | The TV app, `com.google.android.youtube.tv` 8.03.302 | device |
| Widevine | L3, so streaming apps may be limited to below HD | device for the level, the effect is untested |
| Debugging | USB and wireless debugging both off after the last restart. `ro.debuggable=1` | device |
| **Second adb port, 3333** | Open on the network during testing, with `ro.adb.secure` empty, which on standard Android means adb does not ask for authorisation. **Closed after a restart**, along with wireless debugging, when checked from the Mac about 2 minutes later. The address was matched by the projector's announced name, not by a second check. Not known: what opens it, whether it opens later, and whether it accepts strangers | values from device, consequence untested |
| Remote | Up, Down and OK arrive as normal Android keys | device |
| Unrecognised app | `com.clap.netflix`. Netflix's own Android package is `com.netflix.mediaclient`. Origin unknown | device |
| Developer options | Hidden in the vendor's Settings. **Wireless debugging exists**, and the owner turned it on for testing on 26 December 2026. Must be off at the end | device, reported by owner |
| adb over Wi-Fi | Works through Wireless debugging pairing. Port 5555 is refused | device |
| Listening ports | 28 TCP ports on all interfaces, including 3333 (adb), 6466 and 6467 (typical of the Android TV remote service), 8008 and 8009 (typical of Google Cast). Most of the others are unidentified | device |
| Android TV remote service | Installed, 7.00 | device |
| Debugging ports 3333 and 5555 | Both closed on 27 December, refused 3 of 3 plain connections. | device |
| Screensaver | Comes on after 5 minutes, through `com.jixin.settings5` | device |

Source: probe button 1, photographed by the owner on 26 December 2026.

## Capabilities
| Interaction | What Android documents | On this projector |
|---|---|---|
| Replace Home | Any app can offer itself. The owner chooses | untested |
| Open an exact video from Luma | Ordinary link to the YouTube app | **Works.** Part 6 opened from button 3 with Luma Probe on screen (device, reported by owner, 26 December 2026). It plays by itself, reported as playing after about 11 s cold and 3 to 5 s warm. Sound works (owner report) |
| Open a video from the background | Restricted. A visible window or "display over other apps" are listed exceptions. Android documents that low-RAM (Go) devices don't offer drawing over other apps, so that fallback may be missing here | **Did not open** over Prime Video with no extra permissions and the receiver not known to be on (device, reported by owner, 26 December 2026). **Opened** over another app once arrow keys (accessibility) were allowed. A later photo of the probe shows playback status and drawing over other apps still not allowed, and the receiver off, so arrow keys is the permission that made the difference. **It opened again after a restart**, with nothing set up again (owner report) |
| Arrows and OK in other apps | Accessibility actions were added in Android 13 (API 33) | **Works.** Down, Right, Up, Left, OK, Back and Home all acted inside YouTube from button 11 (device, reported by owner, 26 December 2026) |
| Playback status, pause, seek | Media sessions, after notification access is granted | YouTube reports state, pause and resume work, seek is advertised (device, over adb). **The title is missing for the first seconds**, so identity can only be confirmed a little later. Through the probe's own permission, over Wi-Fi with debugging off: state, pause, resume and seek all work, and Part 6 is confirmed by title, not by ID (device) |
| Receiver after a restart | Apps are told when Android has started | **Works.** Turned on, then restarted: the receiver came back by itself and ran for at least 10 minutes before the probe was opened. It took 195 seconds, because Android's start-up message came late. It used about 7 MB. In the earlier photo it was off, and it isn't known whether it had been on |
| Receiver over an hour | Android may stop background apps when memory is short | **Stayed up.** 360 of 360 checks answered during normal use (device). Replies were slow, at 0.8 s median. Wi-Fi interruption and process loss: untested |
| Permissions for sideloaded apps | May need "Allow restricted settings" | Not needed. Both the arrow keys and playback status switches could be turned on directly (device, photo and owner report, 26 December 2026). **Both survived a restart**, and Android reconnected both services before the probe was opened (photo). Surviving an update: untested |

## Assistants
| Client | What is documented (26 December 2026) | Status |
|---|---|---|
| MCP SDK test client | Not applicable | Both tools found and called, over stdio and local HTTP. **simulated** |
| Claude Code | Local MCP servers | Connected and found both tools. A model-made call is **blocked** here, because Claude Code isn't signed in |
| Claude Desktop | Local MCP servers | untested |
| Claude iPhone chat | Remote connectors work in the mobile apps. Add them on the web first. Needs a public HTTPS address on port 443 | untested, needs a deployment |
| Claude voice | Connected tools work in voice. Custom ones aren't mentioned | untested |
| Claude Duet | On iPhone and available in India on Pro, Max, Ultra and Team. Uses apps already connected in Claude. Custom ones aren't mentioned | untested |
| ChatGPT | Developer mode is documented for the web. A third party reports that personal Pro is read-only for custom servers | **deferred**. OpenAI's plan page could not be read |
| Dot | No OpenAI statement found on custom MCP servers | **deferred** |

Sources: [Claude custom connectors](https://support.claude.com/en/articles/11175166-about-custom-connectors-remote-mcp), [connector FAQ](https://claude.com/docs/connectors/faq), [voice mode](https://support.claude.com/en/articles/11101966-use-voice-mode), [Duet](https://support.claude.com/en/articles/17631495-get-started-with-claude-duet), [ChatGPT developer mode](https://developers.openai.com/api/docs/guides/developer-mode.md), [third-party note on ChatGPT plans and dots](https://zerosettle.io/blog/chatgpt-dots-zerosettle-plugin/), [Android background launches](https://developer.android.com/guide/components/activities/secure-bal), [Android 13 accessibility additions](https://developer.android.com/sdk/api_diff/33/changes/android.accessibilityservice.AccessibilityService), [restricted settings](https://bayton.org/android/android-13-restricted-permissions/).
