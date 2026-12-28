# Where slow replies come from, 26 December 2026

`tools/latency.py`, one run, from the Mac over home Wi-Fi with a video playing. 20 tries each, none lost.

| Layer | Median | 90th percentile | Worst |
|---|---|---|---|
| Ping (Wi-Fi and network handling only) | 5 ms | 510 ms | 534 ms |
| Open a connection | 257 ms | 846 ms | 1796 ms |
| Wrong code refused (adds the probe's server thread) | 213 ms | 2260 ms | 2768 ms |
| Status (adds the main thread and media service) | 33 ms | 1366 ms | 1478 ms |

- Delays already appear below the probe, so its code is not the only cause.
- The main thread and media service do not look like the main cause.
- The layers cannot be subtracted. Status always ran just after another request, which may have found the Wi-Fi awake.
- Not known: whether the cause is Wi-Fi power saving, interference, the Mac's side or a busy projector. The 11.5 s worst case from the hour-long test is unexplained.

## Follow-up: projector and router pinged together

| Phase | Median | 90th percentile | Worst | Lost |
|---|---|---|---|---|
| Every second, projector (25) | 4.7 ms | 31.0 ms | 74.9 ms | 0 |
| Every second, router (25) | 4.0 ms | 27.0 ms | 73.4 ms | 0 |
| Every 0.2 s, projector (120) | 4.8 ms | 41.9 ms | 87.9 ms | 0 |
| Every 0.2 s, router (120) | 4.1 ms | 41.1 ms | 87.3 ms | 0 |

- Every spike over 20 ms hit both devices at the same moment. Those small spikes come from something shared: the Mac, the router or the wireless channel.
- Spaced pings were no slower than rapid ones, so this run gives no support for Wi-Fi power saving on the projector.
- The long delays did not appear, so they are still unexplained. Whether a video was playing was not recorded.
- Next: `tools/spikes.py`, which watches the router, the projector and the probe together until a long delay happens.

## Does the projector's Wi-Fi doze?

No video reported playing. 15 requests while quiet and 15 with a constant ping keeping the Wi-Fi awake, in alternating blocks.

| Condition | Connect median | Whole request median | Worst | Over 150 ms |
|---|---|---|---|---|
| Quiet | 533 ms | 1046 ms | 2444 ms | 15 of 15 |
| Kept awake | 534 ms | 663 ms | 2592 ms | 12 of 15 |

- Pings to the projector took about 4 ms in the same periods, so simple dozing is unlikely to be the main cause.
- The router ping never went over 100 ms.
- The delay is already there while a connection is being opened, before the probe handles the request.

## Is it the probe? Connections only

20 rounds in random order, 0.6 s apart, from the Mac.

| Target | Median | 90th percentile | Worst | Over 150 ms |
|---|---|---|---|---|
| Router | 4.7 ms | 49.4 ms | 59.1 ms | 0 of 20 |
| Probe, port 8765 | 526.9 ms | 590.8 ms | 903.9 ms | 20 of 20 |
| Projector port with nothing listening (refused by Android) | 1525.5 ms | 1603.1 ms | 1611.9 ms | 20 of 20 |
| Ping to the projector | 4.6 ms | 76.5 ms | 538.0 ms | 1 of 20 |

30 connections to the probe straight after each other: median 5.4 ms, worst 6.6 ms.

- The probe is probably not the cause, because a port it does not use is slow too.
- The Mac's connections in general are fine, because the router was fast in the same rounds.
- Still possible: the projector's network handling, its Wi-Fi, or something the Mac does only for this device.
- Close-together connections were fast. Whether one open connection stays fast between presses is the next test, from an iPhone.

## Does one open connection help? Probe 0.4 from the Mac

Fast Wi-Fi off. Requests 1.2 s apart, or 10 s apart in the last row. The open connection was reused throughout, with no failures.

| Set | Median | Worst | Over 150 ms |
|---|---|---|---|
| New connection each time, first | 1026 ms | 1412 ms | 7 of 10 |
| One open connection, first | 527 ms | 1587 ms | 6 of 10 |
| New connection each time, second | 23 ms | 1044 ms | 3 of 10 |
| One open connection, second | 284 ms | 583 ms | 5 of 10 |
| One open connection, 10 s pauses | 462 ms | 527 ms | 4 of 5 |

- **An open connection does not remove the delay.** It may shorten it, because a new connection can be held up twice.
- Conditions changed during the test, and it began right after the update, so small differences mean little.
- Next: the same from an iPhone, with fast Wi-Fi off and then on.

## From the owner's iPhone, fast Wi-Fi off

Speed test page in probe 0.4, 20 tries each, none failed. The browser looks like Chrome. From the owner's screenshot.

| Test | Typical | Slowest | Over 150 ms |
|---|---|---|---|
| New connection each time | 191 ms | 1280 ms | 10 of 20 |
| One open connection | 545 ms | 4907 ms | 13 of 20 |

A second device sees the same delay, so the Mac is not the cause.

## The same with fast Wi-Fi on

| Test | Typical | Slowest | Over 150 ms |
|---|---|---|---|
| New connection each time | 1038 ms | 1570 ms | 18 of 20 |
| One open connection | 532 ms | 2383 ms | 16 of 20 |

- **Fast Wi-Fi did not help** in one run each. Together with the constant-ping test, this makes Wi-Fi power saving an unlikely cause.
- Slow: TCP from the Mac and the iPhone to the projector. Fast: pings to the projector, and TCP from the Mac to the router.
- Traffic between two devices passes through the router, so the router could be holding it. `tools/speed_server.py` tests that by running the same page from the Mac.

## The iPhone against the Mac instead

Same page and network, served by `tools/speed_server.py`. The iPhone was charging this time.

| Test | Typical | Slowest | Over 150 ms |
|---|---|---|---|
| New connection each time | 32 ms | 517 ms | 4 of 20 |
| One open connection | 19 ms | 258 ms | 2 of 20 |

- **The delay is on the projector's side**, in its network handling or its Wi-Fi link. The iPhone, the Mac and the router in general are much faster.
- Not ruled out: the router treating the projector's Wi-Fi band differently. The Mac is on 5 GHz. The projector's band is unknown.
- Next: requests on one open connection every 0.1, 0.25, 0.5 and 1 s, because back-to-back connections took about 5 ms. If steady traffic stays fast, the remote can send a little while its page is open.

## The iPhone against the projector again, fast Wi-Fi on

| Test | Typical | Slowest | Over 150 ms |
|---|---|---|---|
| New connection each time | 648 ms | 3407 ms | 13 of 20 |
| One open connection | 554 ms | 13576 ms | 18 of 20 |

None failed. The iPhone was charging, as in the Mac comparison, so charging does not explain the difference.

## Does steady traffic help? 27 December, from the Mac

One open connection, fast Wi-Fi off, just after a restart. The first request of each block is left out.

| Interval | Median | 90th percentile | Worst | Over 150 ms |
|---|---|---|---|---|
| 0.1 s | 5.8 ms | 1023.9 ms | 2560.0 ms | 20 of 78 |
| 0.25 s | 24.0 ms | 1050.6 ms | 1574.8 ms | 19 of 46 |
| 0.5 s | 511.3 ms | 1024.7 ms | 1199.6 ms | 17 of 30 |
| 1 s | 300.3 ms | 1819.1 ms | 2645.2 ms | 9 of 18 |

- **Not a reliable fix.** A quarter of replies were slow even at ten requests a second. Matching blocks varied a lot.
- **Clue (a guess, not proved):** the delays sit near 512, 1024, 1536 and 2560 ms. A router normally sends a beacon every 102.4 ms, so these are 5, 10, 15 and 25 beacons. That fits a Wi-Fi chip that sleeps and wakes only at every fifth beacon, whatever Android asks for.
- **Against it:** pings were mostly fast in the same periods, and the performance lock and a constant ping did not help.
- Next: read the projector's Wi-Fi band and repeat the speed test on the other band. The router's beacon and DTIM settings are the second option, and the owner's to change.

## The iPhone after the restart, 27 December, fast Wi-Fi off

New connections: 648 ms typical, 8897 ms slowest, 14 of 20 over 150 ms. One open connection: 623 ms, 4944 ms, 18 of 20. None failed. A restart did not change the delay. The Mac's own check may have overlapped slightly.

## Low-delay Wi-Fi mode, probe 0.5, 27 December, from the Mac

The projector was on 5 GHz (5785 MHz, 162 Mbps, -56 dBm). One open connection, low-delay mode on throughout, nothing failed.

| Interval | Median | 90th percentile | Worst | Over 150 ms |
|---|---|---|---|---|
| 1 s | 636.5 ms | 3525.1 ms | 4154.6 ms | 21 of 28 |
| 0.25 s | 42.6 ms | 1536.0 ms | 3071.7 ms | 20 of 46 |
| Ping to the projector | 4.5 ms | 48.9 ms | 799.7 ms | 1 of 77, 3 lost |
| Ping to the router | 4.2 ms | 47.9 ms | 94.7 ms | 0 of 80 |

- **No help.** The first half was slower than the second, so it does not show that the mode made things worse either.
- Many delays are within a few ms of 512, 1536, 2048, 2560, 3072 and 4096 ms, which strengthens the beacon idea. The Wi-Fi chip may answer pings by itself while the rest of the projector's Wi-Fi sleeps. Still a guess.
- Not the band or the signal.
- Next, probe 0.7: the projector sends one byte ten times a second while the remote is open. Its own traffic may keep the Wi-Fi awake where requests from outside did not.

## Does the projector's own traffic help? Probe 0.8, 27 December, from the Mac

One request a second on one open connection, in alternating blocks. In "stream" blocks the projector also sent one byte ten times a second on a second connection. The owner used the Home switch during part of it.

| Condition | Median | 90th percentile | Worst | Over 150 ms |
|---|---|---|---|---|
| Quiet | 530 ms | 1536 ms | 4079 ms | 35 of 45 |
| Stream open | 2850 ms | 4115 ms | 4614 ms | 44 of 45 |

- **Much worse, in all three pairs.** Dropped.
- Nearly all of the projector's bytes reached the Mac, while requests going to the projector waited 2 to 4 s. The delay seems to affect traffic going to the projector.
- Pings (ICMP) and name lookups (UDP) are fast, and only TCP has been seen to wait. Next: TCP and UDP side by side.

## TCP and UDP side by side, 27 December: inconclusive

TCP: 524 ms median, 2063 ms worst, 37 of 50 over 150 ms, about one request every 5 seconds. None of the direct UDP questions to port 5353 was answered. Android's own name service may share that port and take them. A test on a separate port could settle it, but would not change the plan below.

## Where this leaves Luma
**Documented limit:** a command usually takes about 0.5 s to reach the projector, and sometimes 2 to 4 s. It does arrive: no request failed in any speed test. Tried without success: one open connection, a constant ping, two Android Wi-Fi modes, steady requests and steady traffic from the projector. Not tried: 2.4 GHz and the router's beacon settings.

- Fine for: play, pause, open an app, Siri and assistants.
- Not good enough for: moving around with arrows from a phone. The remote stays the main way to move around, and the phone page should offer direct choices instead of arrows.
- The target of a 150 ms median acknowledgement is not met.

## Luma 0.2 on the device, 27 December

Part 6 and the app buttons work from the owner's iPhone. The owner reports that pause and resume are far too slow and sometimes do nothing.

From the Mac, 20 small requests on new connections: 536 ms median, 1607 ms worst, 14 of 20 over 150 ms. The projector's delay is unchanged.

Found in 0.2: every tap opened a new connection, which can be held up twice. A repeated tap within 3 seconds was ignored. YouTube was asked once and not checked. Luma 0.3 keeps the connection open, accepts repeated taps, checks YouTube's state and asks again for up to 4 seconds. 9 simulated tests pass. On the **device**, one pause from the iPhone was confirmed in 0.9 s, of which 0.3 s on the projector, and one resume in 0.8 s, of which 0.1 s on the projector (screenshots). More timings are still wanted.
