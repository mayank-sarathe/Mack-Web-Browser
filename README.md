<p align="center">
  <img src="ui/src/main/res/drawable-nodpi/brand_logo.png" alt="Mack Web Browser" width="120">
</p>

<h1 align="center">Mack Web Browser</h1>

<p align="center">
  <b>A desktop-class browser for Android phones and tablets.</b><br>
  <b>Share your screen in any web meeting, with no app to install.</b> Fast multi-connection downloads. Ads blocked, YouTube ads included.<br>
  No account, no server of its own. Your browsing stays on your device; anonymous usage counts can be switched off.
</p>

<p align="center">
  <a href="#about-the-developer"><img src="docs/author.jpg" width="22" height="22" alt="" align="center"></a>
  Created, designed and built by <a href="https://github.com/mayank-sarathe"><b>Mayank Sarathe</b></a> <i>(Dynamic_Mack)</i> · <a href="https://github.com/mayank-sarathe">GitHub</a> · <a href="https://www.instagram.com/dynamic_mack">Instagram</a> · <a href="https://www.linkedin.com/in/mayank-sarathe">LinkedIn</a>
</p>

<p align="center">
  <a href="https://github.com/mayank-sarathe"><img src="https://img.shields.io/static/v1?style=for-the-badge&label=GITHUB&message=FOLLOW&color=24292f&logo=github&logoColor=white" alt="Mayank Sarathe on GitHub"></a>
  <a href="https://github.com/mayank-sarathe/Mack-Web-Browser/releases/latest"><img src="https://img.shields.io/github/v/release/mayank-sarathe/Mack-Web-Browser?style=for-the-badge&label=LATEST&color=24292f&logo=github&logoColor=white" alt="Latest release"></a>
  <a href="LICENSE"><img src="https://img.shields.io/static/v1?style=for-the-badge&label=LICENSE&message=GPL-3.0&color=2ea44f" alt="GPL-3.0"></a>
  <img src="https://img.shields.io/static/v1?style=for-the-badge&label=ANDROID&message=11%2B&color=3DDC84&logo=android&logoColor=white" alt="Android 11 or newer">
  <a href="https://discord.gg/8YBNjNqHh2"><img src="https://img.shields.io/static/v1?style=for-the-badge&label=DISCORD&message=JOIN&color=5865F2&logo=discord&logoColor=white" alt="Join the Dynamic Mack Discord"></a>
  <a href="https://www.instagram.com/dynamic_mack"><img src="https://img.shields.io/static/v1?style=for-the-badge&label=INSTAGRAM&message=FOLLOW&color=E4405F&logo=instagram&logoColor=white" alt="Follow on Instagram"></a>
  <a href="#support-mack"><img src="https://img.shields.io/static/v1?style=for-the-badge&label=SUPPORT&message=MACK&color=FF3B30&logo=githubsponsors&logoColor=white" alt="Support Mack"></a>
  <a href="https://github.com/sponsors/mayank-sarathe"><img src="https://img.shields.io/static/v1?style=for-the-badge&label=SPONSOR&message=ON+GITHUB&color=EA4AAA&logo=githubsponsors&logoColor=white" alt="Sponsor on GitHub"></a>
  <a href="https://razorpay.me/@imayanksarathe"><img src="https://img.shields.io/static/v1?style=for-the-badge&label=DONATE&message=UPI+%2F+CARD&color=0C7AE2&logo=razorpay&logoColor=white" alt="Donate by UPI or card with Razorpay"></a>
</p>

<p align="center">
  <a href="https://github.com/mayank-sarathe/Mack-Web-Browser/releases/latest">Download</a> ·
  <a href="#about-the-developer">About</a> ·
  <a href="#support-mack">Support</a> ·
  <a href="#why-mack">Why Mack</a> ·
  <a href="#what-makes-mack-different">What is different</a> ·
  <a href="#what-you-get">Features</a> ·
  <a href="#screenshots">Screenshots</a> ·
  <a href="#install">Install</a> ·
  <a href="#works-with-mackdex">MackDex</a> ·
  <a href="#build-from-source">Build</a> ·
  <a href="PRIVACY.md">Privacy</a> ·
  <a href="HANDOFF.md">Developer notes</a>
</p>

<p align="center">
  <picture>
    <source media="(max-width: 600px)" srcset="docs/screenshots/2026-12/phone-classic.webp">
    <img src="docs/screenshots/2026-12/classic-landscape.webp" alt="Mack's Start Page: logo, clock, search, meeting apps and four cards" width="100%">
  </picture>
</p>

<p align="center"><sub>© 2026 Mayank Sarathe (Dynamic_Mack) · free and open source under the GPL-3.0 · no account, no developer server</sub></p>

---

<p align="center"><img src="docs/readme/sec_why.webp" alt="A desktop browser for Android." width="100%"></p>

## Why Mack

Most Android browsers are phone browsers stretched onto a bigger screen. Mack is built the other way round: it starts from the desktop browser you would use on a laptop and then adds a proper phone layout for portrait.

- You get a **tab strip, bookmarks bar, sidebar, split view, vertical tabs and developer tools** on a tablet or on a phone connected to a monitor.
- Ads and trackers are blocked by a real filter engine, not a list of a few hundred domains.
- Your data is yours. The developer runs no server for Mack and receives none of your browsing. Anonymous usage counts are on by default and can be switched off. See [PRIVACY.md](PRIVACY.md).
- It is free and open source (GPL-3.0).

Mack is the companion of [MackDex](https://github.com/mayank-sarathe/MackDex), the app that turns an Android phone or tablet into a desktop. They work well together, but Mack is a full browser on its own and does not need MackDex.

> **Honest note.** Mack shows web pages with Android's own System WebView. It is not Chrome or Firefox and has no engine of its own, so what a page can do depends on the WebView installed on your device. That also means no browser extensions, no Chrome sync, and no passkeys or Credential Manager sign-in. The [limits section](#honest-limits) lists everything that is known not to work.

---

<p align="center"><img src="docs/readme/sec_about.webp" alt="Who made Mack." width="100%"></p>

## About the developer

<table>
<tr>
<td width="110" valign="top"><img src="docs/author.jpg" width="96" height="96" alt="Mayank Sarathe"></td>
<td valign="top">

### 👋 Made by [**Mayank Sarathe**](https://github.com/mayank-sarathe) · *Dynamic_Mack*

Mack Web Browser and its companion [MackDex](https://github.com/mayank-sarathe/MackDex) are designed, written, tested and released by **Mayank Sarathe**, an independent Android developer who wanted a real desktop browser, and a real desktop, on the tablet and phone he already owns.

[GitHub](https://github.com/mayank-sarathe) · [Instagram @dynamic_mack](https://www.instagram.com/dynamic_mack) · [LinkedIn](https://www.linkedin.com/in/mayank-sarathe) · [Discord](https://discord.gg/8YBNjNqHh2)

</td>
</tr>
</table>

### More from Dynamic Mack

- **[Mack Web Browser](https://github.com/mayank-sarathe/Mack-Web-Browser)**: this browser.
- **[MackDex](https://github.com/mayank-sarathe/MackDex)**: turns an Android phone or tablet into a desktop computer.
- **[Vantage](https://github.com/mayank-sarathe/vantage-monitor)** (vantage-monitor): see and control everything running on your Linux machine.
- **[VisionPath](https://github.com/mayank-sarathe/VisionPath-Showcase)**: a prototype smart white cane that senses at head, knee and ground level.

If you use Mack in a video, a post or a project, a mention of **Mayank Sarathe (Dynamic_Mack)** and a link back to this page is the credit that helps most.

<p align="center"><img src="docs/readme/sec_support.webp" alt="One developer, one browser." width="100%"></p>

## Support Mack

Mack is free, open source, has no ads and needs no account. There is no company behind it and no tracking of what you browse; it sends anonymous usage counts, on by default, which you [can switch off](PRIVACY.md#anonymous-usage-counts-on-by-default). It is built and maintained by **one person**, and it only keeps growing if people use it, share it and back it. If Mack makes your phone or tablet better, here is how you can help:

- ⭐ **Star the project** on [GitHub](https://github.com/mayank-sarathe/Mack-Web-Browser). It is the simplest way for others to find it.
- 💬 **Join the Dynamic Mack Discord** and say hello: [discord.gg/8YBNjNqHh2](https://discord.gg/8YBNjNqHh2).
- 📣 **Tell a friend**, post your setup, or show Mack on a monitor. Screenshots are very welcome.
- 🧪 **Test it on your device** (any brand) and report what works and what does not. That helps more than you would think.
- 🔔 **Follow** [Instagram](https://www.instagram.com/dynamic_mack) and [LinkedIn](https://www.linkedin.com/in/mayank-sarathe) for releases and progress.
- **Donate.** [Sponsor me on GitHub](https://github.com/sponsors/mayank-sarathe), once or monthly, or [donate in India with Razorpay](https://razorpay.me/@imayanksarathe) by UPI or card. It is always optional and never unlocks anything. The Sponsor button inside Mack (About & Support) is in the source now and appears in the next release.

---

<p align="center"><img src="docs/readme/sec_different.webp" alt="Share. Download. Block." width="100%"></p>

## What makes Mack different

Three things are the reason Mack exists. Everything else is a good browser around them.

### 1. Screen sharing in the browser, with no app to install

Open **Google Meet, Zoom, Teams, Jitsi or any web meeting** in Mack, press **Share screen**, and your Android screen goes into the call. Android's WebView has no screen sharing of its own, so Mack adds the standard `getDisplayMedia` call to every page. The meeting site just sees a browser that can share a screen, so the other people join and watch the way they would with any desktop browser.

- **No meeting app.** You do not need the Meet, Zoom or Teams app on your phone. Use the web version in Mack.
- **Nothing to set up on the other side.** Everyone else joins from their own browser as usual. They see a normal shared-screen tile.
- **You stay in control.** Nothing is captured until you tap **Share screen** in a consent dialog, and the page's own stop button ends it.
- **Two ways to capture.** With [MackDex](#works-with-mackdex) installed, its helper streams the screen to the page. Without it, Mack uses Android's own screen-capture prompt. Both paths were tested on a real tablet.
- **Looks like a desktop browser.** Turn on the desktop-site switch and sites treat Mack like a laptop browser.

> **Honest note.** The share itself (both capture paths, start, stop and the page's own stop) is tested. Joining a live Meet or Zoom call end to end inside Mack has not been confirmed yet, so treat that as in testing and tell us how it goes on [Discord](https://discord.gg/8YBNjNqHh2). See [Honest limits](#honest-limits).

### 2. Fast downloads (Turbo)

Mack splits a download into several connections at once, so a file from a server that limits each connection arrives much sooner.

- Choose **1×, 4×, Auto 8× or 16×**. On a test server that capped each connection, a 100 MiB file took 210 s on 1×, 53 s on 4×, 27 s on 8× and 15 s on 16×. Real speed depends on your network and the server.
- Pause, resume and cancel from an Edge-style flyout with `38% done · 62% left · 1.8 MB/s · 5 s left` on every row.
- Pick the folder, rename the file and see its size before it starts.

### 3. Ad blocking, YouTube included

- **YouTube video ads.** On YouTube in Mack, the video ads that play before your video are removed, so it plays straight through. Tested live: with Shields off a 30-second skippable ad played first; in Standard, Strict and Maximum there was none. The sponsored card on the home feed is hidden too, and Shorts showed no ad cards in Standard.
- **Everywhere else.** Brave's open-source filter engine with EasyList, EasyPrivacy and uBlock filters, plus uBlock Origin scriptlets that run before the page's own scripts. [adblock-tester.com](https://adblock-tester.com) gives **100 / 100**.
- **Optional SponsorBlock** skips the sponsor reads inside videos, with an Undo. It is off by default.
- No account and nothing sent to us. YouTube changes often, so a rare ad may slip through until the filter lists update.

---

<p align="center"><img src="docs/readme/sec_features.webp" alt="Everything a real browser needs." width="100%"></p>

## What you get

### Two layouts, one engine

| | Desktop layout | Phone layout |
|---|---|---|
| **When** | Landscape, a mouse or keyboard, or when launched from MackDex | Portrait touch |
| **Chrome** | Tab strip, toolbar, bookmarks bar, sidebar, split view | Pill address bar at the top or bottom, five-button bottom bar (Home, Bookmarks, Search, Tabs, Menu) |
| **Tabs** | Strip with groups, pinning and hairline dividers | Two-column card switcher with swipe-to-close and Undo |
| **Menus** | Dropdown menu | Bottom sheet |

The layout is automatic. The button at the top right of the toolbar switches by hand and locks the orientation, even with Auto-rotate off. Long-press it to return to automatic. Both layouts share the same tabs, profiles, Shields and settings.

When Mack is launched from MackDex it follows MackDex's desktop style: macOS, Windows 11, Windows 10 or ChromeOS.

### Shields: ad and tracker blocking

- Powered by Brave's open-source [adblock-rust](https://github.com/brave/adblock-rust) engine with EasyList, EasyPrivacy and uBlock filters. Lists update by themselves on Wi-Fi.
- uBlock Origin scriptlets and `$redirect` resources are injected before page scripts run, so cosmetic filters and anti-adblock scripts are handled early.
- Three modes, set globally or per site: **Standard**, **Strict** and **Maximum**. Sign-in and UPI or payment pages are left alone so they keep working.
- **Cookie-banner hiding** with the EasyList Cookie List and uBlock cookie notices. It hides banners, and presses their own buttons to refuse them where DuckDuckGo's autoconsent rules or uBlock's cookie list know the banner. Mack does not check each of those rules; it leaves alone buttons that read as a plain "accept" in a few common languages. Off in Standard, on in Strict and Maximum, with a switch for all sites (Settings) and one per site (Shields popup). What you flip for a site in a private tab, this switch or the Shields mode, is kept in memory only. The two lists are downloaded, not bundled, so nothing is hidden until they have arrived on Wi-Fi or through **Check for filter updates now**.
- A Shields badge and popup on every page shows what was blocked, with an **Advanced options** section.
- A **Shields history** page (`mack://shields`) with today, 7-day and all-time counts, estimated data and time saved, and your top blocked sites.
- Sends a **Global Privacy Control** signal (`Sec-GPC: 1`) on page loads. A switch in Settings → Privacy & Shields (off by default) adds it to every request where the WebView supports that.
- **Fingerprinting protection, partial and off by default.** Adds small noise to what sites read back from canvas and audio and rounds down two device values, differently for each site and each run. A switch for all sites (Settings) and one per site (Shields popup; memory only in private tabs). Never on sign-in, payment and meeting sites.
- **HTTPS first.** When a site cannot be opened over HTTPS, including one typed as a bare host name, a warning page offers **Go back**, **Continue once** (that host, in that tab) or **Always allow HTTP** on it (saved per profile; not offered in private tabs).
- Optional **SponsorBlock** for YouTube (off by default).
- Tested with [adblock-tester.com](https://adblock-tester.com): **100 / 100** on the 2.0.3 release build.

### Fast downloads

- The Turbo downloader described above: **1×, 4×, Auto 8× or 16×**.
- A single **Choose where to download** step: file size, rename, a folder row, and "Don't show again".
- An Edge-style flyout under the toolbar button. Each row shows its stage, for example `38% done · 62% left · 1.8 MB/s · 5 s left`, with Pause, Resume, Cancel, Open and Show in folder.
- A live progress ring on the toolbar button, a green check when done, and a count badge when several downloads run at once.
- `Clear finished` and `Clear all`, each with an option to delete the saved files too.

### Two Start Pages

Pick one from **Customize** on the page itself, or under **Settings, Appearance & Layout**.

- **Classic.** Wallpaper first: the Mack logo and a clock, one search box, a sideways row of Favorites or Meetings, and four cards (**Shields, Turbo downloads, To-Do, Screen sharing**). Turn a card off and it moves into a slim status line. Scroll down for **More from Dynamic Mack**.
- **Material Mack.** A softer page with a large clock, Shields, Turbo and screen sharing cards, search and a meetings dock. It is a modified copy of [MaterialYouNewTab](https://github.com/prem-k-r/MaterialYouNewTab) with its weather, location and web-font requests removed so it runs fully offline.

Both pages share one To-Do list, have a button for Google apps, and have a search button that changes as you type: **Join** for a meeting link, **Open** for an address, **Search** for anything else.

**Classic adapts to the screen**

| Screen | Layout |
|---|---|
| Tablet on its side | One centred column, or **Two columns** if you choose it |
| Tablet upright | A large clock above everything else |
| Phone | The same large clock, with cards two by two |

**Make it yours:** choose the wallpaper, what sits at the top (logo, clock, both or neither) and a **clock style**: digital, bold, analog, or analog with numbers.

### To-Do with reminders

- Add a task from the card or the panel, with an optional date and time.
- The most urgent task shows on the card.
- Android notifies you at the deadline, even with Mack closed. No server is involved.
- For delivery on the exact minute, allow **Alarms & reminders** when Mack asks; otherwise it can be a few minutes late. A **Force stop** cancels reminders until you open Mack again.

### Built for developers

- **Developer tools** (`Ctrl+Shift+I`): Elements, Console, Network with request detail, Sources, a Lighthouse audit, responsive mode, box-model inspector, and location override.
- **Task manager** (`Shift+Esc`).
- **Userscripts** you add yourself: paste one, or tap a link to a `.user.js` file and read the review screen (where it runs, what it can do) before installing. `@match`, `@include`, `@exclude` and `@run-at` are followed, up to 1 MB a script. Patterns for any site skip the sign-in and payment sites Mack knows. A script runs in private tabs (Guest included) only if you switch that on for it.
  - Provided: `GM_addStyle`, `GM_info`, `GM_getValue` / `GM_setValue` / `GM_deleteValue` / `GM_listValues`, `GM_setClipboard` (not from private tabs), `GM_openInTab`, `GM_xmlhttpRequest` (only to the `@connect` hosts you approved: https, no cookies, no local network, text answers up to 2 MB) and `@require` (pinned by SHA-256 at install). Not provided: the promise-style `GM.*` forms and other `GM_*` calls.
  - "Check for updates" runs only when you tap it; an update that adds sites or powers is reviewed again.
  - Limit: scripts share the page's own JavaScript world, so this is weaker than a browser extension. A page can watch or change what a script does there, and can make it run again with its `GM_` powers. Scripts saved before this version keep running without any `GM_` power until you add them again.
- **Copy coordinates** (`Ctrl+Shift+L`) for any point on a map or page.
- Desktop-site switch and Print / Save as PDF.

### Everyday browsing

- Tab groups you can switch between ('All tabs' or one group, remembered per profile), with named colour chips in the tab strip that fold their tabs (drag a chip to move the whole group); a closed group waits on the bookmarks bar until you reopen it. Also pinned tabs, **tabs on top or in a side panel** (left or right; expanded, compact or auto-hide), **split view** (`Ctrl+\`), private tabs and a tab switcher with thumbnails.
- **Locked private tabs.** A passcode, with fingerprint or face if you like. Leaving Mack hides them; you choose whether they stay signed in, sign out or are deleted when Mack closes. They are set up and managed inside the Private tabs view. A call or screen share keeps running while locked; **End call** and **Stop sharing** on the lock screen and the notification end it without the passcode. Swiping Mack away from Recents ends a screen share.
- **Accessibility and languages.** English and Hindi (follows your phone, or choose one for Mack under Settings, Appearance & Layout; on Android 13 and newer also in Android's app settings). Screen reader names and states, 48 dp touch targets, readable contrast and right-to-left layout. Changing the font size or language keeps your tabs and typed text.
- **Separate profiles** with their own cookies and sessions.
- Optional **Google sign-in** and **Drive bookmark sync** (you build it with your own OAuth client, see [Build from source](#build-from-source)).
- **Tabs on your other devices** (off until set up in Settings → Profiles; needs the Google sign-in above): see the other devices' open tabs under **Devices** in the sidebar, **Send to your devices** from a page's menu, and optionally their history. Files are encrypted with a passphrase before they go to your own Drive; a forgotten passphrase cannot be recovered, and a sent tab arrives when the other device next opens Mack (it waits 7 days). Private and guest tabs are never included.
- **From other apps:** share a link or text into Mack, pick **Search with Mack** on selected text, or use it for web search. It always opens in a normal tab.
- **Show QR for this page**, and **Add to Home screen** for a page (not offered for private or guest tabs).
- **Tap the address bar** to share, copy or edit the page's address, open a link you copied (read only when you tap to show it) and reach your bookmarked and often visited sites. Private tabs show bookmarks only.
- **Upload from the camera**: a file field offers Take photo, Record video or Choose file.
- **Long-press** a link or picture to share it or download it.
- **History**: up to 20,000 pages per profile, searchable; remove one entry (with undo), clear the last hour or everything, and reopen recently closed tabs.
- **Third-party cookies are blocked** (sign-in sites keep them), with a per-site switch in the Shields card. Private tabs can block screenshots, and a **proxy** can be set under Settings → Privacy & Shields.
- **Up to 100 tabs**: tabs you have not used go to sleep to save memory and load again when you open them. Back, the scroll position and what you typed into forms come back after Android closes Mack.
- **Force zoom** (Settings, Appearance) lets you pinch on pages that block it.
- **From the home screen**: a search widget, and shortcuts on the app icon for a new tab, a private tab, search and the QR scanner.
- **Crash log** (About & Support, Contact): kept on your device; you choose whether to share it.
- **Scan a QR code** from the address bar, before you type. The camera is on only while the scanner is open; you see what was read, with the site's name in bold, and nothing opens until you press **Open**. A UPI payment code shows the UPI ID it pays and offers **Open in payment app**; Mack pays nothing itself. Codes drawn light on dark are read too.
- **Voice search**: tap the mic in the address bar and say an address or a search; the words show as you speak and it opens about a second after you stop. Not in private tabs; you can switch it off under Settings, Search. Your device's speech service turns your voice into text.
- A smart address bar that searches your history and bookmarks, a bookmarks bar and a bookmarks sidebar.
- **PDFs open in Mack.** A PDF a page links to is shown in a tab, with scrolling, zoom and a **Download** button, drawn by Android's own PDF renderer in an isolated process. On Android 12 and newer you can also **find text**, select and copy it and follow links (Android 12 to 14 may need the latest Google Play system update). A file the site sends to be saved, one over 100 MB or 5,000 pages, a password-protected or damaged one and any fetch that fails go to the download prompt as before. Forms in a PDF cannot be filled in. Switch: Settings → Downloads → **Open PDFs in Mack** (on).
- **Reader view** (menu → More tools, or the **Reader** tile on a phone), using Mozilla Readability, with three page colours and a font size. **Listen** reads the article aloud with a voice from your device that works offline, and stops when you leave the page. It goes on after you leave Mack, with a media notification to pause or stop it.
- **Play in background** (Settings, off by default): sound from the tab in front goes on after you leave Mack, one tab at a time, and is let go 10 minutes after a pause. A playing video also floats in picture-in-picture when you leave Mack, portrait or landscape like the video, showing only the video with back, play/pause and forward buttons; closing the window stops it. The media notification has 10 seconds back and forward and previous and next video; what previous and next can do depends on the site. A locked private tab stops; a private tab's notification shows no title.
- **Translate page** (menu → More tools, or the menu sheet on a phone): translates the text of the page you are on, on your device, with Bergamot, the open-source translator Firefox uses; **Original** shows it as it was. A language model is downloaded from Mozilla once for each direction (about 15 to 40 MB, the size is shown first), on Wi-Fi unless you allow mobile data, and deletable in Settings → Privacy & Shields → Translate pages. Languages other than English go through English. Mack offers to translate a page in another language; you can refuse for a language or a site, or turn the offer off. You can switch translation off per site. Not in private tabs.
- **Bookmark folders**: up to 2000 bookmarks in 200 folders, eight levels deep. HTML import and export keep the folders (the file's bookmarks bar folder becomes Mack's top level). Devices still on 2.0.10 keep syncing the flat list: they show no folders and at most 300 bookmarks, newest first.
- **Save page for offline** (menu): up to 100 pages per profile, listed at `mack://saved`, read with no connection. A saved copy shows its date, runs no scripts and loads nothing from the network. Not offered in private or guest tabs.
- Screenshots, full-screen video, picture-in-picture, find in page, zoom, history, site settings and a Clear browsing data dialog.
- **Site sign-in** (HTTP Basic and Digest, as on home routers): a name and password prompt for the tab in front, three tries per page load. Mack does not save the password.
- **Forget this site** (in Site settings): deletes one site's cookies, storage and cache in the current profile, with its history, saved site choices and tabs. A name and password typed into the site's sign-in prompt may be remembered until Mack closes. Needs a recent Android System WebView.
- **Clear when Mack closes** (Settings → Reset & Clear data, off by default, per profile): history, open tabs, and cookies with site data (which signs you out of sites). Android ending Mack in the background counts as closing it.
- Clear security hints: a (i) icon with **Not secure** on plain HTTP, a full warning page for bad certificates, and a note when a site uses a protocol WebView blocks.
- Internal pages: `mack://settings`, `mack://history`, `mack://downloads`, `mack://saved`, `mack://shields` and `mack://about`. The older `mackdex://` addresses still work as aliases.

<details>
<summary><b>Keyboard shortcuts</b></summary>

| Shortcut | Action |
|---|---|
| `Ctrl+T` / `Ctrl+W` | New tab / close tab |
| `Ctrl+Shift+N` | New private tab |
| `Ctrl+Tab` | Next tab |
| `Ctrl+Shift+A` | Tab switcher |
| `Ctrl+L` | Address bar |
| `Ctrl+F` | Find in page |
| `Ctrl+D` | Bookmark this page |
| `Ctrl+B` | Sidebar |
| `Ctrl+\` | Split view |
| `Ctrl+Shift+,` | Tabs on top or on the side |
| `Ctrl+Alt+B` | Side tab panel: expanded or compact |
| `F6` | Move between address bar, tabs and page |
| `Ctrl+Plus` / `Ctrl+Minus` / `Ctrl+0` | Zoom |
| `Ctrl+P` | Print / Save as PDF |
| `Ctrl+Shift+S` | Screenshot |
| `Ctrl+Alt+P` | Picture-in-picture |
| `Ctrl+Shift+I` | Developer tools |
| `Shift+Esc` | Task manager |
| `Ctrl+K` | Shields for this site |
| `Ctrl+,` | Settings |
| `Alt+Left` / `Alt+Right` | Back / forward |
| `Alt+Home` | Home |
| `F5` or `Ctrl+R` | Reload |
| `Esc` | Close a panel or leave full screen |

The full list is in the app: menu, **Help & shortcuts**.

</details>

---

<p align="center"><img src="docs/readme/sec_screens.webp" alt="Mack on a real tablet." width="100%"></p>

## Screenshots

### Tablet, landscape

<table>
<tr>
<td width="50%"><img src="docs/screenshots/2026-12/classic-two-columns.webp" alt="Classic in two columns" width="100%"><br><sub><b>Two columns.</b> A big clock and search on one side, apps and cards on the other.</sub></td>
<td width="50%"><img src="docs/screenshots/2026-12/classic-analog-clock.webp" alt="Classic with an analog clock" width="100%"><br><sub><b>Analog clock.</b> One of four clock styles.</sub></td>
</tr>
<tr>
<td width="50%"><img src="docs/screenshots/2026-12/material-mack-landscape.webp" alt="Material Mack Start Page" width="100%"><br><sub><b>Material Mack.</b> Clock, cards, search and the meetings dock.</sub></td>
<td width="50%"><img src="docs/screenshots/2026-12/customize.webp" alt="The Customize panel" width="100%"><br><sub><b>Customize.</b> Wallpaper, top of the page, clock style and layout.</sub></td>
</tr>
</table>

### Tablet, portrait, and phone

<table>
<tr>
<td width="25%" valign="top"><img src="docs/screenshots/2026-12/classic-portrait.webp" alt="Classic on an upright tablet" width="100%"><br><sub><b>Tablet upright.</b></sub></td>
<td width="25%" valign="top"><img src="docs/screenshots/2026-12/material-mack-portrait.webp" alt="Material Mack on an upright tablet" width="100%"><br><sub><b>Material Mack upright.</b></sub></td>
<td width="25%" valign="top"><img src="docs/screenshots/2026-12/phone-classic.webp" alt="Classic on a phone" width="100%"><br><sub><b>Phone.</b></sub></td>
<td width="25%" valign="top"><img src="docs/screenshots/2026-12/phone-customize.webp" alt="Customize on a phone" width="100%"><br><sub><b>Phone, Customize.</b></sub></td>
</tr>
</table>

<sub>Landscape pictures are from a Redmi Pad Pro. Portrait and phone pictures are the same app on an Android 14 emulator.</sub>

### Browser tools

<table>
<tr>
<td width="50%"><img src="docs/screenshots/v202-shields-history.png" alt="Shields history page" width="100%"><br><sub><b>Shields history.</b> Today, 7 days and all-time, estimated savings, and top blocked sites.</sub></td>
<td width="50%"><img src="docs/screenshots/v201-shields-popup-collapsed-dark.png" alt="Shields popup on a news site" width="100%"><br><sub><b>Shields popup.</b> What was blocked on this page, with a per-site switch.</sub></td>
</tr>
<tr>
<td width="50%"><img src="docs/screenshots/v131-edge-downloads-flyout-desktop-dark.png" alt="Downloads flyout with live progress" width="100%"><br><sub><b>Downloads flyout.</b> Live stages, speed and time left.</sub></td>
<td width="50%"><img src="docs/screenshots/devtools.png" alt="Developer tools console" width="100%"><br><sub><b>Developer tools.</b> Console, Network and Inspect docked under the page.</sub></td>
</tr>
</table>

More pictures are in [docs/screenshots](docs/screenshots).

---

<p align="center"><img src="docs/readme/sec_install.webp" alt="Ready in about a minute." width="100%"></p>

## Install

You need a device with **Android 11 (API 30) or newer** and a recent **Android System WebView** (it updates through the Play Store).

1. Open the [latest release](https://github.com/mayank-sarathe/Mack-Web-Browser/releases/latest) and download the APK, `Mack-Web-Browser-vX.Y.Z.apk`.
2. Open it from your browser's download list. If your browser warns that the file might be harmful, choose **Download anyway**. If Android asks, allow installs from that browser.
3. Open **Mack**. Pick a Start Page under **Settings, Appearance & Layout** if you want to change it.

Each release page shows the APK's size and SHA-256 so you can check the file. For example, v2.0.25 is `21,126,952` bytes with SHA-256 `f79782ebbb150798111645d694d70bff57cf671b166ba52b6efce5d0e29e4cde`.

**Updating.** Versions 2.0.0 and newer share the package id `io.github.mackweb.browser` and the same signing key, so a new APK installs over the old one and keeps your tabs, bookmarks and settings. Releases after 2.0.11 tell you once when a newer one is out ([how](PRIVACY.md#new-version-check-on-by-default)); installing it is still up to you. Version 1.x used a different package id (`io.github.mackdex.browser`) and installs next to Mack 2.x as a separate app. Export your bookmarks from 1.x before you remove it.

**Permissions.** The setup guide's last page has a switch for location and, on Android 13 and later, one for notifications, both on; when you press **Start browsing**, Android asks for the ones left on. Skipping the guide asks nothing. Camera and microphone are not asked at setup. Mack asks for camera, microphone and (if not already granted) location when a site asks and you allow it (both camera and microphone stay denied to sites until then), and for the camera when you first use its QR scanner. Voice search asks for the microphone on its first use; if you refuse, it uses your device's own speech screen instead. To-Do deadline reminders are local notifications; Android asks to show them at setup, or the first time you set a deadline, and they can be turned off in Settings. On Android 12 and later a reminder may arrive a few minutes late unless you allow "Alarms & reminders" for Mack; the To-Do panel offers that, and nothing asks at startup.

---

<p align="center"><img src="docs/readme/sec_mackdex.webp" alt="Better together." width="100%"></p>

## Works with MackDex

[MackDex](https://github.com/mayank-sarathe/MackDex) is an Android app that gives a phone or tablet a macOS, Windows 11, Windows 10 or ChromeOS desktop. Together they make a small laptop replacement:

- **Same look.** Launched from MackDex, Mack takes on MackDex's layout.
- **Meeting links.** Links opened from MackDex Work Mode land in Mack. Screen sharing does not depend on MackDex: Mack uses Android's own screen capture.
- **A chip on the Start Page.** The **MackDex** chip shows whether MackDex is installed and opens it, or explains how to install it.

The details are in [docs/MACKDEX_CONTRACT.md](docs/MACKDEX_CONTRACT.md).

---

<p align="center"><img src="docs/readme/sec_privacy.webp" alt="Your data stays yours." width="100%"></p>

## Privacy

- No account and no developer server. Your history, bookmarks, tabs, downloads, permissions and cookies stay in the app's private storage.
- **Anonymous usage counts, on by default.** Mack fetches a few tiny files from a release of the public `mack-usage-counters` repository and GitHub counts the downloads: that Mack was used, its version, your Android version group, phone or tablet, and five settings. No id, no addresses or searches, nothing from private tabs or guest sessions. It is on by default, with no pop-up. A new install counts nothing until the setup guide is finished or skipped. The switch is on the guide's last page and in Settings → Privacy & Shields, next to **See exactly what is sent**. If you turned it off before, it stays off. GitHub sees your IP address, the totals are public, and anyone can inflate them.
- **New version check, on by default.** At most once a day while you use it, Mack asks GitHub for this project's latest release and tells you once about a newer one. Nothing about you is sent, and nothing is downloaded or installed. Switch: Settings → About ([details](PRIVACY.md#new-version-check-on-by-default)).
- **Translate page** works on your device; only the language models come from Mozilla, when you agree ([details](PRIVACY.md#translating-pages)).
- Apart from the usage counts and the version check, the only things Mack fetches by itself are the public filter lists and, with them, one small public file listing the developer's other projects (over HTTPS, no cookies or identifiers, Wi-Fi only, and you can turn it off) and, if you switch on SponsorBlock, a short hash prefix of the YouTube video id. Lists of bookmarks, shortcuts and history also load each site's icon from that site, or, when it has none, by sending only its host name to DuckDuckGo's icon service (you can turn that off; [details](PRIVACY.md#speed-features-that-touch-the-network)). If you signed in with Google and set up Drive sync or tabs on your other devices, those also sync by themselves, with your own Google Drive.
- Early connections (preconnect) happen only when you act, never at startup or in the background.
- With **Lock private tabs** on, private tabs can be kept on your phone. Mack encrypts its list of tabs, but not websites' own data: if you stay signed in, cookies and site data are protected only by Android. The lock hides private tabs inside Mack; it does not hide you from websites or your network.

Read the full policy in [PRIVACY.md](PRIVACY.md).

---

<p align="center"><img src="docs/readme/sec_limits.webp" alt="What does not work yet." width="100%"></p>

## Honest limits

Mack tells you what it cannot do instead of hiding it.

- **WebView, not Chrome.** No extensions, no Chrome sync, no passkeys or Credential Manager. Widevine DRM video is not verified.
- **`X-Requested-With`.** WebView adds a header with the app's id to requests. Newer WebViews let apps turn it off and Mack does; versions that do not offer the switch (WebView 159 included) still send it.
- **Global Privacy Control** is sent on page loads (the main request), not on every sub-request.
- **Fingerprinting.** The protection is partial: fonts, WebGL parameters and pixel reads, screen size, web workers and the TLS connection are not covered, a page may reach unprotected functions through an empty frame it creates, or tell that protection is on, and Mack does not make you look like any other browser. Not yet checked on a phone.
- **Ads.** YouTube ad blocking was checked on YouTube's desktop site for ads that play before a video; ads in the middle of a video, on other sites' players, and YouTube's future changes are not guaranteed. Server-side ad insertion (stitched video ads) cannot be blocked by a URL filter, and some sites with anti-adblock walls may still show a notice.
- **Cookie banners.** Some are only hidden, not answered: such a site may keep asking, stay dimmed or refuse to scroll until you answer. Buttons are pressed only where DuckDuckGo's autoconsent rules or uBlock's cookie list know the banner, and never inside frames. Mack does not check each rule. Turn the switch off for that site. Banners drawn inside closed shadow DOM or added long after the page finished can be missed.
- **Google Meet.** Meet asks for Chrome's on-device speech recognition, which WebView does not have. Mack removes the speech API on `meet.google.com` only so the tab does not crash. Joining a live call with microphone, camera and screen share inside Mack has not been tested end to end. If a tab ever stops, you get a **This page stopped unexpectedly** page with **Reload** and, on Meet, **Open in another app**.
- **Translation.** Only what is on the page when you ask: text that appears later, images, frames from other sites and closed or open shadow DOM stay as they are (**Options → Translate again** picks up new text). Very long pages are translated up to about 120,000 characters. Machine translation makes mistakes, more of them between two languages that are not English.
- **PDF viewer.** Text search and selection stay within what the PDF holds as text, so a scanned page has none. PDFs behind a form submission, `blob:` and `data:` PDFs are downloaded instead, and a screen reader hears only the page number.
- **Proxy.** HTTP, HTTPS and SOCKS5 proxies without a password. It is not a VPN: other apps are not affected, and calls inside a page (WebRTC) can still show your real address. Only an HTTP proxy has been tried on a device.
- **Not built yet:** a download-link sniffer, Android TV support and automated UI tests.
- **Tested on** a Redmi Pad Pro 5G (Android 16, HyperOS 3) and at mocked phone sizes. A real phone, 1080p screens and other brands are not verified. If you try it, please tell us on [Discord](https://discord.gg/8YBNjNqHh2) or in an [issue](https://github.com/mayank-sarathe/Mack-Web-Browser/issues/new).

---

## Build from source

You need JDK 17, the Android SDK (platform 36), the Android NDK and a Rust toolchain.

```
# once: build the Rust shields library
tools/build-rust.sh

# debug build
./gradlew assembleDebug

# run the tests
./gradlew testDebugUnitTest testReleaseUnitTest
(cd shields/rust && cargo test --offline)

# release build (needs your own keystore.properties)
./gradlew assembleRelease
```

- Right after a release build, `tools/keep-release.py` keeps the APK, R8's `mapping.txt`, the unstripped native libraries and `SHA256SUMS` in `~/mack-releases/`, so crash reports of that release can be read. It signs nothing and reads no keys.
- The uBlock and adblock-rust revisions and the hashes of the bundled filter files are recorded in `shields/filter-sources.json`; after changing one of them run `tools/record-filter-sources.py`.
- Copy `keystore.properties.example` to `keystore.properties` and fill in your own signing key to build a release. Without it the release build fails; pass `-Pmack.allowDebugSignedRelease` to build one signed with the debug key.
- Copy `oauth.properties.example` to `oauth.properties` and add the ID of a Web application OAuth client from a Google Cloud project that also has an Android OAuth client for `io.github.mackweb.browser` and your signing key if you want Google sign-in and Drive bookmark sync. Without it the browser builds and runs, and sign-in is unavailable.
- The 2.0.25 release has **2,121** Debug tests, **2,121** Release tests and **14** Rust tests, all passing.

**Project layout**

| Module | What it holds |
|---|---|
| `app` | The Android application, manifest and entry points |
| `engine` | Browser logic that does not touch WebView (tabs, policies, Start Page chips) |
| `engine-webview` | The System WebView implementation of the engine |
| `ui` | Screens, toolbars, menus, DevTools and both Start Pages |
| `shields` | Ad and tracker blocking (Rust over JNI) |
| `screenshare` | Screen sharing, with and without MackDex |
| `userscripts` | The userscript runtime |

**The project list.** The "More from Dynamic Mack" section is drawn from [docs/projects.json](docs/projects.json). To list another public repository of the developer, run `tools/add-project.py https://github.com/mayank-sarathe/<repo>`, sign with `tools/sign-projects.py sign` and commit. Browsers pick the new list up with their next filter-list update, with no app release. The app accepts a downloaded list only with that signature (checked against the public key in `ui/src/main/assets/projects.pub`; while the file holds no key, only the list inside the app is shown), and only plain text and links to `github.com/mayank-sarathe`.

Developer history and decisions are in [HANDOFF.md](HANDOFF.md).

---

## Community and contact

- **Discord:** the Dynamic Mack community, [discord.gg/8YBNjNqHh2](https://discord.gg/8YBNjNqHh2). Help, ideas, testing on other devices and release news.
- **Bugs and ideas:** [open an issue](https://github.com/mayank-sarathe/Mack-Web-Browser/issues/new), or use **About & Support** inside the browser (the red heart in the toolbar).
- **Contributing:** fixes and ideas are welcome. Open an issue first for anything big.
- **Developer:** see [About the developer](#about-the-developer).

---

## Credits and licence

Mack Web Browser is created by **Mayank Sarathe (Dynamic_Mack)** and licensed under the [GNU GPL v3](LICENSE). See [NOTICE](NOTICE) for every credit and licence text. It builds on:

- [ZXing](https://github.com/zxing/zxing) core (Apache-2.0) for QR codes.
- [adblock-rust](https://github.com/brave/adblock-rust) by Brave Software (MPL-2.0) for filtering, with filter lists from EasyList, EasyPrivacy, uBlock Origin and AdGuard.
- [MaterialYouNewTab](https://github.com/prem-k-r/MaterialYouNewTab) by prem-k-r (GPL-3.0) for the Material Mack Start Page.
- [SponsorBlock](https://sponsor.ajay.app) by Ajay Ramachandran for the optional sponsor-skipping data (CC BY-NC-SA 4.0).
- Android System WebView for rendering.
- [Readability](https://github.com/mozilla/readability) by Mozilla (Apache-2.0) for the reader view.
- [Poppins](https://github.com/itfoundry/Poppins) (SIL OFL 1.1) for the Material Mack page and the Classic clock.

The Google product icons in the Apps panels are trademarks of Google LLC, used only to link to those services; they are not covered by the GPL.

Chrome, Google, Meet, macOS, Windows and ChromeOS are trademarks of their owners. Mack Web Browser is not affiliated with or endorsed by Google, Apple, Microsoft or Brave.
