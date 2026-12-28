# MackDex <-> Mack Web Browser contract (from MackDex `main` @ 7c1aa6f)

Supplied by the MackDex chat. `docs/BROWSER_IPC.md` is the transport spec; this file is the launch/identity/feature contract.
Status column: **done** = implemented and checked on `99c68969`, **todo** = still to build.

## Identity and launch
- Package `io.github.mackweb.browser`, signed with MackDex's release keystore (`checkSignatures(...) == SIGNATURE_MATCH`). **done**
- Mack follows MackDex's look (and reads `io.github.mackdex.extra.LAYOUT`) only when Android records `io.github.mackdex` as the
  sender of the intent. So MackDex must start Mack itself (`startActivity` or `LauncherApps`), as it does today. The extra or a
  referrer extra from any other sender (a shell command included) is ignored.
- MackDex starts the browser with explicit, package-pinned intents (`FLAG_ACTIVITY_NEW_TASK`, no extras):
  - meeting link: `ACTION_VIEW` + https URL, open in a **new tab**. **done**
  - Work Mode: `ACTION_MAIN`/LAUNCHER, no data, open the **Meetings home** (New Tab dashboard). **done** (a fresh start and Ctrl+T show the Meetings home Start Page; a bare launch with saved tabs restores them, verified 2026-12-23 Part 5)
- Incoming URLs are untrusted: http/https only (**done**); upgrade http to https except loopback, with a toast (**done**; LAN IPs are
  upgraded too, the error page offers "Open the http version (not secure)" only for a URL whose https upgrade failed).
- `BROWSER_DOWNLOAD_URL` is empty on the MackDex side on purpose; do not invent one.

## Screen frames
Transport, messages, clamps, stream format and gates: see `BROWSER_IPC.md`. Additional facts:
- `screenrecord --output-format=h264 --size WxH --bit-rate B --time-limit 170 -`, restarted about every 170 s (new SPS/PPS + IDR). No fps parameter.
- MackDex ends the stream on `MSG_CLOSE`, on pipe close, and immediately if the browser process dies (`linkToDeath` on `replyTo`).
- Pacing: about 8 fps was achieved before with a 15 fps draw cap; cap decode and draw in the browser.
- User gate on the MackDex side: `work_mode_allow_frames` (default false). The browser must also ask in its own UI before every
  `MSG_OPEN` and show a visible "sharing" banner with Stop.
- Shim: `navigator.mediaDevices.getDisplayMedia` on WebCodecs `VideoDecoder` -> canvas `captureStream()`. Stop must call the real
  `track.stop()` and fire `ended`/`inactive`. Consent dialog: default focus "Not now", ignore positive taps in the first 700 ms.
  Known limit: pages that detect `getDisplayMedia` at load may miss a late shim. `FrameClient`, shim and consent UI **done** (Part 5: consent shown, "Not now" gives `NotAllowedError`, no `screenrecord` left).
- Verified by MackDex so far: unauthorised callers are refused. Untested: the stream and gates 2-3 (need this browser).

## Features to port from the embedded `WorkBrowserActivity`
| Feature | Status |
|---|---|
| Tabs, max 12, strip with +/x/active, popups as tabs (`onCreateWindow`) | done (verified: Ctrl+T/W, close, restore) |
| Omnibox: URL + DuckDuckGo search, lock/warning, refuses javascript:/data:/file:/intent:/content:, bare host -> https, localhost -> http | done (error indicator todo) |
| Error page for cleartext/SSL/network, reload retries failing URL | partly (no cleartext variant) |
| Nav: back, forward, reload/stop; home, bookmark star; Desktop-site switch (default on) | done (verified: Desktop toggle swaps UA) |
| Sidebar: bookmarks, history, downloads, userscripts, quick meetings | bookmarks, history, downloads and userscripts done |
| Find in page, zoom 50-200%, clear browsing data, open in external browser, Safe Browsing | done (find verified 1 of 2; zoom verified; clear data and external open untested) |
| Camera/mic: in-app dialog first, per-origin session cache | done (Part 5: in-app Block/Allow dialog shown on device before the Android dialog; Block verified, Android dialog left to the user) |
| Ad/tracker blocker (built-in list, default off, third-party only, never main frame, 204) | done (adblock-rust 0.14.0 with EasyList and EasyPrivacy, Standard / Strict / Off; default is Standard) |
| Userscripts: name / pattern with `*` / code <= 20 KB, injected after load; honest note that `.crx` cannot run | done (sidebar panel, run once per load) |
| Downloads via DownloadManager (ask first); bookmarks <= 300, history <= 200, downloads <= 50 | done (download untested on device) |
| Meetings home as New Tab: join-with-link, services, camera/mic status, helper status | done (renders as New Tab) |
| Responsive collapse (<640 dp, <760 dp, <480 dp) | done (untested: tablet only) |
| Layout looks: macOS, Windows 11, Windows 10, ChromeOS | done (four styles, Dark and Light) |
| Icon: white background, gradient M in four-colour ring, within radius 33 of 108 dp | done (art from the supplied WebP, within 33 dp) |

## Test matrix (device `99c68969`, release build 1,132,199 bytes, MackDex `9e1062c`)
| Test | Result |
|---|---|
| Omnibox typing, Enter, http -> https upgrade | Pass |
| Ctrl+T, Ctrl+L, Ctrl+F, Ctrl+=, Ctrl+0, Ctrl+W, Esc, Ctrl+J, Ctrl+H, Ctrl+Shift+N | Pass |
| Desktop-site toggle (UA changes, reloads) | Pass |
| Tab close and session restore after force-stop of the browser | Pass |
| Consent dialog: shown, "Not now" rejects page with `NotAllowedError` | Pass |
| Consent dialog: outside tap does not decide; default focus "Not now" | Pass (earlier build) |
| Consent dialog: 700 ms guard timing | **Untested** (log lines exist: `consent tap ignored by guard at N ms`; the measured run was inconclusive) |
| `MSG_DENIED` arg1=2 (switch off) | Pass (MackDex logcat, per owner brief) |
| `MSG_DENIED` arg1=3 (helper unavailable) | Untested |
| Null binder / bind timeout (6 s) -> `NotReadableError: MackDex is not available` | Pass (30 ms) |
| Live stream: H.264 `avc1.64002A`, **1280x800** (the browser's default request; 2560x1600 NOT measured, MackDex clamps width to 1920) | Pass |
| Live stream fps: native 16-24 /s, decoder 16-18, canvas 15 | Pass |
| Live stream CPU/mem: browser ~75 % of one core, WebView sandbox ~30 %, `media.hwcodec` ~22 %, `screenrecord` ~8-10 %; browser PSS ~86 MB | Measured |
| Stop sharing: `MSG_CLOSE`, `track=ended`, banner gone, 0 `screenrecord` | Pass |
| `screenrecord` 170 s restart (new pid at ~173 s, one 2 s dip to 12 fps, no freeze) | Pass |
| `linkToDeath`: force-stop browser mid-stream -> MackDex `stream closed`, 0 `screenrecord` at +0.5 s | Pass |
| Shields Standard: 3 of 5 tracker URLs blocked, badge shows 3 | Pass |
| Shields Strict: 5 of 5 blocked; per-site mode persists | Pass |
| Tracking-param strip (`utm_*`, `fbclid` removed, `id`, `q` kept) | Pass |
| Popup without gesture is blocked (`window.open` -> null) | Pass |
| Geolocation: default Block; site panel Ask -> dialog; Block -> error 1 | Pass |
| Fullscreen element (chrome hidden, Esc exits, `fullscreenchange` events) | Pass |
| File chooser opens system picker; cancel returns | Pass (no file chosen) |
| Download: confirm dialog, notification, manager row, Delete removes it | Pass (Open / live progress not exercised: 300 KB finishes instantly) |
| Userscript add / run once per load | Pass (fixed a triple run) |
| Private tab: cookie visible in the private tab only; gone after the last private tab closes; no history/session entry | Pass |
| Bookmark star toast, Clear browsing data (cookies gone after reload) | Pass |
| Site settings panel (Camera, Mic, Location, Popups, Desktop, Shields) | Pass (Location exercised) |
| Narrow layouts 370-550 dp | Pass (unit) and Pass (device, `wm size` 360/412/540 dp portrait, Part 5) |
| External-browser fallback, Android Autofill hook | **Untested** |
| adblock-rust 0.14.0 JNI loads, blocks (Standard 4 of 5, incl. `gtm.js` by path rule), 16 KB aligned `.so` | Pass |
| Cosmetic hiding (`.ad-banner` hidden in Standard, `.newsletter-popup` also in Strict) | Pass |
| GPC: `Sec-GPC: 1` request header, `navigator.globalPrivacyControl === true` | Pass |
| Chrome mode readout from live geometry (1280x800 dp landscape -> DESKTOP) | Pass |
| TOUCH chrome (forced): bottom omnibox, tab-count button, switcher grid, swipe bar -> next tab, pull-to-refresh hint | Pass |
| Real portrait rotation / small floating window (370-550 dp) | **Untested** (could not rotate or resize on this device; budget logic unit-tested at 370/450/550/700/900/1280 dp) |
| Split view: two panes, divider, accent marker, tap right pane moves focus | Pass |
| Vertical tabs, workspaces (Work dot, filter), persisted across restart | Pass |
| Sleeping tabs: trim-memory MODERATE slept 1 tab, tap woke it and restored the page | Pass |
| Reader mode on an article page | Pass |
| Four layout styles (macOS, Windows 11, Windows 10, ChromeOS) render distinct chrome | Pass (screenshots) |
| Toolbar budget unit tests (3) | Pass |
| Crashes / ANRs in logcat during the session | 0 / 0 |
| Unit tests: UrlPolicy, AnnexBParser (6), Shields, userscript patterns | Pass |

Note: during live runs the share sometimes started with no input from the tester (cause unknown, probably a concurrent human tap).
