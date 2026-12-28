# Luma Mac on the projector, 27 December 2026

MacBook Pro with macOS 26.6.2, projector with Luma 0.25.2 on its Home screen, receiver EShare-1234. The app was run directly on the Mac. Luma, the relay and the assistants took no part. All results are what macOS reported (`system_profiler`). Nobody checked the picture.

| Run | Test | Result |
|---|---|---|
| 1 | First version, 6 starts | All connected. 2 took 11.3 and 12.9 s, longer than the 10 s the app waited |
| 2 | Second display | Separate 1920x1080 display. Dropped once after about 12 s, closed from the projector's side (-6753), cause unknown. The next one held for 30 s |
| 3 | Stop during a slow connection | **Failed:** the connection came up 3 s after the stop, and the Mac was mirrored for about 30 s |
| 4 | Corrected version, start then stop at once, 3 runs | Nothing connected at the end of each. Only the third run stopped a connection that was still coming up |
| 5 | 5 starts, 5 stops | All worked: 1.4 to 4.2 s, and 1.4 to 2.7 s |
| 6 | Second display for 3 minutes | Present at all 37 checks |

While mirroring, the Mac's sound output moves to EShare-1234. Afterwards it returns to the output used before.

## Through Claude: connector, relay 0.8.0, Luma 0.26

| Run | Test | Result |
|---|---|---|
| 7 | Start, stop, second display, change to mirror, reconnect | Worked in 1 to 10 s. One start right after a stop failed (`receiver_not_found`) |
| 8 | Mirror for 5 min 49 s | Held. The screensaver did not interrupt it |
| 9 | Four more starts | Not confirmed in 16 to 18 s. The projector answered late, and macOS was waiting for an answer to "what to show". Luma Mac also misread the state and once ended a running cast |
| 10 | The owner chose to mirror, with Set as Default | The question did not come back |

## Corrected Luma Mac (mac-casting e5ba6cf), run directly on the Mac

- Start, start again, 30 s, second display, 90 s, mirror, stop: worked twice. The second start kept the cast.
- A start stopped after 3 s and started again at once worked in one of two runs. In the other, macOS had given up, and Luma Mac waited in vain. Known, not fixed.
- An earlier build failed to stop a cast while macOS had dropped the projector from its list, and once Apple's Displays page crashed. The stop is now repeated for two minutes and restarts System Settings once. The repetition has not been needed since, so it is unproven.

## Corrected Luma Mac through Claude

| Cast | macOS connected after | Claude's answer |
|---|---|---|
| 1, 2, 3 | 0.9, 5.1, 9.8 s | confirmed, stop confirmed |
| 4 | 34.1 s | sent, not confirmed. A stop and a new start followed while it was still connecting; the new start took over this connection and was confirmed |
| 5 | 15.4 s | sent, not confirmed |
| 6 | 4.4 s | confirmed as a second display after a reconnect, stop confirmed |
| 7 | failed after 85.5 s (-16612) | sent, not confirmed |

So of five quick rounds, four starts were confirmed. The answers are matched to the casts by order and time, not by an ID. During cast 7 the Mac changed from 5 GHz to 2.4 GHz Wi-Fi. Its link to Luma dropped and came back by itself after about a minute.

**Not tested:** picture and sound at the projector, delay, sleep and wake, away from home, and ChatGPT.
