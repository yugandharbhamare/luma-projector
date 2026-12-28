# Screen understanding

The owner's brief of 27 December 2026. Phases 0 and 1 (audit, read-only): Luma 0.24, MCP and relay 0.6.0, tried on the device. Phases 2 and 3 and part of 5 (choosing by name): Luma 0.25, MCP and relay 0.7.0, at the end of this page. Seeking (6): Luma 0.27, MCP and relay 0.9.0, tried on the device in YouTube, at the end of this page and in `decisions.md`. The navigation graph (4) has not started.

## Audit: what was already there
| Part | What it does | Reuse |
|---|---|---|
| `HomeAccess` (accessibility) | Presses arrows, OK, Back, Home. Cannot read the screen | Executes later navigation |
| `ScreenAccess` (accessibility, optional) | Finds the selection and the search box, marks the selection | Already allowed to read the screen, so Phase 1 needs no new Android permission |
| `Control` | One checked entry for assistants: rights, one at a time, never twice, honest status | New commands go here. Navigation should run inside it, so one request does many steps |
| `RelayLink.allowed` | Exact list of what may arrive from the internet | Each new command must be added. The relay needs a deploy to offer new tools |
| `MediaAccess`, `Projector` | Media sessions: state, position, `seekTo` | Phase 6 can build on `seekTo`. Today only +/-10 s is offered, and only for YouTube |

## Why OK was blocked
Confirmed on the **device** on 27 December: with the maker's main settings open and Projection Mode selected, OK was refused with "OK here could buy, sign in, erase or change the projector's protection". The same page shows "Reset". `SearchBox.needsOwner` judges the **whole page**, not the selected item, when the package name contains "settings", when the page has 12 or fewer choices, or when no selection is known. So one "Reset" tile blocks OK on every tile, Manual Keystone included. That the owner saw this same message is likely, not known.

The name of each tile is also a separate text after it. A rule that looks only inside the selected tile would find no words, so a fix must use the name that `ScreenReader` finds.

A second possible cause: `powerMenuOpen` only clears when Luma or an app from the launcher list is in front. The maker's settings (`com.jixin.settings5`) may not be in that list, so arrows and OK could stay blocked after the power menu was opened.

Proposal for Phase 5, not built: on a list with a known, named selection, judge that row alone. Keep the whole-page check for dialogs, unnamed buttons and an unknown selection. "Factory reset" itself stays blocked.

## Phase 1: what was built
`/control/screen` with `part` = `all`, `options` or `focused`, offered as `get_screen_context`, `list_screen_options` and `get_focused_element`.

- Reads once for each request. No background watching: the only event kept is the name of the last window's class, for the activity.
- Returns the app, package, activity, screen name and where it came from, the selected item, the options with number, row, column, bounds, state, kind, actions and list, the lists and whether they go on, dialog, keyboard, confidence, limits and time.
- Fields that are false or unknown are left out. An unknown selection is an error (`focus_unknown`), never a guess. An app that names nothing gives `unsupported_by_app`.
- At most 60 options, around the selection.

## Permissions and privacy
- No new Android permission. `ScreenAccess` now also asks Android for window titles and window changes.
- New right for each assistant, **Reading the screen**, off until the owner switches it on under Connections, Added connections. Phones never get the words.
- Left out: pages that ask for a password, PIN, code, sign-in or payment, Luma's Connections page, and Android's own panels, which can hold notifications. What was typed into a field is never read out. Email addresses, long numbers, and hardware and internet addresses are removed from labels.
- Pages that show a code for signing in with a phone are left out too, judged on the words of the whole page.
- **Kept:** names of profiles, Wi-Fi networks and Bluetooth devices, because they are the options. An assistant that may read the screen gets them, and titles of films in apps that show them.
- Nothing read is stored or logged.

## What this projector shows
Read with Android's own `uiautomator` on 27 December 2026, before 0.24 was installed. No screenshots. Label: **device**. The next section has the same through Luma itself.

| Screen | Names | Selection | Notes |
|---|---|---|---|
| Main settings, `com.jixin.settings5/.SettingsActivity` | Yes, after each tile | Moves with the arrows | Groups Display and System Configurations. Only tiles on screen are listed |
| Projection Mode | Yes | Yes | Does not say which mode is in use, only an unnamed mark in one row |
| Focus And Trapezoid | Yes | Yes | Does not say whether a switch is on |
| Bluetooth, `com.jixin.btspeaker` | Yes | Yes | |
| Wi-Fi, Display & Sound, `com.android.tv.settings` | Yes | Yes | Switches say on or off |
| Luma Home | Yes | Yes | |
| Sony LIV | Partly | Yes | Often only the selected film has its title. Others say "Play Now" or nothing |
| YouTube | **None** | **Whole screen** | Reports one item and a few 10-pixel specks, the same after an arrow |
| Prime Video | **None** | **Whole screen** | The same |

So selecting a YouTube profile, or a result on YouTube's or Prime Video's screen, cannot work by reading the screen. Exact videos can still be opened by ID. Whether these apps show more while a screen reader runs was not tried, because that changes a setting.

Asking for Display & Sound once left the Wi-Fi page in front, so later phases must check where they landed. The projector left the network for about two minutes during the Sony LIV reading. It did not restart, and the cause is not known.

**Not checked:** pop-ups, what is inside Manual Keystone, Input Source, Google Account, Reset and Network.

## Tests
Simulated: 24 Android tests, among them the screens above as recorded, 17 MCP tests and 11 relay tests.

## Luma 0.24 on the device (27 December)
Through the 0.6.0 tools on the owner's Mac, over the home Wi-Fi. Times are Luma's own, without the network.

| Screen | Result | Time |
|---|---|---|
| Luma Home | 9 options, YouTube selected, confidence high | 148 ms |
| Main settings | 10 options with groups, 16 after scrolling down, "Manual Keystone Correction" in row 2, column 3. The selection was right before and after an arrow | 194 to 297 ms |
| Projection Mode, Focus And Trapezoid | All 4 options each | 61 to 64 ms |
| Wi-Fi | The Wi-Fi switch, selected and on | 309 ms |
| Display & Sound | 5 options, System sounds on | 87 ms |
| YouTube | Refused as `unsupported_by_app`, nothing invented | not returned |
| Luma's Connections page | Refused as `private_page`, no words from it | not returned |

Processor use while idle: 6.2% of one core on Luma Home (6.1% with 0.23) and 0.1% with Settings open. Memory 30.9 MB on Home, 35.9 MB after opening Connections. No crash, and both accessibility services stayed connected.

**To correct in the next version:**
- On Luma Home the screen name is the photo's caption, because that is the first text. It should be "Luma Home".
- The maker's settings app is called "More Apps", its name in the launcher.
- The main settings page is named after its first group, "General Settings", until it scrolls.
- `open` says "unconfirmed" when it goes from one settings page to another in the same app, after waiting 5 seconds. The activity name that Luma now has can confirm it at once.

**Not tried on the device through Luma:** Prime Video, Sony LIV, Bluetooth, pop-ups, a real sign-in page, and the new tools in ChatGPT or through the relay.

## Choosing by name: Luma 0.25, MCP 0.7.0
Three requests: `/control/go` (`path`, `start`, `press`), `/control/verify` and `/control/stop`. The tools are `navigate_to`, `select_element`, `scroll_to_element`, `verify_screen` and `stop_navigation`.

- **Finding:** the same name first, then a choice whose name has all the words. Several fits are an error with the matches, never a guess. "#2" is the second option. A name that is not on screen is looked for down the list, then up.
- **Moving:** asks the app to select the item, and uses arrows when the app does not follow. It looks after each key.
- **Pressing:** checks the OK rules and that the right item is still selected, presses once, then waits up to 3 seconds for another page or a turned switch. Without a visible change the answer is `sent_unconfirmed`.
- **Ending:** 60 keys, 17 seconds, no way forward, the same place twice, Stop, or a key from a phone.
- **Limits:** items that a row hides sideways are not looked for. Nothing works in YouTube and Prime Video. Keys from the projector's own remote are not noticed.

The four points under "To correct in the next version" are changed in 0.25: Luma Home's name, the settings apps' names, the main settings page's name, and confirming a settings page by its class.

**Tests, simulated:** 26 Android tests, with this projector's recorded settings pages answering the arrows, 18 MCP tests and 11 relay tests.

**Luma 0.25 on the device**, 27 December, from the owner's Mac over the home Wi-Fi:

| Request | Result | Time |
|---|---|---|
| Settings, select Manual Keystone | Selected | 3.6 s |
| Settings, open Manual Keystone | **Stopped before OK**: the tile had lost its name | not returned |
| The same from the open menu | Opened, so OK is no longer blocked there | **14.2 s** |
| Settings, open About Projector | Opened | 4.8 s |
| Settings, Focus And Trapezoid, select Auto Keystone | Both steps right, switch not touched | 3.9 s |
| Settings, "Dark theme" | Not found after 5 keys | not returned |
| Display & Sound, select System sounds, then verify | Right | 1.8 s, 0.1 s |
| Sound page to Wi-Fi page | Confirmed at once by its class | 0.6 s |

**Corrected in 0.25.1:**
- Reading a busy app took up to 1.5 seconds, and one choice read it many times. Each look is now used for everything that needs it.
- The keystone page was called "More Apps". It now has no name, because it gives none.
- About Projector showed the serial number. It is now removed, like other device numbers.

**Luma 0.25.1 on the device**: "Settings, open Manual Keystone" worked at the first try in 3.0 s, with one key. After Back, the list gave the name "Manual Keystone Correction" to its neighbour and none to the selected tile. The likely reason: a long name of the selected tile moves sideways over its neighbour's, which Android then leaves out. 0.25.1 went by place, which was wrong.

**Corrected in 0.25.2:** where the other tiles show that a name follows each tile, the order decides. A tile whose name is covered has none for a moment, and Luma looks again.

**Luma 0.25.2 on the device**: Manual Keystone opened at the first try both times, in 2.5 s from the Mac and in 1.8 s through the relay. Focus And Trapezoid, then selecting Auto Keystone, took 2.3 s through the relay. While the long name was moving, the selected tile kept its name, and its neighbour had none instead of a wrong one.

**Not tried on the device:** that Reset and the other refused rows are refused with the new rule. The test was not allowed, because a refusal that failed would have opened Reset.

## Phase 6: jumping to a time, Luma 0.27 on the device
27 December, sound muted, with a long video in YouTube. Ten jumps, eight over the home Wi-Fi and two through the relay, and all ten landed on the time asked for. Times are Luma's own.

| Request | Result | Time |
|---|---|---|
| Go to 12:00 | 12:00 | 1.0 s |
| Forward 5 minutes, then back 90 seconds | 17:00, then 15:30 | 0.9 s, 1.0 s |
| Go to 2:30:00, past the end | Refused with the length, stayed at 15:30 | not returned |
| Go to 48:34, through the relay | 48:34 | 2.2 s |
| Go to 25:00 while paused | 25:00, still paused | 0.7 s |
| Go to 30:00, 59:20 and 59:25 | Right, and playing on | 0.9 to 1.2 s |
| Forward 10 minutes, through the relay | 1:09:33, playing on | 0.9 s |

**Limit seen once:** after an earlier jump to 59:20, the first of two, YouTube reported "playing" but stood at 59:20 for 8 seconds, and the pause after it was not confirmed. The same jump repeated later played on. The cause is not known; loading is a guess. So "confirmed" means that the player accepted the time, not that the picture already runs.

**Not tried:** Prime Video, Sony LIV, JioHotstar and Netflix, because a film would have to be chosen there first. `can_seek` will tell for each. An advertisement and a live stream were not met either. The new tools were not tried in ChatGPT.
