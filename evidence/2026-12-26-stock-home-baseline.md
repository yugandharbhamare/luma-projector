# Stock Home baseline, 26 December 2026

Run from the owner's Mac over wireless adb. Firmware `lzs2-userdebug 13 TQ2A.230405.003.E1 10`, stock Home `com.jixin.launcher5`. **Luma Probe was installed and running with its accessibility service on**, so this is not an untouched projector. Uptime was 51 minutes at the start, so the cold starts are not straight after boot.

| Measurement | Result | Valid |
|---|---|---|
| Cold start of Home, 5 times | 1880, 1250, 1236, 1264, 1240 ms (median 1250) | Yes |
| Return to Home from Settings, 10 times | 509, 503, 160, 534, 531, 142, 134, 133, 139, 136 ms (median 151) | Yes |
| Moving around Home, 30 key presses | 241 frames, 58.51% janky. Frame time 48 ms median, 77 ms at the 95th percentile | Yes, one run |
| Idle, first try | Spanned a Wi-Fi restart | **No** |
| Idle, second try | Another app was in front, not Home | **No** |
| Idle on Home for 4 minutes, third try | CPU 95 to 97% idle after the first sample. Available memory 193 MB at the start, 210 MB at the end. Home app 91 MB PSS at the start, 37 MB at the end | Yes, but YouTube was still loaded from the playback test |
| Repeat after 30 minutes of video | | Not run |

Times are what `am start -W` reports, not the moment a person sees a finished screen. Key presses were sent by adb.

## Part 6 on YouTube 8.03.302
| Open | YouTube reported playing after | Title at that moment |
|---|---|---|
| 1, cold | about 11 s | none |
| 2, warm | about 5 s | none |
| 3, warm | about 3 s | none |

No key was pressed, so it plays by itself. Pause took effect within 1 s and resume in about 2 s, and by then the title was Part 6. YouTube advertises pause, play and seek (actions 382). Seek itself was not tried. The owner confirmed that Part 6 had sound.
