# Search in other apps, and where the delay comes from, 27 December 2026

Measured on the projector over Wireless debugging, turned on by the owner. Volume muted during the tests and restored to 10.

## Search

| App | What works | Notes |
|---|---|---|
| Sony LIV 6.29 | `sony://search/<words>` | Real results, 5 of 6 links. One failed because Android ended the app while it started. A repeat worked |
| Prime Video 6.24 | `https://app.primevideo.com/search?phrase=<words>` | Real results, after one OK on Prime's profile page. The app draws its own screen, so Luma cannot read or fill it |
| JioHotstar | Accepts Android's SEARCH action | Not signed in, so untested |
| Netflix | None | An old phone version without a launcher entry. The link stayed black for 18 s |

Sony LIV's search box is marked as not focusable and uses the app's own keyboard. Typed keys do not reach it.

## Touch and tiles

- Sony LIV and JioHotstar show their tiles to Luma. YouTube and Prime Video show one item for the whole screen.
- A touch opens items in YouTube, takes two taps in Sony LIV, and is ignored by Prime Video (4 of 4).

## Delay

| Test | Median | Over 150 ms |
|---|---|---|
| Luma asked on the projector itself | 70 ms | 0 of 40 |
| Ordinary TCP from the Mac, interleaved | 266 ms | 8 of 12 |
| The same, marked B8 | 5 ms | 0 of 12 |
| Ordinary, separate blocks (first byte) | 326 and 533 ms | 17 of 30 |
| Marked 20, A0 or B8, separate blocks | 12 to 13 ms | 1 of 54 |

- **Luma is not the cause.** Ordinary TCP packets on their way to the projector are held for about half a second. The same packets with any priority mark are not.
- The Wi-Fi chip is an AIC8800 with power saving on. Whether the chip's driver or the router holds the packets is not known.
- A web page cannot set the mark. A phone app can, and a router priority rule might.

## Luma 0.9 at rest on Home

38 MB of memory (8 MB more in swap). 14.3% of one of four cores with the photo moving at 16 frames a second. Frames 17 ms at the median and 22 ms at the 95th percentile. The brief's aim of under 1% idle is not met while the photo moves.

## Luma 0.10 and 0.11 on the device

- Search through Luma: Sony LIV, Prime Video and YouTube showed the right results, freshly opened and already open.
- Tiles in Sony LIV and Settings: median 96 to 158 ms, worst 1.6 s. Pointing: median 94 to 159 ms, worst 1.2 s. Measured with marked traffic, so without the Wi-Fi delay.
- IPv6 does not avoid the delay: 975 ms median unmarked, 18 ms marked.
- 0.11 on Home: 15% of one core in use, 6.5% after a minute untouched. 25 MB after idling, 46 MB after three new photos.
- No crashes in Android's crash log.

## Luma 0.12 on the device

- Installed, and Luma came to the front by itself after the update. The frame shows in Settings. No crash.
- A search in YouTube, just over 2 minutes of video, pause and skips checked against the playback position, then Home, Sony LIV, a search and Home again: all worked.
- 26 MB in memory and 17 MB in swap at the end. 6.7% of one core after a minute untouched.
- Open: with Sony LIV's side menu open, pointing at a poster is refused until the menu is closed. Fixed in 0.13, which is not yet on the device.
