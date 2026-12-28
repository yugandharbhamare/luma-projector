# Luma 0.14 to 0.16 on the projector, 2026-12-27

Verified on the device over Wireless debugging, from the Mac. No iPhone was used for the timings.

## Arrow taps on Luma Home (0.14, 20 taps a run, time to reply)
| Traffic | One at a time, median / worst | 300 ms apart, median / worst |
|---|---|---|
| Ordinary, run 1 | 111 / 1,479 ms | 1,616 / 2,703 ms |
| Ordinary, run 2 | 1,714 / 6,560 ms | 1,545 / 2,565 ms |
| Marked for priority (comparison) | 80 / 1,074 ms | 17 / 95 ms |

Luma's own time was mostly 10 to 100 ms, once 1,063 ms. Ordinary runs dropped 0, 1, 1 and 5 of 20 taps as too old. No doubled tap was seen. Two ordinary runs ended with no focused tile reported, cause unknown.

## 0.16
- Installed over 0.14. Accessibility, notification access and paired phones kept. No crash.
- The QR code on Phones was decoded from a screenshot. Not yet scanned with a phone.
- /do/watch opened and played Part 6 by ID, and pause worked. Four invalid IDs and an unpaired request were refused.
- Arrows moved the right way in Projector Settings and Sony LIV. 2 of the first 5 taps in Settings were dropped as too old. Some taps took 2 to 5 s.
- Luma Home after 70 s untouched: 6.3% of one core over 30 s, 23.5 MB PSS, 8.4 MB swap PSS.

## Untested
The relay connection (the switch is off until the owner turns it on), frame drops, and scanning with an iPhone.
