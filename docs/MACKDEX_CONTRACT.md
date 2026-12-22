# MackDex <-> MackDex Browser contract (from MackDex `main` @ 7c1aa6f)

Supplied by the MackDex chat. `docs/BROWSER_IPC.md` is the transport spec; this file is the launch/identity/feature contract.
Status column: **done** = implemented and checked on `99c68969`, **todo** = still to build.

## Identity and launch
- Package `io.github.mackdex.browser`, signed with MackDex's release keystore (`checkSignatures(...) == SIGNATURE_MATCH`). **done**
- MackDex starts the browser with explicit, package-pinned intents (`FLAG_ACTIVITY_NEW_TASK`, no extras):
  - meeting link: `ACTION_VIEW` + https URL, open in a **new tab**. **done**
  - Work Mode: `ACTION_MAIN`/LAUNCHER, no data, open the **Meetings home** (New Tab dashboard). **todo** (blank tab for now)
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
  Known limit: pages that detect `getDisplayMedia` at load may miss a late shim. `FrameClient` stub **done**; shim and UI **todo**.
- Verified by MackDex so far: unauthorised callers are refused. Untested: the stream and gates 2-3 (need this browser).

## Features to port from the embedded `WorkBrowserActivity`
| Feature | Status |
|---|---|
| Tabs, max 12, strip with +/x/active, popups as tabs (`onCreateWindow`) | done (overflow scrolling only) |
| Omnibox: URL + DuckDuckGo search, lock/warning, refuses javascript:/data:/file:/intent:/content:, bare host -> https, localhost -> http | done (error indicator todo) |
| Error page for cleartext/SSL/network, reload retries failing URL | partly (no cleartext variant) |
| Nav: back, forward, reload/stop; home, bookmark star; Desktop-site switch (default on) | back/forward/reload/switch done; home, bookmark todo |
| Sidebar: bookmarks, history, downloads, userscripts, quick meetings | todo |
| Find in page, zoom 50-200%, clear browsing data, open in external browser, Safe Browsing | Safe Browsing done; rest todo |
| Camera/mic: in-app dialog first, per-origin session cache | todo (currently denied) |
| Ad/tracker blocker (built-in list, default off, third-party only, never main frame, 204) | todo (replaced by adblock-rust path; keep the same defaults) |
| Userscripts: name / pattern with `*` / code <= 20 KB, injected after load; honest note that `.crx` cannot run | todo |
| Downloads via DownloadManager (ask first); bookmarks <= 300, history <= 200, downloads <= 50 | todo |
| Meetings home as New Tab: join-with-link, services, camera/mic status, helper status | todo |
| Responsive collapse (<640 dp, <760 dp, <480 dp) | todo |
| Layout looks: macOS, Windows 11, Windows 10, ChromeOS | todo |
| Icon: white background, gradient M in four-colour ring, within radius 33 of 108 dp | done (art from the supplied WebP, within 33 dp) |
