# Mack Web Browser: roadmap after 2.0.10

2026-12-28. Approved; being built on `feat/roadmap`. V = verified by the planning agent (source given), R = remembered, not re-checked.

## Roadmap

Effort is in working days for one developer and comes from the planning agents' estimates; none is measured. Total is roughly 105-125 days.

| Release | Theme | Contents | Days |
|---|---|---|---|
| **2.0.11** | Safety and fixes | E: two-device meeting test, End call on the lock cover · D1 userscript pattern bug · D2 HTTP sign-in prompt · B5 webkit upgrade · B4 HTTPS-only warning | 9-10 |
| **2.1.0** | Privacy and everyday use | B2 forget this site / clear on close · B1 cookie banners · D3 share into Mack, Add to Home screen · C1 reader and read aloud · GPC test · D4 show QR | 17-19 |
| **2.2.0** | Bookmarks | Two-device sync test · A1 bookmark folders · A2 offline pages · C2 translate stopgap · C3 voice search · D4 QR scanner | 16-19 |
| **2.3.0** | Media and PDF | Media service · C4 PDF viewer · C5 background play · B3 fingerprinting protection · B1b cookie "reject" clicks | 17-23 |
| **2.4.0** | Power users and sync | D5 userscript manager · A3 tabs and history sync | 21-24 |
| **Server track** | Runs beside the releases, after the lawyer's check | F2 policy rewrite · F3 server · F1 usage counts · opt-in crash reports | 15-20 |
| **Later** | Not scheduled | C6 on-device translation · proxy, Orbot, WireGuard · B1c autoconsent | 25-40 |

### Rules for every item
- Its own branch from `main`, small commits, explicit paths only.
- Unit tests for Debug and Release plus the Rust tests pass before a device check.
- Checked on the S24 (and the tablet where the item says so) before it is called done; what was not checked is written in the release notes.
- README, PRIVACY.md and NOTICE change in the same release as the feature; every new network host is named in PRIVACY.md.
- A release is published only on your go-ahead.

### Decisions (owner, 2026-12-28)
1. Usage counts: on by default, as Brave does, with a notice (also to existing users) and a switch.
2. Bookmark cap: left to the implementer; 2000.
3. Translation: Google ML Kit, on device. PRIVACY.md must say what it reports to Google. **Changed later the same day:** ML Kit is replaced by Firefox's Bergamot translator, on device (built).
4. Userscripts in private tabs: a switch per script, off by default.
Not answered, so unchanged or per the recommendation: audio in a locked private tab keeps stopping; the translate-by-address
stopgap is not needed with ML Kit; the `__mdxsh` interface is replaced if it can be without weakening Shields.

Pace: built in parallel waves; releases are still published only on the owner's go-ahead.

Short paths: `ui/…` = `ui/src/main/java/io/github/mackweb/browser/ui/`, `engine/…` = `engine/src/main/java/io/github/mackweb/browser/engine/`.

## Part A. Bookmarks, sync and offline pages

**Findings from the code**
- Bookmarks are a flat list keyed by address (`ui/BrowserStore.kt`, cap 300). Sync merges per address, newest wins (`engine/BookmarkSync.kt`).
- A version bump inside the existing Drive file is not safe: a 2.0.10 device rewrites the file with only the fields it knows and would erase folder data. Folders need a second file.
- Two-device sync has never been tested (`HANDOFF.md` line 370). Test it on 2.0.10 before building on it.
- Import and export discard folders today (`BookmarkIO` in `engine/HistoryLogic.kt`).
- Saved pages cannot be opened in a normal tab: `engine-webview/.../Hardening.kt` turns file access off.

### A1. Bookmark folders (7-8 days)

**Model**
- `Entry.folder` (a folder id; empty = top level), `Folder(id, name, parent, time)`. One bookmark per address stays the rule. No on-device migration.
- Sync: new file `mack-sync-v2.json` with folders. New builds keep writing the flat list to `mackdex-sync-v1.json` and merge both on download, so old devices keep working.
- Tree rules: orphaned bookmarks go to top level, cycles are cut, depth 8, 200 folders.
- **Decision needed:** raise the bookmark cap from 300 to about 2000 (Chrome imports often exceed 300).

**Steps (one commit each)**
1. `engine/BookmarkFolders.kt`: tree rules, with tests.
2. Extend `BookmarkSync` with folders; existing tests pass unchanged.
3. `BookmarkIO`: tree import and nested export.
4. `BrowserStore`: folder create, rename, move, delete, import.
5. `SyncCodec` v2 and two-file read/write in `ui/DriveSync.kt`.
6. `BookmarksPanel` (`ui/SidebarPanels.kt`): breadcrumb, folder rows, New folder, Move to, Rename, Delete.
7. `ui/BookmarksBarView.kt`: folders as chips with a popover.
8. `ui/ChromeBookmarksApi.kt`: real tree (can ship last; behaviour of the Material page with nested trees is unverified).
9. README and PRIVACY (two files, folder names included).

**Device checks:** import a real Chrome export; bar popover with mouse on tablet; one device on 2.0.10 and one new, with adds, moves and deletes on each side.

### A2. Offline page save (3-4 days)

- Files at `filesDir/saved_pages<suffix>/<id>.mht`, an index in prefs, cap 100 pages, a `mack://saved` page.
- **Step 1 is a half-day device spike:** how to show an `.mht` with file access off (a dedicated viewer tab with network blocked, or serving the file through `shouldInterceptRequest`). Both unverified.
- Then: rules and tests (`engine/SavedPages.kt`), `saveArchive` in the engine, store with cleanup on profile delete, panel, menu entries (hidden in private and guest tabs), viewer with a "Saved copy from <date>" banner, docs.
- Risk: file access widens the attack surface; confine it to the viewer.

### A3. Sync beyond bookmarks (10-12 days)

- One writer per file, so no conflicts: `mack-key.json` (salt and key check) and `mack-dev-<id>.json` per device, encrypted with a passphrase (reuses the PBKDF2 and AES-GCM code from the private lock).
- Content: device name, open tabs, a 7-day "send tab" outbox, and the last 500 history entries only if switched on.
- Never included: private tabs, guest sessions, passwords, cookies.
- Steps: crypto and tests → codec and outbox rules → Drive list/get/put/delete → passphrase setup in Settings → upload own tabs → "Other devices" panel → send tab → history opt-in → remove device / delete all → docs.
- Limits to say in the UI: a forgotten passphrase cannot be recovered; a sent tab arrives when the other device next opens Mack.
- Depends on A1 step 5 and the two-device test.

**Order for Part A:** folders → offline pages → sync.

## Part B. Shields and privacy

**Findings from the code**
- Generic cosmetic rules (like `###cookie-banner`) are not applied today: `shields/rust/src/lib.rs` never asks the engine for class and id selectors. Adding a cookie list alone would do little; B1 must add that lookup.
- The uBO cookie list relies on "trusted" scriptlets that the build skips, and `:style(...)` rules are dropped, so scroll-unlock fixes would not run.
- Both cookie lists come from `ublockorigin.github.io`, already named in PRIVACY.md. No new host.
- Mack is already HTTPS-first with no silent fallback. But the "open the http version" choice is one process-wide set, so it leaks across profiles and private tabs.
- HANDOFF's security rules say no `addJavascriptInterface`, yet `WebViewTab.installScriptlets` adds `__mdxsh` to every page, which also lets a page detect Mack. Not fixed by this plan; needs its own decision.
- `androidx.webkit` is 1.14.0 in the build; stable is 1.18.0 (V).

### B1. Cookie-banner hiding (4-5 days)
- Two download-only lists (EasyList Cookie List, uBO Cookie Notices), compiled as a separate engine, off in Standard, on in Strict/Maximum, per-site off switch.
- New FFI call for class and id lookup plus a small page script; `:style()` allowed for `overflow` and `position` only.
- New `engine/CookieBanners.kt` (pure policy). Touches `FilterLists.kt`, `AdblockEngine.kt`, `SiteShields.kt`, `ShieldsRequestFilter.kt`, `CosmeticCss.kt`, the Shields card and Settings.
- Honest line for the README: "hides banners; does not answer them".
- Lists download only on unmetered networks, so a Strict user sees nothing until Wi-Fi or "Check now".
- Later: **B1b** (2 days) real "reject" clicks through uBO's trusted scriptlets, for the cookie list only. **B1c** (5-7 days) DuckDuckGo autoconsent (MPL-2.0), only if B1b proves too weak.

### B2. Forget this site, and clear when Mack closes (3-4 days)
- `WebStorageCompat.deleteBrowsingDataForSite` (cache, cookies, storage for the whole site), then history rows, permissions and that site's tabs. Bookmarks and downloads stay.
- The API works per site: forgetting `mail.example.com` also clears `example.com`, so the confirm names the domain.
- "Clear when Mack closes": per profile, off by default; options for history and open tabs. Runs on close and again at next start, copying the private lock's pattern. Private tabs stay under the private lock's own "on close" choice.
- Risk to state in the switch text: Android killing Mack in the background counts as closed.
- New: `engine/SiteForget.kt`, `engine/ClearOnClose.kt`.

### B3. Fingerprinting protection, partial (4-5 days)
- A document-start script adds small per-site, per-session noise to canvas and audio readouts and buckets two navigator values. No new JS interface.
- Off by default for one release, then on in Strict/Maximum. Sign-in, payment and meeting hosts are exempt; per-site switch.
- Cannot cover fonts, WebGL parameters, screen size or TLS; say so.
- Device checks: Meet background blur, Maps, a bank login, the three common captchas, Mack's own screen share.

### B4. HTTPS-only warning with allow-once (2-3 days)
- A proper warning page: Go back / Continue once / Always allow HTTP on this site (per profile).
- Allow-once becomes one host in one tab, which also fixes the cross-profile leak.
- A guard for sites that redirect HTTPS back to HTTP (whether this loops today is unverified).
- New: `engine/HttpsOnly.kt`.

### B5. androidx.webkit 1.14 → 1.18 (1 day), then the wider GPC test (1 day)
- Upgrade, build, run all tests. One deprecation warning expected.
- Then try `Profile#addCustomHeader` for `Sec-GPC: 1` on every request and measure with a header-echo page; behind a hidden switch for one release. README wording changes only after the device result.

**Order for Part B:** B5 upgrade → B2 → B4 → GPC test → B1 → B1b → B3.

## Part C. Reader, read aloud, PDF, background play, translation, voice search

**Findings**
- Reader mode cannot be reached on the phone layout: none of the 12 phone menu tiles is Reader.
- `androidx.pdf` is still beta (1.0.0-beta01, no stable release); it supports Mack's minSdk (V).
- ML Kit translation reports to Google (device and app information, per-installation identifiers, performance metrics, chosen languages) and its disclosure page names no off switch (V). Page text stays on the device.

### C1. Reader with Readability, phone tile, then read aloud (4-5 days)
- Mozilla Readability 0.6.0 (Apache-2.0, about 30 KB in the APK, estimate) replaces the home-made script, which stays as fallback. Font size and light/sepia/dark.
- A Reader tile for phones.
- Listen: Android `TextToSpeech` on the article text, using only voices that work offline. Bar with A−, A+, theme, play/pause, speed. Stops on navigation, tab switch, private lock and leaving Mack.
- New: `engine/ReaderText.kt`, `engine/ReaderPrefs.kt`, `ui/ReadAloud.kt`, `ui/ReaderBar.kt`.
- Follow-up (2-3 days): `ui/MediaPlaybackService.kt` so reading continues in the background with a media notification. C5 reuses it.

### C2. Translate stopgap (0.5-1 day)
A menu item "Translate with Google (sends this page's address to Google)", with a one-time confirm, hidden in private tabs. Fails on pages behind a login. **Decision needed:** is this label acceptable?

### C3. Voice search (1 day)
- A mic button in the address bar, off by default, hidden in private tabs, shown only when the bar is focused and empty.
- No microphone permission for Mack; the device's speech screen records (from memory, confirm on device).
- Setting text: "Your voice is handled by your device's speech service, usually Google's, which may send audio to its servers. Mack receives only the text."

### C4. In-app PDF (5-7 days, including a one-day spike)
- `androidx.pdf:pdf-viewer-fragment` (Apache-2.0), pinned to an exact version. It uses the system renderer, bundles no parser, and brings search and text selection.
- The spike measures APK size (expect 1-2 MB, unverified) and theme needs. Fallback if it fails: the platform `PdfRenderer` in an isolated process, more days and no text search below Android 15.
- New: `ui/PdfTab.kt`, `ui/PdfViewerHost.kt`, `engine/PdfRouting.kt`.
- PDFs are fetched to the app cache, never enter the Downloads list, and are removed when the tab closes. Setting "Open PDFs in Mack", on by default; any error falls back to the download prompt.
- Viewing only: no form filling or annotation.

### C5. Background audio and video (4-6 days)
- Generalises the meeting keep-alive rather than copying it; off by default; one tab at a time; released 10 minutes after a pause.
- Never applies in a locked private tab: locking stops playback.
- Starts with a half-day device check: does audio already survive leaving Mack today?
- **Order constraint:** only after Part E is settled, because it touches the same keep-alive code as calls.

### C6. On-device translation (owner chose ML Kit; the text below compared it with Firefox's Bergamot models) (2-day spike, then 8-12 days)
- MPL-2.0 (V). Runs as WebAssembly in a hidden WebView, no native build work. Engine about 6.5 MB; models roughly 20-40 MB per language pair (unverified for current models); pivots through English.
- Not recommended: ML Kit (reports to Google, closed source) and a self-hosted translation server as the default (page text, including signed-in pages, would reach your server).
- **Decisions needed:** whether "no closed Google analytics SDK" is a hard line; where the models are hosted (Mozilla, GitHub Releases, or your server); how many MB per language is acceptable.

**Raised by the agent, for a lawyer:** the APK already bundles third-party GPL-3 code (MaterialYouNewTab) next to closed Google sign-in libraries. Worth a view before adding more closed libraries.

**Order for Part C:** C1 → C2 → C3 → media service → C4 → C5 → C6.

## Part D. System entry points, HTTP sign-in, QR, userscripts

**Findings from the code**
- The manifest has only the launcher and "open a link" filters. No share, selected-text or web-search entry.
- HTTP Basic/Digest sign-in is not handled anywhere: such sites show a bare 401. The gap is confirmed.
- **Existing bug:** the userscript pattern matcher lets `*` in the host run across `/`, so `https://*.example.com/*` also matches `https://evil.com/x.example.com/`. Fix it before scripts gain any powers.

### D1. Userscript pattern fix (half a day)
New `userscripts/.../MatchPattern.kt` with real match-pattern rules, and a test for the evil-host case.

### D2. HTTP sign-in prompt (2 days)
- `onReceivedHttpAuthRequest` in `engine-webview/.../WebViewTab.kt`; new `engine/HttpAuthPolicy.kt` and `ui/HttpAuthPrompt.kt`.
- Only the tab in front may ask; never a locked private tab or a cross-site sub-resource; at most 3 attempts per page load.
- Title is the host; the site's own "realm" text is shown quoted. On `http://`: "This password is sent without encryption."
- Kept in memory until Mack closes; never saved.
- Device checks: a home router, wrong password three times, a private tab locked while the dialog is open.

### D3. System entry points (2.5 days)
- New `engine/IncomingIntent.kt` (pure rules), `app/.../EntryActivity.kt` (receives share, "Search with Mack" and web search, then hands only the text to `MainActivity`), `ui/HomeShortcut.kt`.
- Shared content always opens in a normal tab, becomes only an http(s) load or a search, and never opens `mack://` pages or unlocks private tabs.
- "Add to Home screen" is disabled for private tabs, so a private address never reaches the launcher.
- Test first on a phone: whether "Search with Mack" would otherwise start a second Mack inside the other app (unverified).

### D4. QR (1 day to show, 3 days to scan)
- **Show QR for this page:** ZXing core (Apache-2.0, about 0.1-0.2 MB after shrinking, estimate). No camera.
- **Scanner in the address bar:** an overlay inside Mack, camera on only while it is visible, result shown with the host in bold and Open / Copy / Cancel. Nothing opens by itself.
- Decide after measuring: CameraX (about +1 MB, estimate) or the platform camera API (no added size, about 200 lines).

### D5. Userscript manager (about 11.5 more days, three releasable phases)
- **13a (5 days):** standard `@match` / `@include` / `@exclude` / `@run-at`, source moved to files with a 1 MB cap, real document-start injection, install from a `.user.js` link through a review screen showing where it runs and what it can do. Broad patterns skip sign-in and payment hosts.
- **13b (4 days):** `GM_addStyle`, `GM_info`, stored values, clipboard, open in tab; manual "Check for updates", with a new review when an update adds sites or powers.
- **13c (3 days):** `GM_xmlhttpRequest` only to hosts approved at install (https, no cookies, no local network), and `@require` pinned by hash.
- Honest limit: scripts share the page's own JavaScript world, so this is weaker than a real extension.
- **Decision needed:** whether scripts run in private tabs (proposal: a per-script switch).

**Order for Part D:** D1 → D2 → D3 → D4 show → D4 scan → D5.

## Part E. Private tabs and meetings

**Headline:** the feared bug is already handled in 2.0.10's code. A locked private tab that is in a call or sharing the screen is not paused, muted or parked. This has not been confirmed on a device, so a device pass comes first.

**What the code does today (verified in code, not on a device)**
- An ordinary private tab is paused, hidden and muted on lock, so plain audio or video stops.
- A tab holding the camera or mic, or sharing the screen, keeps running under the lock cover (`PrivateLock.hidesPage`, `ScreenShareController.keepsRunning`). The cover says "A call or screen share is still running."
- Notifications are neutral: "Mack is using your camera or microphone", no site name.
- **Lock now** does not end a call. Wrong passcodes do not touch tabs.
- While locked, Mack stays black to viewers of a whole-screen share.
- Closing Mack ends the call and applies the "on close" choice.

**Samsung Secure Folder (research)**
- Confirmed on Samsung's support pages: on One UI 8 the default auto-lock is "When screen turns off", "Each time I leave an app" was removed, and settings exist for notifications while locked and "Allow background activity while locked".
- Not confirmed by Samsung: that a call or music continues after the folder locks. Community replies say apps keep running.
- So the model is "the lock gates seeing, it does not stop running", which Mack already follows for calls and shares.

**Gaps to close (2.5-3 days)**
1. Device pass first (script below); fix only what fails.
2. "End call" / "Stop sharing" button on the lock cover, needing no passcode. Today there is no in-app way to hang up while locked.
3. The same action on the notification.
4. Only if the device pass fails: calls inside a cross-site iframe are not counted as calls; stop the share when Mack is swiped from Recents.
5. One line in the settings note: "Calls and screen shares keep running while locked; other sound stops."
6. New wiring test `PrivateLockLiveCallWiringTest`.

**Open choice:** plain audio or video in a private tab stops on lock (stricter than Samsung). Keeping it playing belongs to background play (Part C).

**Device script (S24 plus a second device)**
1. Meet in a private tab, camera and mic on; Home, another app for 2 minutes. The other device still sees and hears you.
2. Return: cover says still running; 3 wrong passcodes leave the call alone; unlock shows the live page with no reload.
3. Repeat with Teams, with "screen off" and "after N minutes".
4. Share one app, then the whole screen; leave and return locked.
5. Lock now mid-call: call continues. End call on the cover: the other side sees you leave.
6. Hang up remotely while locked: the notification goes within seconds.
7. YouTube in a private tab, then leave: sound stops.
8. Unlocked private call into picture-in-picture, then screen off and on.
9. Swipe Mack from Recents mid-call and mid-share.
10. A normal-tab call alongside locked private tabs.

## Part F. Your own server, usage counts, and network privacy

### F1. Usage counts (modelled on Brave)

**What Brave does**
- Usage ping (V): platform, channel, version, daily/weekly/monthly flags, install week, no user or device id; the CDN removes the IP. https://github.com/brave/brave-browser/wiki/Brave%E2%80%99s-Capture-of-Usage-Data
- P3A (V): multiple-choice questions with bucketed answers, each sent separately, random delay, IP stripped at the edge, logs deleted within 7 days, a switch in settings. https://brave.com/privacy-preserving-product-analytics-p3a/
- "On by default" for both is R (Brave's help pages could not be opened).

**What Mack would send**
- An active ping, at most once a day: version, channel, Android bucket (11-12 / 13-14 / 15+), phone or tablet, and daily / weekly / monthly / first flags worked out on the device.
- About five feature answers (layout, Shields mode, private lock on, Drive sync used, SponsorBlock on), each as its own request at its own random time, so they cannot be joined into a fingerprint.

**Never sent:** addresses, searches, page titles, any install or advertising id, device model, locale, exact times, anything from private tabs.

**Keeping answers unlinkable:** no id, no cookies, fixed user agent, random delay of 0-6 hours, one attempt with a 5-second timeout, server stores no IP and only adds to counters, any count under 10 shown as "<10".

**Default: the decision to make**
| Choice | Result |
|---|---|
| On by default with disclosure (Brave's way) | Near-complete numbers. Weaker legal position in the EU and India. |
| Opt-in | Cleanest legally; low and skewed numbers. |
| **Recommended:** first-run card with two equal buttons, nothing sent before a choice | Clean legally, better numbers than a buried opt-in. |

Existing users installed Mack under "no analytics", so they must get the choice card after the update, never a silent switch-on.

**Screens:** Settings → Privacy: "Send anonymous usage counts", and "See exactly what is sent" (the next request and the last ten).

**Steps (6-8 days)**
1. Payload spec and a unit-tested builder in `engine`.
2. Sender modelled on `shields/.../HttpsFilterHttp.kt`.
3. Schedule through JobScheduler as in `shields/.../FilterManager.kt`.
4. Choice card for first run and for upgrades.
5. Settings switch and viewer in `ui/.../SettingsPage.kt`.
6. Tests: nothing is sent when off, before a choice, or on failure.

**Risks:** trust damage for a browser sold on "no analytics"; F-Droid would flag default-on as tracking (R).

### F2. Legal checklist (not legal advice; for a lawyer)

- **India, DPDP Act 2023:** covers personal data only. A ping with no id and no stored IP is arguably outside it, but the IP is processed in transit. DPDP has no "legitimate interest" ground (R), so if the ping were treated as personal data, default-on has no basis. Rules notified 14 Nov 2025; notice and consent duties start about May 2027 (V). https://static.pib.gov.in/WriteReadData/specificdocs/documents/2025/nov/doc20251117695301.pdf
- **EU, ePrivacy Art. 5(3):** reading information from the device and sending it needs consent unless strictly necessary, even when not personal (R); EDPB guidelines of 7 Oct 2024 read this broadly (V). https://www.edpb.europa.eu/public-consultations/guidelines-22023-on-technical-scope-of-art-53-of-eprivacy-directive_en
- **France's CNIL** exempts pure audience measurement under conditions (V, from summaries); national guidance only. https://www.cnil.fr/en/sheet-ndeg16-use-analytics-your-websites-and-applications
- **California:** CCPA thresholds very unlikely to be met; the policy must still be accurate (R).
- **Before any build ships:** rewrite `README.md` ("No account, no analytics and no developer server") and the opening of `PRIVACY.md` ("does not operate any server"). New text names the endpoint, every field, the default, the switch, retention, the hosting provider and a contact. Existing users get an in-app notice and release notes.

Effort: 2 days of writing plus the lawyer's review.

### F3. Minimal server (3-4 days, then about half a day a month)

- One HTTPS endpoint: checks each field against an allow-list, adds to a `(date, question, answer)` counter in SQLite, returns 204. Keeps no raw requests.
- Hosting: a small VPS, roughly ₹400-600 a month plus a domain at about ₹1,000 a year (R, approximate). No CDN in front, or name it in the policy.
- No IP logging: access log off, error log without client address, rate limit in memory only. Config published.
- Server code public (AGPL or GPL-3) with a public read-only totals page.
- If the server is down: the app sends once, gives up silently, never blocks startup, never queues.

### F4. What else the server could do

| Item | Effort | Running cost | Verdict |
|---|---|---|---|
| Opt-in crash reports (user reads the report first, addresses scrubbed, 90-day retention) | 4-6 days | none extra | **Recommend** |
| Filter-list mirror | 2-3 days | small | Skip for now: you would see every user's IP daily |
| Self-hosted translation | 5-8 days | about ₹2,000-4,000 a month (R) | Skip: the server would read page text |
| Sync relay, end-to-end encrypted | 15-25 days | small | Skip for now: Drive sync exists |
| Hosted VPN | see F5 | high | Skip |

### F5. Network privacy (later, in this order)

**(a) Proxy setting, 4-6 days**
- `ProxyController.setProxyOverride` applies to all WebViews in the app (V), so it is an all-of-Mack switch; private-only routing is impossible. https://developer.android.com/reference/androidx/webkit/ProxyController
- `flushPooledConnections` in `engine-webview/.../WebViewTab.kt` (lines 121-129) clears the override today and would silently drop a user's proxy; it must re-apply the active one.
- Mack's own requests bypass the WebView proxy and would leak the real IP: `HttpDownloadJob`, `SegmentDownloader`, `HttpsFilterHttp`, `SponsorBlockController`, `SearchBook`, `FaviconStore`, `AvatarLoader`, `DriveSync`, and the usage ping. Each needs the same proxy or must pause. WebRTC can also leak (R).

**(b) "Route through Orbot (Tor network)", 3-4 days after (a)**
- Start Orbot by intent and read its ports (defaults SOCKS 9050, HTTP 8118; V from summaries). Fail closed if Orbot stops.
- Label: "Hides your IP from sites. Not Tor Browser: sites can still fingerprint this browser."

**(c) Your own WireGuard VPN, 10-15 days**
- Official `com.wireguard.android:tunnel` library, Apache-2.0 (V). The user imports a `.conf` file.
- Android shows its VPN prompt; only one VPN runs at a time, so it disconnects the user's other VPN (R). Adds several MB.

**(d) Paid hosted VPN: not realistic for one developer**
- Brave's is run by a partner (V). Needs servers in many regions, billing, abuse handling.
- India's 2022 CERT-In directions require VPN providers to keep customer records for five years (R, must be checked), which contradicts a no-logs promise.

**Sequence for Part F:** lawyer check and document rewrite → server → ping client and choice card → opt-in crash reports → later: proxy, Orbot, WireGuard.
