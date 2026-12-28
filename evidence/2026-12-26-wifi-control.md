# Control over home Wi-Fi, 26 December 2026

Sent from the owner's Mac to Luma Probe 0.2's own receiver, with adb and all debugging off. The probe had both permissions. This is the same path a phone would use, but no phone has been tested yet.

| Open Part 6 from behind stock Home | Reply to "play" | YouTube playing after | Part 6 confirmed by title after a further |
|---|---|---|---|
| 1 | 0.04 s | 7.6 s | 3.4 s |
| 2 | 0.6 s | 4.0 s | 5.1 s |
| 3 | 3.0 s | 2.3 s | 2.1 s |

Playing times start about 1 second after the reply. In opens 2 and 3, YouTube was already loaded.

| Control | Reply | Took effect after a further |
|---|---|---|
| Pause | 2.6 s | 1.1 s |
| Resume | 1.6 s | 3.6 s |
| Jump to 1:00 | 1.2 s | 1.3 s |

An expired request was refused, and a repeated request ran once.

**Too slow:** replies took 1 to 3 seconds while YouTube was loaded. The target is a median under 150 ms. The cause is not known yet.

## After a restart
| Seconds after start | Event |
|---|---|
| 37 | Android connected the playback and arrow-keys services |
| 195 | Android's start-up message arrived, and the receiver started 0.1 s later |
