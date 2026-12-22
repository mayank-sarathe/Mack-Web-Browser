# MackDex Browser: handoff

Repo: `mayank-sarathe/MackDex-Browser`, branch `main`. Package `io.github.mackdex.browser`, GPL-3.
Companion repo: `MackDex` (`io.github.mackdex`). **Never mix browser code into MackDex or the reverse.**

## Status
- Built and verified on `99c68969` (release-signed, MackDex key): tabs (max 12), omnibox, desktop mode, hardened WebView,
  https upgrade, Meetings home, find, zoom, bookmarks/history/downloads panel, clear data, media prompt, responsive collapse,
  Ctrl shortcuts, `FrameClient`, Annex-B parser, `getDisplayMedia` shim, consent dialog and sharing banner.
- **Blocked on MackDex:** `FrameService.onBind` checks `Binder.getCallingUid()`. Inside `onBind` that is the system server, not
  the caller, so the check fails, `onBind` returns null and the connection never opens (the browser gets `onNullBinding`).
  The caller check must move to the first `MSG_OPEN` (which already checks `sendingUid`) or rely on the signature permission.
  Until MackDex ships that fix the live stream **cannot start**. The browser now reports it to the page as
  `NotReadableError: MackDex is not available`. Live fps/CPU/size numbers are therefore untested.
- Not built: adblock-rust (stub only), userscripts, layout looks, cleartext error-page variant.
- APK: 1,097,247 bytes (baseline 1,022,757).

## Decisions (made 2026-12-22)
- **Engine: system WebView, hardened**, behind a `BrowserEngine` interface so GeckoView can be added later.
  Chromium fork rejected (needs 100+ GB disk and 32 GB RAM; host has 15 GB; ongoing rebase burden).
- **Shields: adblock-rust** (Brave, MPL-2.0) via JNI (`cargo-ndk`), plus cosmetic filters/scriptlets injected at document start.
- **Extensions: userscripts only** (document-start injection) plus a small custom `chrome.*` subset. No `.crx`.
  If real extensions become a hard requirement, switch to GeckoView, not a Chromium fork.
- **Screen sharing:** a `getDisplayMedia` shim. MackDex's helper streams H.264 Annex-B over a pipe; the browser feeds a
  WebCodecs `VideoDecoder` in the page, draws to a canvas, and returns `canvas.captureStream()`. **Needs a spike first.**

## MackDex contract and port backlog
See [docs/MACKDEX_CONTRACT.md](docs/MACKDEX_CONTRACT.md) (launch intents, https upgrade, screen-frame facts, and the status of every feature to port).

## Modules (start small)
| Module | Role |
|---|---|
| `:app` | Application, activities, intent handling (`ACTION_VIEW` https, `ACTION_MAIN`) |
| `:engine` | `BrowserEngine` interface; `:engine-webview` implementation |
| `:shields` | Filter lists, per-site shield state, JNI to adblock-rust (`native/adblock`) |
| `:userscripts` | Script store and document-start injection |
| `:screenshare` | `FrameClient` (Messenger IPC) and the WebCodecs shim |
| `:ui` | Tabs, omnibox, shield panel, tablet layout (2560x1600) |

Package root `io.github.mackdex.browser`. Native libs must be **16 KB page-aligned** (NDK 27 does not default to it).

## Security rules
- `addWebMessageListener` with an origin allowlist; no `addJavascriptInterface`.
- File and content access off; no mixed content; certificate errors fail hard; Safe Browsing on.
- One `androidx.webkit` Profile per profile (and per private session). Tabs keep a `saveState` Bundle; destroy background WebViews on `onTrimMemory`.
- Review every external-intent handoff (`intent:` schemes sanitised).
- Ask the user in the browser before every `MSG_OPEN`; show a visible "sharing" indicator.

## Signing
Release key = MackDex's release keystore (same key, checked by certificate, not just name). Use a gitignored
`keystore.properties` (template: `keystore.properties.example`). Never commit keys. A debug-signed build is refused by
`FrameService` (`MSG_DENIED`, caller not trusted), so keep a release-signed variant for dev. Do not generate new keys.

## IPC with MackDex
Authoritative spec: [docs/BROWSER_IPC.md](docs/BROWSER_IPC.md). MackDex routes Work Mode and meeting links with an explicit
`ACTION_VIEW` / launch intent using `setPackage("io.github.mackdex.browser")`, only if the browser's certificate matches its own.
Open items to confirm from MackDex: the real width/height the helper produces at 2560x1600, and its `screenrecord`
restart (~170 s, new SPS/PPS + IDR).

## Device and tooling
- Test device: Redmi Pad Pro 5G `99c68969` (2560x1600, HyperOS 3 / Android 16), WebView 159. Release-signed APKs only.
- Never `adb usb`, `pm clear`, force-stop user apps, or reboot. Screenshot before tapping.
- JDK 17, Android SDK 36, build-tools 35/36, NDK 27.2.12479018. No `gradle` on PATH: copy the Gradle wrapper from MackDex.
  `ANDROID_HOME` is unset: use `local.properties` (`sdk.dir`).

## Credits and licences
GPL-3. Credit MackDex / Smart Dock 1.15.0 (axel358, GPL-3) via the companion app. Brave (MPL-2.0) is a reference; files
copied from it keep MPL headers; Brave branding is not used. Details in `NOTICE`.

## Next steps
0. After MackDex fixes `onBind`: flip `work_mode_allow_frames`, run `tools/test-pages/screenshare.html`
   (`python3 -m http.server 8000`, `adb reverse tcp:8000 tcp:8000`), record width/height at 2560x1600, fps, CPU, clean stop.
1. Gradle scaffold (`:app`, `:engine`) opening a WebView with desktop UA, release-signed, installed on `99c68969`.
2. Screen-share spike: bind `FrameService`, read the pipe, WebCodecs decode in a test page.
3. adblock-rust JNI proof (`cargo-ndk`, 16 KB aligned) and a request-blocking test.
4. Port tabs, omnibox, find, zoom, userscripts from MackDex's `WorkBrowserActivity`.
5. Adaptive icon: extract a transparent foreground from the WebP, keep inside the safe zone.
6. Only after all of this works on `99c68969` may MackDex drop its embedded `WorkBrowserActivity`.
