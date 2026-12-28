# Decisions

| Date | Decision | Why |
|---|---|---|
| 2026-12-26 | Plan 3.1 replaces the order in 2.0 and 3.0 | Owner's brief |
| 2026-12-26 | This projector only. No stick, Home Assistant or Supabase | Owner's choice |
| 2026-12-26 | The first test video is one fixed YouTube ID in `contract/videos.json` | Title and channel are read back from YouTube before it counts as verified. This copy has sample videos |
| 2026-12-26 | One contract and one set of cases for the Android router and the mock | The two can't drift apart unnoticed |
| 2026-12-26 | A launch from the background is reported as `unknown`, never `launched` | Android can drop it without telling the app |
| 2026-12-26 | `playing` needs a playing session and a matching media ID or exact title. The reply says which | An ID match is stronger evidence than a title match |
| 2026-12-26 | Another video's title is never returned | It may be private viewing |
| 2026-12-26 | Commands last 30 seconds at most, and a repeated request ID is refused | No stale or double playback |
| 2026-12-26 | The probe's Home option is off until switched on | Installing it can't change Home |
| 2026-12-26 | The probe's local connection is unencrypted, with a random code that dies with the probe | Test data only. The real remote needs its own pairing, preferably over HTTPS |
| 2026-12-26 | The probe is plain Java without Gradle or libraries | A 37 KB app that builds in seconds. The real app's build is a Stage 1 decision |
| 2026-12-26 | Install the probe by USB stick, and open hidden settings only through Android's standard screens | The vendor's menu hides them. If a screen has been removed, that is recorded and not worked around |
| 2026-12-26 | Design Luma at 1280x720 and size artwork to match | That is what the firmware gives apps. The 28 px text minimum at 1080p becomes 19 px here. One full-screen 32-bit image takes about 3.5 MB |
| 2026-12-26 | Don't depend on "display over other apps" | Android documents that low-RAM devices don't offer it. Test button 12, but plan for "return Home, then open" |
| 2026-12-26 | Target 32-bit ARM, with no native libraries unless needed | The firmware is 32-bit only |
| 2026-12-26 | Luma checks playback again for up to 20 seconds before giving a final answer | YouTube takes 3 to 11 seconds to play, and reports no title at first |
| 2026-12-26 | Stock Home is the bar to beat: 1.25 s cold start, 58.5% janky frames | First valid baseline |
| 2026-12-26 | Luma will ask for the accessibility permission | It is what lets a request open a video over another app, and it sends the arrow keys. It still cannot read the screen |
| 2026-12-26 | Start Luma's receiver from the accessibility service, not from Android's start-up message | The service connects 37 seconds after start. The message took 195 seconds |
| 2026-12-26 | Find out why replies take 1 to 3 seconds before building the phone remote | A remote that slow would feel broken. The target is under 150 ms |
| 2026-12-26 | Prime Video is on the first `open_app` list, with YouTube | Owner asked to switch to Prime from the chat |
| 2026-12-26 | Luma lists apps by the TV launcher category as well as the ordinary one | Prime Video is installed, but the probe only looked for ordinary launchers and did not list it by an obvious name |
| 2026-12-26 | The phone remote uses the name `luma.local`, which Luma answers for itself. A router reservation can't work | The projector showed three different hardware addresses across restarts, and its Wi-Fi menu has no static address setting |
| 2026-12-26 | Luma answers for the name in its own small class instead of Android's NsdManager | NsdManager on Android 13 advertises services but does not let an app choose the host name |
| 2026-12-27 | Accept about half a second for phone and voice commands. The phone page offers direct choices, not arrow-by-arrow movement | Five ways around the projector's Wi-Fi delay failed. No request was lost |
| 2026-12-27 | Luma opens itself when the stock Home appears, using the arrow-key permission. The stock Home stays installed and reachable | The firmware leaves other Home apps out of Android's own setting. Chosen by the owner |
| 2026-12-27 | Write a small Luma Home instead of forking CleanYourTV | Much of its code serves other TVs, and Luma's own code already opens over the stock Home (`docs/cleanyourtv-audit.md`) |
| 2026-12-27 | Ask Projector uses plain rules on the projector. Anything after "play" that is not one of the owner's saved videos becomes a YouTube search, and the owner picks with the remote | Asked for by the owner. No AI cost, no YouTube key, and the words are not stored. The search link is reported to work in YouTube's TV app on a Philips TV (https://github.com/tinteractive/MyTV/pull/31), and it works on this projector |
| 2026-12-27 | The phone page becomes a full remote with arrows. This replaces "direct choices, not arrow-by-arrow movement" | Asked for by the owner, to use the projector without its remote. The half-second delay stays, so taps are sent together and stale ones dropped |
| 2026-12-27 | One Siri shortcut per phone, Ask Projector. The single-command links are no longer on the page, but existing ones keep working | Asked for by the owner |
| 2026-12-27 | The pad takes both taps and swipes, on one screen that does not scroll | Apple's phone remote uses a touch area with buttons, Google TV and Fire TV use arrows. Taps stay exact despite the delay |
| 2026-12-27 | The microphone button opens the Ask Projector shortcut | Browsers do not give the microphone to unencrypted pages. Listening inside the page needs an HTTPS address, so look at it again with the assistant connection |
| 2026-12-27 | Moving photos, not looping video, behind Home | Asked for by the owner in the style of Apple TV and Momentum. The projector has 958 MB of memory and already dropped frames on its own Home, so video plus glass is a risk |
| 2026-12-27 | Place photos come from Wikimedia Commons, with the photographer's name on screen | Free licences, no key and no account. The request holds only the photo's name; Wikimedia still sees the home internet address |
| 2026-12-27 | Speed comes before looks | The owner: impeccable interface, amazing performance, no bloat |
| 2026-12-27 | A second, optional accessibility switch may look at the screen, for search in the open app and the marker | Asked for by the owner. It is separate, so the Home button and arrows still work without it |
| 2026-12-27 | The phone page goes from apps to search and arrows to video controls | Asked for by the owner. Search and video controls belong to streaming apps |
| 2026-12-27 | New wallpapers come from the internet without a fixed list | Asked for by the owner. Alternates with the checked photos, so a poor find never lasts long |
| 2026-12-27 | The phone's pad has the shape of the projector's screen. Sliding picks a tile, a tap is OK | Chosen by the owner. One request replaces many arrow steps, which matters with half a second of delay |
| 2026-12-27 | Luma tells the phone where the tiles are, never what they say | The phone needs only places. Titles would be viewing data |
| 2026-12-27 | Search uses each app's own link where one works | Tested on the device. Typing into the app is the fallback |

## 2026-12-27: one screen on the phone, and control from away (0.14, 0.15)
- The owner asked for the arrows back on Home and every other screen, and for speed. The phone page is one screen with the arrows always visible. Taps leave at once, are numbered so the projector keeps their order, and are dropped when more than 2.5 s late.
- The owner chose phone access for Claude and ChatGPT (2026-12-27). Luma opens one outgoing encrypted connection to its own relay. Nothing on the internet can connect to the projector. It is off until turned on under Phones, needs a paired key, and allows no arrows, photos or screen positions. The switch stays hidden until the build has a relay address.

## 2026-12-27: a QR code on the Phones page (0.16)
- The owner asked for it. The code opens the phone page with the six digits after a #, which never leaves the phone as part of the address. The page then adds the phone without typing. The digits still change after each use and work only while Phones is open. Phones added this way are named iPhone, iPhone 2 and so on.

## 2026-12-27: added phones behind one row, and scanning without a code (0.17)
- The owner: the growing list of phones got in the way, and a scan must not ask for the code. 0.16 already put the code in the square, but a phone could open an older page it had kept, or lose the projector's answer on the slow Wi-Fi, and then show the form. The square's address now carries the version, a lost answer is asked for again as the same attempt, and a scan never shows the form.
- The square is the main thing on Phones. "Added phones (N)" opens the list, with when each was last used.
- Keys with the same name count as one phone. A scan takes the name of the phone that used the same home address in the last 24 hours, so Safari, the Home Screen icon and repeated scans stay one entry. The address and time are kept only on the projector.
- The typed code stays in small print, because Claude and ChatGPT need it to sign in.

## 2026-12-27: on, off and the Mac's screen (0.18, 0.19)
- The owner asked to turn the projector on and off from the phone, Claude and ChatGPT. 0.18 used Android's sleep. On the device (the owner) the lamp and fan kept running, Wi-Fi stopped within 20 seconds in spite of the locks, and neither the phone nor the projector's own remote brought the picture back. **Never put this projector to sleep.** 0.19 removes it.
- Next: check whether Android's own power menu can do a real shutdown. Nothing found can turn it on over Wi-Fi.
- The owner asked to cast the MacBook's screen. The projector's own EShare receiver already announces itself to Macs, so Luma only shows how, and stays light. Keep both EShare packages.
- 0.20 (built, not installed, waiting for the owner's choice): "Turn off" only opens Android's own power menu, through the arrow-key permission. The person picks Power off there. The maker's voice assistant also accepts an unprotected shutdown message; Luma does not use it, because that would get around a permission Android refuses to ordinary apps.

## 2026-12-27: Claude and ChatGPT as the remote, phase 1 (0.21)
- The owner approved the chat control plan's phase 1. It opens arrows, typing and wallpapers over the internet, which the first brief kept local. The plan said so.
- **Each assistant has its own rights.** Arrows and typing, and Wallpaper, are off for every assistant until the owner switches them on under Phones, Added phones. Luma checks this itself. Phones at home keep everything they had. The relay cannot give a right.
- `Control` is the one place where assistants' commands are checked, run and looked at afterwards. It uses `Remote`, like the phone page and Siri. "ok" is true only when Luma saw the result. The same request ID never acts twice.
- **Power menu:** arrows, OK and typing are refused for assistants while a system question is in front, for as long as Luma cannot tell that the menu it opened is gone, and whenever Luma cannot see the screen. Phones are not limited, because the owner chooses Power off there.
- Assistants also cannot choose on Luma's Phones page, in Android's installer or in permission questions, so they cannot give themselves rights.
- OK is refused for assistants where it could buy, rent, subscribe, sign in, erase, uninstall, or change Accessibility or Developer options. On a page with many choices the selected one decides, because streaming apps show Subscribe on ordinary pages. On a small page, in Settings, or without a visible selection, any such words on the page do. **Limit:** YouTube, Prime Video and other apps that draw their own screen show Luma no words, so OK there cannot be checked. The words are English and a few Hindi ones.
- Assistants never get the phone page's own key, point and ask requests, because those skip these checks.
- Typing works in ordinary text fields only. Password, sign-in, number and payment fields are refused. Nothing typed is stored, logged or repeated in the reply.
- A web wallpaper must be https, public (also after each redirect), at most 6 MB and a real picture. It is read at a reduced size and counts as one of the 12 stored photos. Its address is not stored.
- No new Android permission, and none of the maker's hidden controls. Luma only opens the maker's settings pages.

## 2026-12-27: names (0.22)
- The owner renamed two visible names: "Phones" is now "Connections" (with "Added connections"), and "Projector Settings" is now "Settings". Class names, request paths and stored names stay as they were, so nothing has to be added again.
- **Settings pages, tried on the device with 0.21:** focus, projection type, aspect ratio, Wi-Fi and Settings open. The maker's input list crashes, and the brightness, Bluetooth and display pages do not open by themselves. Since 0.22 Luma opens Settings for those four. For sound it names Android TV's own page, because two apps answer.
- **iPhone icon, 0.23:** the saved icon asked for a page behind the status bar (`black-translucent`). On an iPhone 18 Pro the page then starts 62 points down but stays 874 high, so the bottom is cut off (measured from a screenshot). The tag is gone, so new icons open below the bar. iPhones remember the tag from when the icon was added, so an old icon gets 62 points of free space instead. "Check speed and memory" shows the page's size, in case a phone still differs. Tested only in simulation so far.
- **Adding a phone, 0.23 (the owner's wish):** a new phone that opens the page's address is asked to scan the QR code with its Camera app. Typing the code is behind a link. A scanner inside the page is not possible, because Safari allows the camera only on secure pages.

## 2026-12-27: assistants may read the screen (0.24)
- The owner asked for it, without screenshots or OCR. This replaces "never what they say" for assistants that the owner allows. Phones still get only places.
- A new right, Reading the screen, off for each assistant until it is switched on. Details, limits and findings: `docs/screen-understanding.md`.

## 2026-12-27: choosing by name (0.25)
- The owner chose "Go to any setting by name". Phases 2 and 3 of the brief, and the part of phase 5 that they need. `Navigator` does every step on the projector, so one request can go through up to 6 menus.
- **OK in Settings is judged by the selected row**, with the page's title and texts, and no longer by its neighbours. This replaces the whole-page rule for Settings only. The whole page still counts when the row has no name, when it is only an answer such as Yes or OK, and on small pages of other apps.
- Because the neighbours no longer block, more rows are refused by their own words: Input Source (the maker's input list crashed when Luma opened it), language, accounts, security, permissions, factory, restore, forget, disable, install, updates, build number, power off, restart. The Wi-Fi switch and other networks are refused too, because they cut the connection. When the projector's language is not English, OK in Settings is refused for assistants, because Luma knows these words only in English.
- OK is pressed at most once for each name, and never again when nothing is seen to change. A key from a phone ends the walk. **Limit:** Android does not tell Luma about keys from the projector's own remote.
- Both rights are needed: Arrows and typing, and Reading the screen. The reply with the chosen names and the screen's title stays in memory for the last 40 requests, so that a repeated request never acts twice. It is never written down.

## 2026-12-27: starting the Mac's screen from chat (0.26, MCP 0.8.0)
- The owner asked to start, stop and reconnect the MacBook's screen, also as a second display, from ChatGPT and Claude, without Control Center.
- macOS has no function for starting AirPlay mirroring. A small menu bar app on the Mac, **Luma Mac** (`mac/`), chooses the projector in System Settings, Displays. It alone has the Accessibility permission; Claude and ChatGPT do not. The method comes from [airplay-screen](https://github.com/drumandbytes/airplay-screen) (MIT).
- **Nothing can connect to the Mac.** Luma Mac asks Luma on the home Wi-Fi whether there is anything to do. A command waits at most 4 seconds to be fetched and is never kept for later, because a cast that starts long after the request would show the screen unexpectedly.
- The Mac is added with the code from Connections. Both sides then sign every message. `MacLink` says what this does not protect against. The relay cannot reach these paths.
- **Casting your Mac** is a right of its own, off for every assistant until the owner switches it on. Phones never have it. The Luma Mac menu can refuse all of them.
- Luma Mac shows the Mac only on the AirPlay receiver at Luma's own address, not on another one with the same name.
- "confirmed" needs both sides: the Mac lists the projector as a display, and EShare is in front on the projector.
- A lost cast is not started again by itself, because Luma cannot tell it from one the user ended by hand. "Reconnect my MacBook" does it.
- macOS keeps connecting after the app stops waiting. A stop during that time stays in force until the connection has appeared and ended, or its time has run out (90 seconds, and 2 minutes for a cast that macOS does not let go).
- **The tick beside the projector in System Settings decides, never a blind press,** because a press on a running cast ends it. The list of displays is not enough: while macOS asks what to show, it streams without listing a display.
- An answer has to come within 18 seconds. A slower start answers "sent_unconfirmed" and goes on.
- **Limit:** a start takes 1 to 35 seconds. macOS makes about 7 requests in a row, and the projector sometimes takes seconds for each.
- Tests on the Mac and the projector: `evidence/2026-12-27-mac-casting.md`.

## 2026-12-27: jumping to a time (0.27)
- Phase 6 of the brief, on the owner's yes. `Seeker` uses the player's own jump through its media session (`seekTo`), with the notification access that Luma already has. No new permission, and no new right: it belongs to pausing and resuming.
- Two commands, `player` (reads) and `seek` (`position_ms` or `by_ms`), and three tools. Position and length come together in `get_playback_context`, instead of one tool for each as the brief had it.
- The open app's player comes first, then one that is playing. Works in any app that offers jumping, not only YouTube.
- **Confirmed** means that the player reported a place within 5 seconds of the goal after the request, and was still there 0.6 seconds later. Otherwise the same time is asked for once more, and then the answer is `sent_unconfirmed`. When the length changes in between, another video or an advertisement is playing, and Luma does not ask again.
- A time past the end is refused, because the app would go on to another video. An app that offers no jumping gets a plain refusal, never many small skips.
- The title of what is playing is not given, as before.
