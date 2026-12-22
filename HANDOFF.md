# MackDex Browser: handoff

Repo: `mayank-sarathe/MackDex-Browser`, branch `main`. Package `io.github.mackdex.browser`, GPL-3.
Companion repo: `MackDex` (`io.github.mackdex`). **Never mix browser code into MackDex or the reverse.**

## Status
- Verified on `99c68969` (release-signed, MackDex key, MackDex `9e1062c`): tabs (max 12), omnibox, desktop mode, hardened WebView,
  https upgrade, Meetings home, find, zoom, bookmarks/history/downloads/scripts panel, clear data, per-site permissions panel,
  private tabs (separate WebView profile, wiped on close), popup blocking, geolocation prompt, fullscreen, file chooser,
  Shields (pure-Kotlin host-list engine + tracking-param stripping), userscripts, Ctrl shortcuts, live screen share.
- **Live stream works**: 1280x800 H.264, ~15 fps canvas, clean Stop, 170 s restart, `linkToDeath` cleanup. See the matrix in
  `docs/MACKDEX_CONTRACT.md`. Not measured: 2560x1600 (browser requests 1280x800; MackDex clamps width to 1920).
- **Shields design:** `FilterEngine` seam in `:shields`; `HostListEngine` reads `assets/filters/{standard,strict}.txt` (147 hand-curated rules).
  Never blocks main frames, first-party or meeting hosts. adblock-rust is **not built yet**: the Rust toolchain is not installed
  (needs the rustup installer, awaiting the owner's approval).
- Not done / untested: adblock-rust JNI, narrow-width layouts, consent-guard timing, external-browser fallback, Android Autofill
  (hook is set: `importantForAutofill=YES`), layout looks, cleartext error-page variant.
- APK: 1,132,199 bytes (baseline 1,097,247; +34,952 with no native library).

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
1. Approve and install Rust (`rustup`, targets `aarch64-linux-android` `x86_64-linux-android`, `cargo-ndk`); build `brave/adblock-rust`
   as a JNI `FilterEngine` (16 KB aligned, `-Wl,-z,max-page-size=16384`), bundle a list, report the APK delta.
2. Narrow-width layout check (370-550 dp) on a phone or a resizable window; measure the 700 ms consent guard.
3. Screen share at 1920x1200 or full 2560x1600 if the owner wants it (MackDex clamps width to 1920).
4. Adaptive icon foreground; layout looks (macOS/Windows/ChromeOS).
5. Only after all of this may MackDex drop anything embedded.
