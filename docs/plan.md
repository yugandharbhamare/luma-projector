# Plan 3.1

This replaces the order of work in plans 2.0 and 3.0. It condenses the implementation brief of 26 December 2026.

**First demonstration:** say "Play my sample film part 6 on YouTube" and the projector opens the right video. If two videos match, show numbered choices.

| Stage | Deliver | Passes when |
|---|---|---|
| **0 (now)** | Device baseline, capability probe, mock assistant connector | Each essential interaction has a supported path or a documented limit |
| 1 | Audit of CleanYourTV | Reproducible build and a written reuse decision |
| 2 | Luma Home | Every essential feature works with Wi-Fi off, and stock Home can be restored |
| 3 | Safari remote and Siri Shortcuts | Three correct launches from each phone, one launch per request, wireless debugging off |
| 4 | Real assistant connection (needs approval) | Part 6 plays from Claude iPhone chat with the Mac asleep |
| 5 | Measured optimisation | Budgets met, or each miss explained |
| 6 | Luma Canvas | "Play this one" follows the remote's focus, and stale lists are refused |
| 7 | More streaming apps, one at a time | Title-page access and autoplay recorded separately |
| 8 | Other assistants and a 100-request language test | 95 of 100 correct intent decisions |

## Limits that hold throughout
- No root, firmware changes, extra hardware, Home Assistant, Supabase or always-on Mac.
- Stock Home, focus, keystone, HDMI, AirPin and the physical remote keep working.
- Owner approval comes before any public deployment, paid resource or disabled system package.
- No credentials, viewing history or device identifiers in this workspace.
