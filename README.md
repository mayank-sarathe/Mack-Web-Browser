# MackDex Browser

Standalone Android browser (`io.github.mackdex.browser`, GPL-3), the companion of
[MackDex](https://github.com/mayank-sarathe/MackDex) and the home of its **Work Mode**: a desktop-class browser with a tab strip,
tab groups, split view, vertical tabs, separate profiles, built-in ad and tracker blocking, userscripts, developer tools and
opt-in screen sharing. It follows MackDex's desktop layout (macOS, Windows 11, Windows 10, ChromeOS) when launched from it, and
has its own phone layout in portrait.

- **Engine:** the system Android WebView (no engine fork), so it is limited by what the installed WebView supports.
- **Shields:** [adblock-rust](https://github.com/brave/adblock-rust) 0.14.0 (MPL-2.0) with EasyList and EasyPrivacy, Standard and Strict modes.
- **Screen sharing:** through MackDex when it is installed, signed with the same key and enabled, otherwise through Android's own capture prompt.
- **Privacy:** nothing is sent to the developer. See [PRIVACY.md](PRIVACY.md).
- **Licences and credits:** [LICENSE](LICENSE) (GPL-3) and [NOTICE](NOTICE).

Build: `tools/build-rust.sh` once for the shields library, then `./gradlew assembleRelease` (a `keystore.properties` of your own is
needed to sign). More in [HANDOFF.md](HANDOFF.md); the contract with MackDex is in [docs/BROWSER_IPC.md](docs/BROWSER_IPC.md) and
[docs/MACKDEX_CONTRACT.md](docs/MACKDEX_CONTRACT.md).
