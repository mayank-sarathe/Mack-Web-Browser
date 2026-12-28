# Mack Web Browser – Privacy Policy

_Last updated: 2026-12-28_

Mack Web Browser is a free, open-source (GPL-3) Android browser. The developer
does not operate any server for it, does not receive your browsing data, and does
not sell or share your data. The app does send **anonymous usage counts** to
GitHub, on by default, which you can switch off: see below. One optional
feature, translating pages, uses a closed-source Google library that reports
usage to Google; it is described further down.

## Anonymous usage counts (on by default)

To know roughly how many people use Mack, the app fetches tiny files from one release of a separate public repository, `mayank-sarathe/mack-usage-counters`, tagged
`usage-counters`, and GitHub counts how often each file was downloaded. The developer sees only those totals, and so can everyone else.

- **Choice:** a notice is shown to new and existing users. Nothing is sent until you answer it with "Keep on" or "Turn off" (or use the
  switch). Later: Settings → Privacy & Shields → "Send anonymous usage counts". "See exactly what is sent" lists the requests, those
  waiting and the last ten.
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

## What stays on your device

Browsing history, bookmarks, tabs, downloads, site permissions, settings,
profiles and cookies are stored only on your device, inside the app's private
storage. None of it is uploaded to the developer; the optional Google Drive syncs described below send some of it to your own Drive.
If you choose "Always allow HTTP" for a site on the warning page, that site's host name is kept with the profile's site settings, on
your device. "Continue once" is kept in memory for that tab only. Over plain HTTP, others on the network can read or change what you
send and receive.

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

## Removing what is stored

- **Forget this site** (Site settings) deletes, for one site and its subdomains, the cookies, site storage and cache of the current
  profile (its private tabs included), and that site's history, saved site choices and open tabs. Bookmarks, downloads, saved pages and the small
  site icons Mack has saved stay. Private tabs that are locked at that moment are not closed. A name and password typed into a site's
  sign-in box (HTTP sign-in) may stay in memory until Mack closes: Android WebView offers no way to remove it for one site.
- **Clear when Mack closes** (off by default, chosen per profile) deletes history, open tabs, or both. It runs when Mack is closed
  and again at its next start, because Android can end an app without telling it. It does not sign you out of websites.

Neither sends anything anywhere.

## Speed features that touch the network

- **Early connections (preconnect):** only when you act. Focusing the address bar on the Start Page opens a connection to your
  default search engine's address; pressing a Start Page shortcut or a bookmark opens one to that site's address, a moment before the
  page loads. Nothing is contacted at startup, while idle or in the background, and typed text is never used for it.
- **Data Saver / Fast Browse (off by default):** when you turn it on in Settings, page loads carry a `Save-Data: on` request header
  and pages are asked to lazy-load images and not autoplay video. No request is blocked and nothing is sent anywhere new.
- **Filter-list updates (on by default, Wi-Fi/unmetered only, can be turned off in Settings → Privacy & Shields):** the app downloads public ad-blocking
  lists over HTTPS from `easylist.to`, `ublockorigin.github.io` and `filters.adtidy.org`, and in Maximum mode also from `raw.githubusercontent.com`
  (HaGeZi). Each request is a plain GET that carries no cookies, no account and no identifier; the user agent is the generic `MackWebBrowser-FilterUpdate`.
  The servers see your IP address like any download. "Check for filter updates now" does the same on any network.
- **Cookie-banner lists (only while cookie-banner hiding is on: by default in Strict and Maximum):** two more lists, the EasyList Cookie List
  and uBlock's cookie notices, download from `ublockorigin.github.io` under the same conditions; switching hiding on fetches them at once
  on an unmetered network. Hiding happens on your device: Mack reads the class and id names of the page to match the lists and sends them
  nowhere. On sites the uBlock cookie list names, Mack also presses a button in the banner, so **the site receives that answer** and may
  store it in a cookie. The list usually picks "reject"; Mack does not check each rule, and only skips buttons that read as a plain
  "accept" in a few common languages. Switching "Hide cookie banners" off stops both.
- **The developer's project list (rides with the filter-list updates):** the Start Page and About & Support show a short list of the
  developer's other projects ("More from Dynamic Mack"). A copy ships inside the app. About once a day, under the same conditions as the
  filter lists (HTTPS, Wi-Fi/unmetered only, only while "Auto-update filter lists" is on), the app downloads one small public file,
  `docs/projects.json` of this project, from `raw.githubusercontent.com`. It is the same kind of plain GET: no cookies, no account, no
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
such update. The passphrase is never stored or uploaded; the device keeps the key made from it, encrypted by the Android Keystore.
A forgotten passphrase cannot be recovered. **Turn off** deletes this device's file, **Remove** another device's file (it returns if
sync is still on there) and **Delete all** every file of this feature. Signing the profile out turns the feature off on this device
but leaves its last upload in Drive.

## Screen sharing (optional, asked every time)

A website can ask to share your screen (for example in a meeting). The browser shows its own consent dialog first. Then
Android shows its own screen-capture prompt, which you must accept. You choose one app or the entire screen; the entire screen includes notifications. Frames go only to the page you
allowed, for as long as you share; they are not stored and not sent to the developer.

## Reader view and read aloud

The reader view runs Mozilla Readability, bundled in the app, inside the page you are on. It sends nothing anywhere itself; pictures in
the article are loaded from the site as before. When you press **Listen**, Mack hands the article's text, also from a private tab, to
your device's text-to-speech app, and picks only a voice that app reports as working without a network. What that speech app does with
the text is governed by its own privacy policy.

## Translating pages (optional, Google ML Kit)

**Translate with Google** uses Google's ML Kit Translation and Language Identification libraries. They are closed source. Translation and
language identification happen on your device: the text of the page and the translation are not sent to Google or anyone else. The libraries
do not start until you first agree to use the feature, and it is not available in private tabs.

**What ML Kit sends to Google.** According to Google's [ML Kit data disclosure](https://developers.google.com/ml-kit/android-data-disclosure)
(last modified May 14, 2025; read 2026-12-28), which covers the latest version of each library:

- device information (manufacturer, model, OS version and build) and the available machine-learning hardware accelerators;
- application information (Mack's package name and version);
- per-installation identifiers that Google says are not intended to uniquely identify you or your device (for the "thin" kind of ML Kit
  library, which Mack does not use, also a device identifier);
- performance metrics such as latency, API configuration, input and output size, feature version, event types (such as initialisation,
  model download, detection) and error codes;
- the languages identified in pages, and the source and destination languages you translate between;
- for translation, remote-configuration diagnostics through Firebase Remote Config and Firebase installations. Google's
  [Firebase disclosure](https://firebase.google.com/docs/android/play-data-disclosure) lists for Remote Config: country code, language code,
  time zone, platform and OS version, Firebase app ID, package name and SDK version. The library's requests also identify the app by
  package name and signing-certificate fingerprint.

Google says this is used for diagnostics and usage analytics, is encrypted in transit (HTTPS) and is not transferred to third parties.
**There is no switch that turns this reporting off.** Google sees your IP address with these requests. Google's handling of the data is
governed by the [Google Privacy Policy](https://policies.google.com/privacy) and the [ML Kit terms](https://developers.google.com/ml-kit/terms).

**Hosts contacted** (found in the library code; Google can redirect to other servers of its own):

- `dl.google.com` and `redirector.gvt1.com` (which forwards to `*.gvt1.com`): language models, about 30 MB each, only after you press
  **Download**, on Wi-Fi unless you allow mobile data;
- `firebaselogging.googleapis.com`: the usage reports above;
- `firebaseinstallations.googleapis.com` and `firebaseremoteconfig.googleapis.com`: the installation identifier and remote configuration.

**Stopping it.** Settings → Privacy & Shields → Translate pages → **Turn translation off** deletes the downloaded models and takes your
agreement back. The library stays loaded until Mack is closed, and reports it has already queued may still be sent. If you never use the
feature, the library is never started.

**Kept on your device:** your agreement, the language you translate into, the Wi-Fi choice, the models, and the sites you chose never to
translate (with the profile's site settings).

THIS SERVICE MAY CONTAIN TRANSLATIONS POWERED BY GOOGLE. GOOGLE DISCLAIMS ALL WARRANTIES RELATED TO THE TRANSLATIONS, EXPRESS OR IMPLIED,
INCLUDING ANY WARRANTIES OF ACCURACY, RELIABILITY, AND ANY IMPLIED WARRANTIES OF MERCHANTABILITY, FITNESS FOR A PARTICULAR PURPOSE AND
NONINFRINGEMENT.
## Sound in the background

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

**Scan a QR code** uses the camera only while the scanner is on screen, and reads the picture on your device. No picture is saved or
sent. What the code says is shown to you first; a web address is loaded only if you press **Open**, and **Copy** puts the text on the
clipboard.

## Voice search
Voice search is off until you switch it on in Settings, and is not offered in private tabs. Tapping the mic opens your device's own
speech screen. Your voice is handled by your device's speech service, usually Google's, which may send audio to its servers under its
own privacy policy. Mack receives only the text, and opens it as a web address or searches it with your chosen search engine, so it is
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
