# luma.local on the projector, 26 December 2026

Probe 0.3 installed over 0.2 by download from the Mac. Tested from the Mac over home Wi-Fi.

| Check | Result |
|---|---|
| Update without uninstalling | Worked. Playback status and arrow keys stayed allowed (photo and report) |
| Receiver after the update | Came back by itself, about 36 s after the app's process started |
| Name ready | 0.8 s after the receiver started, no clash with another device |
| Lookup | Median 7.5 ms, worst 8.1 ms, 10 of 10. One IPv4 address, the right one, and no IPv6 address |
| Whole request | Median 858 ms, worst 1128 ms. Two of ten took under 20 ms, the rest had steps of about half a second |
| Report without the code | Refused (403) |
| The owner's iPhone, browser probably Chrome | `http://luma.local:8765` opened the test page (owner). Time not recorded |

The name is not what makes replies slow. Not yet tested: Safari for certain, Shortcuts, a second iPhone, after a Wi-Fi interruption.

Prime Video's TV app is `com.amazon.amazonvideo.livingroom`. It appears only in the TV launcher list, along with Hotstar (`in.startv.hotstar`) and SonyLIV (`com.sonyliv`).

## After a restart, 27 December

- The projector's IP address changed, and `luma.local` found it without any change (Mac).
- The app was not opened by hand. Permissions reconnected at 39 and 44 s after startup, BOOT_COMPLETED came at 146 s, the receiver 0.1 s later and the name 0.8 s after that.
- The owner's iPhone could not load the page at first, before the receiver had started or just as it did. A few minutes later it loaded and ran the speed test with no failures (screenshot).
