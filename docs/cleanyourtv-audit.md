# CleanYourTV audit

Checked 27 December 2026, revision `b329a1d756f80663e97d2de29ab593e5b81fff66`, launcher 3.8.

**Decision: write a small Luma Home of our own. Do not fork CleanYourTV.** Use it as a reference for what works on TV firmware.

| Question | Finding |
|---|---|
| Licence | MIT, so reuse is allowed if the notice stays. The Outfit font is under the SIL Open Font License 1.1; the icon licences need a check before any icon is copied |
| Size | The project states about 609 KB. 16,731 lines of plain Java, 4,231 of them in one file |
| Fit with the brief | Its README says no blur, video, network permission or background services. It supports Android 8 and newer |
| Home button | It includes the same method as Luma: an accessibility service that opens it when the stock Home appears (`stock_home_redirect`) |
| Permissions Luma does not want | Exact location (for the Wi-Fi name) and changing protected system settings |
| Installation | Its normal route uses debugging and can disable system packages. The brief rules out permanent debugging and needs approval for disabling packages |

## Why not a fork
- Much of the code serves other TV brands, seasonal decorations, sports cards, add-ons and 36 languages.
- Luma has one projector, 5 or 6 favourites and its own receiver, choices screen and later Canvas. These would have to be threaded through a 4,231-line file that changes often.
- The tested Luma code already covers the hard part: opening over the stock Home after a restart.

## Not verified
- **The build was not reproduced.** It needs Google's Android download server, which this environment does not allow.
- It was not run on the projector. Its speed and memory use there are unknown.

If the owner prefers to try it, it can be installed next to the stock Home without disabling anything.
