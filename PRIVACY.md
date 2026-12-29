# Mack Web Browser – Privacy Policy

_Last updated: 2026-12-29_

Mack Web Browser is a free, open-source (GPL-3) Android browser. The developer
does not operate any server for it, does not receive your browsing data, and does
not sell or share your data. The app does send **anonymous usage counts** to
GitHub, on by default, which you can switch off: see below.

## Anonymous usage counts (on by default)

To know roughly how many people use Mack, the app fetches tiny files from one release of a separate public repository, `mayank-sarathe/mack-usage-counters`, tagged
`usage-counters`, and GitHub counts how often each file was downloaded. The developer sees only those totals, and so can everyone else.

- **Choice:** counting is on by default and there is no pop-up. A new install counts and sends nothing until the setup guide is
  finished or skipped. The guide's last page has the switch "Send anonymous usage counts"; skipping the guide leaves it on. Later:
  Settings → Privacy & Shields. If you turned it off before, it stays off. "See exactly what is sent" (in both places) lists the
  requests, those waiting and the last ten.
- **What each request is:** a plain HTTPS GET of `https://github.com/mayank-sarathe/mack-usage-counters/releases/download/usage-counters/NAME.txt`,
  which GitHub redirects to a host under `githubusercontent.com` (`release-assets.githubusercontent.com` at the time of writing). No body,
  no cookies, no token, no id; the user agent is `MackWebBrowser-UsageCount`.
- **The names:** on a day you use Mack, `daily`, the Mack version, the Android version group (11-12, 13-14, 15 and up) and `phone` or
  `tablet`; with the first of a week, `weekly` and five settings (desktop layout, default Shields level, whether private tabs have a lock,
  whether Drive sync has been used, SponsorBlock on or off); with the first of a month, `monthly`; the very first time, `first`
  (which also counts existing users once).
- **Never sent:** addresses, searches, page titles, account details, device model, language, or anything from private tabs or guest
  sessions.
- **Timing:** each name is its own request, after a random delay of up to six hours, tried once with a five-second timeout. One that is
  more than three days late is dropped.
- **What GitHub learns:** your IP address and the time of each request, like any download, so GitHub could tell that requests from one
  address belong together. What GitHub keeps is governed by the
  [GitHub Privacy Statement](https://docs.github.com/en/site-policy/privacy-policies/github-general-privacy-statement).
- **Accuracy:** anyone can fetch these files as often as they like, so the totals can be inflated; they are estimates.
- **On your device:** the switch, the day of the last count, the requests waiting and the last ten sent.

## New version check (on by default)

Mack is installed from GitHub releases, so it tells you when a newer version is out.

- **What is requested, from whom:** a plain HTTPS GET of
  `https://api.github.com/repos/mayank-sarathe/Mack-Web-Browser/releases/latest`, the public page of this project's latest release on
  GitHub. No body, no cookies, no token, no id and nothing about you, your device or your version; the user agent is
  `MackWebBrowser-UpdateCheck`. GitHub sees your IP address and the time, like any download; the developer receives nothing.
- **How often:** at most once a day, only while you are using Mack in a normal tab: not in the background, not before the setup guide is
  finished or skipped, not in a Guest session or while a private tab is in front. A failed attempt is not repeated that day. **Check now**
  (Settings → About) asks whenever you tap it.
- **What you see:** one quiet "Mack X is available" message for each new version. **View** opens the release page on GitHub in a tab.
  Mack downloads and installs nothing by itself.
- **Turning it off:** Settings → About → **Check for new versions**. Off: no automatic request is made.
- **On your device:** the switch, the time of the last attempt and of the last answer, the latest version seen and the last one you were
  told about.

## What stays on your device

Browsing history, bookmarks, tabs, downloads, site permissions, settings,
profiles and cookies are stored only on your device, inside the app's private
storage. None of it is uploaded to the developer; the optional Google Drive syncs described below send some of it to your own Drive.
If you choose "Always allow HTTP" for a site on the warning page, that site's host name is kept with the profile's site settings, on
your device. "Continue once" is kept in memory for that tab only. Over plain HTTP, others on the network can read or change what you
send and receive.

**Back history of open tabs.** So that Back still works after Mack is closed or Android ends it, Mack keeps, for each open normal tab,
the web engine's record of the pages the tab can go Back and Forward to (their addresses, and what the engine stores with them, which can
include titles, scroll position and text typed into a form) in the app's private storage. Mack does not encrypt it; it is left out of
backups and is never sent anywhere. Nothing of this is written for private or Guest tabs. It is deleted when you close the tab, clear
a profile's data or delete the profile, or when "Clear when Mack closes" removes history or open tabs. Deleting from history deletes it
too: clearing all of history or a time range removes it for every tab of that profile, and removing one entry, or using Forget this
site, removes it for the tabs that lead to that address or site. Undo brings back the history entry, not a tab's Back history.

**Saved tab groups.** When you close a tab group, or close the last tab in it, Mack keeps the group on your device with the addresses
and titles of its pages, so that you can open it again. Private tabs are never written. A saved group stays until you delete it, like a
bookmark: clearing browsing history does not remove it. Using Forget this site takes that site's pages out of it. "Clear when
Mack closes", when set to remove open tabs, removes saved groups too, and so does deleting the profile.

**Private tabs.** With "Lock private tabs" on, private tabs can be kept on your device. Mack encrypts its list of those tabs with a key held
by Android. Cookies and site data of websites you signed in to are not encrypted by Mack; Android's app storage protects them. You choose
whether, when Mack closes, private tabs stay signed in, sign out or are deleted. The passcode is stored only as a salted hash, and
fingerprint or face matching is done by Android: Mack never receives your biometric data.
A call or screen share in a private tab keeps running while the tabs are locked, including a call inside a frame from another site that you
allowed to use the camera or microphone. Its notification names no site, and it, like the lock screen,
can end the call or share without the passcode.

A Shields mode or cookie-banner switch you change for a site in a private tab is kept in memory only, until Mack closes or you change
profile, and normal tabs do not see it. Turning one up can still make Mack fetch the public filter lists it then needs.

**Userscripts.** Scripts you add, their libraries and what they store are kept on your device. A script runs inside the pages it matches, so
it can read and change them and send what it reads elsewhere: add only scripts you trust. None runs in a private tab unless you switch that
on for that script; what it stores from a private tab is kept in memory only and is gone when that tab is closed, and it cannot use the
clipboard there. A script can make requests of its own as part of the page, to any address the page may contact. Beyond that, Mack makes
requests for userscripts only here:
- installing from a `.user.js` link, and "Check for updates" (only when you tap it), download the script from its address;
- a script's `@require` libraries are downloaded from the addresses it names, shown on the review screen, at install and update;
- a script you approved for `GM_xmlhttpRequest` can contact the hosts listed on its review screen (and their subdomains) while it runs,
  with whatever data the script sends.

These requests are https only, carry no cookies, are refused for local network addresses, and use the generic user agent
`MackWebBrowser-Userscript`. The servers see your IP address. The developer receives nothing.

**Saved pages.** "Save page for offline" writes a copy of the page as you see it, which can include what the site shows only to you when you
are signed in, to the app's private storage, with its address, title and date. Mack does not encrypt these copies; Android's app storage
protects them. They are not synced or sent anywhere, and viewing one loads nothing from the network. Nothing can be saved from private or
guest tabs. Delete a copy at `mack://saved`; deleting a profile or clearing its data deletes its copies. Forget this site, Clear when
Mack closes and Clear browsing data keep them.

**PDFs.** When a page links to a PDF, Mack fetches it from that address (with the site's cookies, the browser's user agent and, as
referrer, only the PDF's own site) to show it, unless you turn off **Open PDFs in Mack**. No other server is involved. A normal tab's
PDF is written to the app's cache and deleted as soon as it is open, so it is gone when the tab closes; a private or guest tab's is
held in memory only. It is not added to Downloads or history unless you press **Download**; like any tab's, its address is kept with
your open tabs. The file is drawn in an isolated process that has no permissions and no network access.

**Fingerprinting protection (off by default).** While on, a script inside each protected page slightly changes what the page reads
from canvas and audio and rounds down the processor-core and memory values. The noise comes from a random number that is kept in
memory only and is different after Mack restarts. Your switches are kept with the profile's settings on your device; a switch changed
in a private tab is kept in memory only. It sends nothing anywhere and does not stop a site from identifying you by other means.

## Cookies, screenshots and the keyboard

Mack blocks third-party cookies by default, in normal and private tabs: a site shown inside another site's page cannot use its
cookies. Sign-in pages of Google, Microsoft, Apple, Meet and Teams keep them unless you turn off **Allow sign-in & SSO cookies**.
You can allow them for one site in the Shields card, turn Shields off for that site, or turn the blocking off in Settings → Privacy &
Shields. Strict and Maximum Shields block them even with that setting turned off. A site you allow from a private tab is remembered in
memory only.

**Block screenshots in private tabs** (on by default) keeps a private tab that is in front out of screenshots, screen recordings and
the Recents picture; a screen share you start from Mack still shows it. In private and Guest tabs Mack also asks the keyboard not to
learn what you type into pages and into Find in page; the keyboard may ignore that.

Mack opts out of Android System WebView's upload of diagnostic data to Google.

## Proxy (off by default)

If you set a proxy (Settings → Privacy & Shields → Proxy), pages and Mack's own requests go to it, for every profile and for private
tabs, except for the hosts you list and your device itself. Whoever runs the proxy sees your IP address and the hosts you connect to,
and over plain HTTP everything sent and received. If the proxy cannot be reached, loads fail instead of going direct. It is not a
VPN: other apps are not affected, calls and screen sharing inside a page (WebRTC) can still reveal your real address, and Google
sign-in, voice search and Safe Browsing checks are done by Google and Android services outside the proxy. With an HTTPS proxy, Mack
stops its own requests (downloads, update and filter checks, usage counts, icons, search suggestions, translation models and sync).
While any proxy is on, userscripts cannot make requests of their own or be installed. The proxy's address is kept on your device.

**Use Orbot (Tor network)**, in the same place, saves Orbot on your device (SOCKS5, 127.0.0.1:9050) as the proxy and opens Orbot, a
separate app that Mack does not include, download or install; you start Tor there. Pages do not load while Orbot is off. It hides your
IP address from sites, but this is not Tor Browser: sites can still fingerprint this browser, calls inside a page (WebRTC) can still
reveal your real address, and names a page asks the browser to look up in advance may be looked up outside Tor.

## Crash log (on your device only)

When Mack's own code fails, it writes a short note to the app's private storage: the time, the Mack and Android versions, whether it
was the main or a background thread, and the names of the error types and code locations (class, method, file and line). It **never**
records an error's message, and so no web addresses, page text, searches, account details or tokens. When the process that draws
web pages crashes and Mack keeps running, one line is added with the time and the Mack and web engine versions; nothing about the
page, and nothing at all for a private tab. At most 10 entries and 64 KB are
kept, the oldest dropped first. **Nothing is ever sent by itself.** About & Support → Contact → **Crash log** shows the entries, together
with up to 3 of the latest times Android says it ended Mack because it stopped responding, crashed in native code or needed the memory
(Android's own record, of which Mack shows only the reason and the time). Closing an app that was only waiting in the background to free
memory is ordinary and is not listed. **Share** hands the text you can see under **View**, with your Android
version, device model and web engine, to the app you pick. **Report on GitHub**, after asking, opens a new issue on Mack's public
GitHub page with that same text filled in: the page address carries it to GitHub as soon as the page opens, and it is published only
if you sign in there and press Submit. **Delete** removes it. A crash of a website's page process is not
recorded.

## Removing what is stored

- **Forget this site** (Site settings) deletes, for one site and its subdomains, the cookies, site storage and cache of the current
  profile (its private tabs included), and that site's history, saved site choices, saved site icon and open tabs, and the Back history
  of any tab that had been to it. Bookmarks, downloads and saved pages stay, and so does the icon of a site you bookmarked, pinned to a
  Start Page or still have in another profile. Private tabs that are locked at that moment are not closed. A name and password typed
  into a site's sign-in box (HTTP sign-in) may stay in memory until Mack closes: Android WebView offers no way to remove it for one
  site.
- **Clear when Mack closes** (off by default, chosen per profile) deletes history, open tabs, or cookies and site data, whichever you choose. It runs when Mack is closed
  and again at its next start, because Android can end an app without telling it. Clearing history also deletes the saved icons of the sites in it. Only the cookies choice signs you out of websites; it does not remove bookmarks, downloads or saved pages.

Neither sends anything anywhere.

## The address bar panel

Tapping the address bar shows the current page, your bookmarked or often visited sites, and a row for a copied link. Mack reads
the clipboard only when you tap that row, never just because the bar was focused, and keeps nothing from it. In private tabs the sites
come from bookmarks only, and history is not read. All of this stays on your device.

## Search suggestions (off by default)

Nothing you type is sent for suggestions unless you turn on **Search suggestions** (Settings → Search).

- **While on:** what you have typed so far, as you type, in the address bar or the Material Mack Start Page's search box, is sent over
  HTTPS to your default search engine: `search.brave.com`, `duckduckgo.com`, `suggestqueries.google.com` (Google), `api.bing.com` or
  `ac.ecosia.org`. That can include an address you type without `https://`. Startpage and engines you add yourself give no suggestions,
  so nothing is sent to them.
- **Never from** private tabs or Guest sessions.
- **With the request:** no cookies, and the user agent `MackWebBrowser`. The engine sees your IP address, and its own privacy policy
  applies. The developer receives nothing.

## Safe Browsing (Google, on)

Mack has Android System WebView's Safe Browsing switched on for pages, and has no switch to turn it off. It uses Google's Safe Browsing
service to check the addresses that pages load for known malware and phishing, and shows a warning page instead of a dangerous one. The
check is made by the WebView and Google's services on your device, not by Mack: what is sent to Google is theirs to decide and is
governed by the [Google Privacy Policy](https://policies.google.com/privacy). Mack and its developer receive nothing from it, and a
proxy set in Mack does not cover these checks.

## Speed features that touch the network

- **Early connections (preconnect):** only when you act. Focusing the address bar on the Start Page opens a connection to your
  default search engine's address; pressing a Start Page shortcut or a bookmark opens one to that site's address, a moment before the
  page loads. Nothing is contacted at startup, while idle or in the background, and typed text is never used for it.
- **Site icons:** to show the small icon next to a bookmark, shortcut, favourite, history entry or search engine you added, Mack fetches
  it from that site itself over HTTPS (its front page, to find the icon link, then the icon file that page names, which the site may keep
  on another server, or `/favicon.ico`). This happens when the
  list is shown, so the site can be contacted without you opening it. When the site gives no icon, Mack by default asks DuckDuckGo's icon
  service, `icons.duckduckgo.com`, **with only the site's host name** (for example `example.com`), never for local or numeric addresses.
  So DuckDuckGo can see some of the host names in your bookmarks and history, and your IP address. These requests carry no cookies and no
  identifier; the user agent is the generic `MackWebBrowser/1.0`. Turn **Icon service fallback** off (Settings → Privacy & Shields) and
  only the sites themselves are contacted. Icons are kept in the app's private storage; one that was not found is not asked for again for a day.
- **Data Saver / Fast Browse (off by default):** when you turn it on in Settings, page loads carry a `Save-Data: on` request header
  and pages are asked to lazy-load images and not autoplay video. No request is blocked and nothing is sent anywhere new.
- **Filter-list updates (on by default, Wi-Fi/unmetered only, can be turned off in Settings → Privacy & Shields):** the app downloads public ad-blocking
  lists over HTTPS from `easylist.to`, `ublockorigin.github.io` and `filters.adtidy.org`, and in Maximum mode also from `raw.githubusercontent.com`
  (HaGeZi). Each request is a plain GET that carries no cookies, no account and no identifier; the user agent is the generic `MackWebBrowser-FilterUpdate`.
  The servers see your IP address like any download. "Check for filter updates now" does the same on any network.
- **Cookie-banner lists (only while cookie-banner hiding is on: by default in Strict and Maximum):** two more lists, the EasyList Cookie List
  and uBlock's cookie notices, download from `ublockorigin.github.io` under the same conditions; switching hiding on fetches them at once
  on an unmetered network. Hiding happens on your device: Mack reads the class and id names of the page to match the lists and sends them
  nowhere. Where the uBlock cookie list or DuckDuckGo's autoconsent rules (both run on your device; the rules ship with Mack) know a
  banner, Mack also presses its buttons, so **the site receives that answer** and may store it in a cookie. autoconsent is set to refuse;
  the uBlock list usually picks "reject". Mack does not check each rule, and only skips uBlock buttons that read as a plain "accept" in a
  few common languages. Switching "Hide cookie banners" off stops all of it.
- **The developer's project list (rides with the filter-list updates):** the Start Page and About & Support show a short list of the
  developer's other projects ("More from Dynamic Mack"). A copy ships inside the app. About once a day, under the same conditions as the
  filter lists (HTTPS, Wi-Fi/unmetered only, only while "Auto-update filter lists" is on), the app downloads a small public file,
  `docs/projects.json` of this project, and its signature, from `raw.githubusercontent.com` (only a build that carries the developer's
  public signing key does; without it nothing is downloaded). It is the same kind of plain GET: no cookies, no account, no
  identifier, the generic `MackWebBrowser-FilterUpdate` user agent. GitHub sees your IP address like any download; the developer receives
  nothing and cannot tell who fetched it. The file is treated as plain text, and links in it are only accepted when they point at the
  developer's own GitHub account. If you hide the section (Customize → "Projects card" / "Projects button"), the file is not downloaded at all.
- **SponsorBlock (off by default; nothing is sent while it is off):** when you turn it on, watching a YouTube video sends the first 4 hex characters of the
  SHA-256 of the video id to `sponsor.ajay.app` (never the id, your account or the page address), and the app picks the matching video locally.
- **Shield filter cache:** the compiled ad-blocking engine is stored in the app's private storage so it starts faster.

## Site sign-in prompts
When a site asks for a name and password through the browser itself (HTTP Basic or Digest, common on home routers), what you type is
sent to that site. On a plain `http://` page it travels without encryption, and the prompt says so. Mack does not write it to storage;
the web engine may keep it in memory, to avoid asking again, until Mack's process ends.

## Signing in with Google (optional)

If you choose to sign in with Google, the app asks Google for the basic
`openid`, `email` and `profile` scopes only. It receives your name, email
address and profile picture. These are stored locally on your device to show
your name and avatar in the browser and in your local profile. They are not sent
to the developer or to any third party.

You can sign out at any time from the profile card; this removes the stored
name, email and picture from the device. You can also revoke the app's access
in your Google Account under Security → Third-party access.

Use of information received from Google APIs adheres to the
[Google API Services User Data Policy](https://developers.google.com/terms/api-services-user-data-policy),
including the Limited Use requirements.

## Syncing with Google Drive (optional, off until you press it)

If you press **Sync now** (Settings → Profiles) on a profile signed in with Google, the app asks Google for the `drive.appdata`
permission. It uses it to keep two small files in the app's private `appDataFolder` in **your own** Google Drive, so your other
devices running this app can merge them: `mackdex-sync-v1.json` holds your bookmarks and New Tab shortcuts (titles and addresses) as
a flat list of at most 300 bookmarks, which older versions can read; `mack-sync-v2.json` holds all of them plus your bookmark folder
names and which folder each bookmark is in. That folder is hidden from your
normal Drive view, only this app can read it, and the app cannot see any other file in your Drive. Nothing is sent to the developer or
any third party. This bookmark sync never includes passwords, history, cookies or downloads. You can revoke the permission in your Google Account
(Security → Third-party access), which also lets you delete the app's hidden Drive data.

## Tabs on your other devices (optional, off until you set it up)

If you press **Set up** under **Tabs on your other devices** (Settings → Profiles) on a profile signed in with Google, you choose a
passphrase, and Mack keeps more files in the same hidden `appDataFolder` of your own Google Drive, reached at `www.googleapis.com`
with the same `drive.appdata` permission: `mack-key.json` (a random salt and a value that checks your passphrase) and one
`mack-dev-<random id>.json` per device. Each device file is encrypted on the device (AES-256-GCM, key from your passphrase with
PBKDF2-HMAC-SHA256) and holds: the name you gave the device (at first its model name), the titles and addresses of its open tabs,
tabs you sent from it to another device (dropped after 7 days), and, **only if you switch Include history on**, the titles, addresses
and times of its last 500 history entries. Addresses are kept whole, including anything a site puts after the `?`; a user name or
password written before the host name is removed. **Never included:** private tabs, guest sessions, saved passwords and cookies.
Google can see the files' names, sizes and times, not what is in them. Nothing is sent to the developer.

The files are updated when you open or leave Mack and when you send a tab; clearing history or closing tabs reaches Drive at the next
such update. If that upload does not get through (no network, or Android ended Mack), the file stays on your device, encrypted exactly
as it would be in Drive, and Android runs it again when there is a network: at most five tries within a day, waiting longer each time,
and none after Google refuses the sign-in or asks for your permission. It is removed once sent, or when you turn sync off. Deleting
history or using **Forget this site** takes the same entries out of it (and, except when clearing by time, the matching tabs); if that
would leave an empty history you did not ask for, the waiting file is discarded instead. The passphrase is never stored or uploaded; the device keeps the key made from it, encrypted by the Android Keystore.
A forgotten passphrase cannot be recovered. **Turn off** deletes this device's file, **Remove** another device's file (it returns if
sync is still on there) and **Delete all** every file of this feature. Signing the profile out turns the feature off on this device
but leaves its last upload in Drive.

## Screen sharing (optional, asked every time)

A website can ask to share your screen (for example in a meeting), only from the tab you are looking at and right after you
press something on it. The browser shows its own consent dialog first. Then
Android shows its own screen-capture prompt, which you must accept. You choose one app or the entire screen; the entire screen includes notifications. Frames go only to the page you
allowed, for as long as you share; they are not stored and not sent to the developer.

## Reader view and read aloud

The reader view runs Mozilla Readability, bundled in the app, inside the page you are on. It sends nothing anywhere itself; pictures in
the article are loaded from the site as before. When you press **Listen**, Mack hands the article's text, also from a private tab, to
your device's text-to-speech app, and picks only a voice that app reports as working without a network. What that speech app does with
the text is governed by its own privacy policy.

## Translating pages

**Translate page** translates on your device with Bergamot, the open-source translator Firefox uses. The text of the page and the
translation are not sent to anyone, and the translator has no network access. It is not available in private tabs.

- **Language models** are downloaded only after you press **Download**, which shows the size first, on Wi-Fi unless you allow mobile data.
  The only host is `firefox-settings-attachments.cdn.mozilla.net` (Mozilla). The request is a plain HTTPS GET of the model file, with the user
  agent `Mack`, no cookies and no identifier; Mozilla sees your IP address and which language model was fetched, governed by the
  [Mozilla Privacy Policy](https://www.mozilla.org/privacy/). Each file is checked against a SHA-256 built into the app.
- **Page language:** taken from what the page declares; if it declares none, Android's on-device text classifier guesses it from the
  page's text, and if that cannot tell, you are asked.
- **The offer to translate:** when a page in a normal tab has finished loading, Mack reads the language the page says it is in, and
  nothing else, to offer a translation. Nothing is downloaded unless you accept, and you can turn the offer off.
- **Kept on your device:** the language you translate into, the Wi-Fi choice, whether to offer, the languages never to offer, the
  models (delete them in Settings → Privacy & Shields → Translate pages) and the sites you chose never to translate (with the
  profile's site settings).

## Sound in the background

To show which tab is playing, and to pause it from the notification, a script in each embedded frame of a page tells Mack only that
something in it is audible. It reads nothing from the page and nothing is stored.

Read aloud, and with **Play in background** on (off by default) the sound of the tab in front, go on after you leave Mack. A media
notification, which Android can also show on the lock screen and pass to connected devices such as a watch or car, then carries the
page's title. For a private tab it says only "Reading aloud" or "Playing audio", and locking the private tabs ends it. Mack stores
and sends nothing for this.

## Sharing into Mack, Home screen shortcuts and QR codes
Text another app shares with Mack, or that you pick **Search with Mack** on, is used only to open it: a web address is loaded, and
anything else is sent to your chosen search engine as a search. It opens in a normal tab, so it is kept in history like any page.
**Add to Home screen** gives your launcher the page's name, address and icon; that shortcut stays until you remove it, also after you
clear browsing data. It is not offered for private or guest tabs. **Show QR for this page** builds the code on your device; **Copy
link** in that window puts the address on the clipboard.

**Uploading from the camera.** When a page asks for a file you can take a photo or record a video. The file is kept in Mack's cache
only while its tab is open, and is deleted when the tab's page is closed or when you clear data. The same goes for a picture you share.

**Scan a QR code** uses the camera only while the scanner is on screen, and reads the picture on your device. No picture is saved or
sent. What the code says is shown to you first; a web address is loaded only if you press **Open**, and **Copy** puts the text on the
clipboard.

## Voice search
The address bar has a mic unless you switch voice search off in Settings; private tabs never have it. Nothing listens until you tap it. The first tap asks for the microphone. If you
allow it, Mack shows its own listening card, which listens through your device's speech service only while the card is open. If you refuse,
your device's own speech screen is used instead. Your voice is handled by your device's speech service, usually Google's, which may send audio to its servers under its
own privacy policy. Mack receives only the text and the loudness of your voice, records nothing, and opens the text as a web address or searches it with your chosen search engine, so it is
kept in history like any page.

## Privacy stats on the Start Page
The Start Page shows how many trackers and ads Shields blocked, with an estimate of the data and time saved. These counters are kept per profile in the browser's private storage on your device. They are never sent anywhere, and clearing the profile's data resets them.

## Material Mack Start Page (optional)
The optional Material Mack Start Page runs entirely from files bundled in the app. Its original weather, location lookup, proxy, stock
wallpaper and Google Fonts requests were removed, so it contacts no server of its own (`api.weatherapi.com`, `ipinfo.io`,
`mynt-proxy.rhythmcorehq.com`, `picsum.photos` and `fonts.googleapis.com` are never called). Its Shields counters, the To-Do list,
wallpaper and settings stay in the page's local storage on your device. The **MDX IPC** / **Local** chip is a local check of whether the
MackDex app on the same device answers; it sends nothing over the network.

## Websites you visit

Websites you open can set their own cookies and see your IP address, like in any
browser. Their handling of your data is governed by their own policies.

## Contact

Questions: open an issue at
<https://github.com/mayank-sarathe/Mack-Web-Browser/issues>.

## Changes

Changes to this policy are published in this file in the project repository.
