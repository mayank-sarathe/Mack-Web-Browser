# Mack Web Browser

Standalone Android browser (`io.github.mackweb.browser`, GPL-3), the companion of
[MackDex](https://github.com/mayank-sarathe/MackDex) and the home of its **Work Mode**: a desktop-class browser with a tab strip,
tab groups, split view, vertical tabs, separate profiles, built-in ad and tracker blocking, userscripts, developer tools and
opt-in screen sharing. It follows MackDex's desktop layout (macOS, Windows 11, Windows 10, ChromeOS) when launched from it, and
has its own phone layout in portrait.

**Version 2.0.3 (same package id as 2.0.0, 2.0.1 and 2.0.2, `io.github.mackweb.browser`, so it updates 2.0.x in place; 1.x used another id and installs next to it; Work Mode needs MackDex `1b128a7` or newer): two layouts, one engine, switched by orientation.** The layout is automatic: the browser gives the desktop layout whenever it is started from MackDex; started on its own it gives the desktop layout in landscape and the phone layout in portrait (the system Auto-rotate tile decides when the device turns). The button at the top right of the toolbar switches by hand and locks the orientation, even with Auto-rotate off; long-press it to return to automatic. The phone layout is a top pill address bar plus a five-button bottom bar (Home, Bookmarks, Search, Tabs, Menu), and its Start Page shows real per-profile Shields counts in frosted cards. *Desktop* (landscape, mouse or keyboard, or launched from MackDex) is the tab strip, toolbar, bookmarks bar,
sidebar, split view and developer tools. *Mobile* (portrait touch) is a pill address bar at the bottom or top, scroll-to-hide,
a bottom-sheet menu, a two-column card tab switcher with swipe-to-close and Undo, address-bar swipe gestures, a phone Start Page with a bottom-sheet Customize,
and single-column Settings, About, Downloads, History and Bookmarks. Both share the same tabs, profiles, Shields and settings.

- **Engine:** the system Android WebView (no engine fork), so it is limited by what the installed WebView supports.
- **Shields:** [adblock-rust](https://github.com/brave/adblock-rust) 0.14.0 (MPL-2.0) with EasyList, EasyPrivacy and uBlock filters, uBlock Origin scriptlets and `$redirect` resources injected before page scripts (`DOCUMENT_START_SCRIPT`), auto-updating lists, and Standard, Strict and Maximum modes (global and per site; sign-in and UPI/payment pages are left alone). Optional SponsorBlock (off by default). Honest limits: server-side ad insertion (stitched ads) cannot be blocked by any URL filter, and sites with anti-adblock walls may still show a notice.
- **Screen sharing:** through MackDex when it is installed, signed with the same key and enabled, otherwise through Android's own capture prompt.
- **Privacy:** nothing is sent to the developer. See [PRIVACY.md](PRIVACY.md).
- **Material You Start Page (optional):** a vendored, modified copy of [MaterialYouNewTab](https://github.com/prem-k-r/MaterialYouNewTab) by prem-k-r (GPL-3.0), with its weather, location, proxy, stock-photo and web-font requests removed so it runs fully offline. Credit and licence text are in [NOTICE](NOTICE).
- **Licences and credits:** [LICENSE](LICENSE) (GPL-3) and [NOTICE](NOTICE).

Build: `tools/build-rust.sh` once for the shields library, then `./gradlew assembleRelease` (a `keystore.properties` of your own is
needed to sign). More in [HANDOFF.md](HANDOFF.md); the contract with MackDex is in [docs/BROWSER_IPC.md](docs/BROWSER_IPC.md) and
[docs/MACKDEX_CONTRACT.md](docs/MACKDEX_CONTRACT.md).
