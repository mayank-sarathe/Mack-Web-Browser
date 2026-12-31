package io.github.mackweb.browser.engine

import android.os.Bundle
import android.view.View

/** The seam between browser chrome and the rendering engine. WebView today; GeckoView could slot in later. */
interface BrowserEngine {
    val name: String
    fun createTab(request: TabRequest, listener: TabListener): EngineTab

    /** A tab for [url] that loads nothing until [EngineTab.wake]. An engine that can do so builds no view for it until then. */
    fun createSleepingTab(request: TabRequest, listener: TabListener, url: String, title: String): EngineTab =
        createTab(request, listener).also { it.restoreAsleep(url, title) }

    /** Cookies, site storage, cache and form data of every profile. History and bookmarks are the UI's business. */
    fun clearBrowsingData()

    /** False when the WebView cannot keep separate cookie jars per profile; then extra profiles must not be created. */
    val supportsProfiles: Boolean get() = true

    /** True when this WebView can delete one site's data ([forgetSite]). */
    val canForgetSite: Boolean get() = false

    /** True when the WebView can be put on a proxy ([setProxy]). */
    val canUseProxy: Boolean get() = false

    /** Puts every page request on [proxy], or takes the override away when [on] is false. [on] with no proxy lets nothing out. */
    fun setProxy(on: Boolean, proxy: ProxySettings?) {}

    /**
     * Deletes cache, cookies and storage of the whole site [host] belongs to, in [profile] only. [done] runs on the main thread.
     * Returns the domain being deleted, or null when nothing could be started for that profile (then [done] does not run).
     */
    fun forgetSite(profile: String, host: String, done: () -> Unit): String? = null

    /** Cookie header to send with a download for [url], or null. */
    fun cookiesFor(url: String, profile: String = Profiles.DEFAULT): String?

    /** Chrome DevTools over USB (`chrome://inspect`) for every WebView. Off by default; the user turns it on in Developer tools. */
    var remoteDebugging: Boolean

    /** What this WebView supports for passkeys (WebAuthn), as measured at runtime. Shown in Settings. */
    val webAuthenticationStatus: String get() = "Unknown"

    /**
     * Deletes a named profile's cookies, storage and cache. True when nothing of it is left. False when it is in use: it is emptied
     * as far as possible now and removed at the next start.
     */
    fun deleteProfile(name: String): Boolean

    /** Deletes cookies and site storage of one profile but keeps the profile itself. */
    fun clearProfileData(profile: String) {}

    /** Writes cookies to disk now, for [profile] or (null) every profile. Chromium otherwise flushes on a timer and can lose a fresh sign-in. */
    fun flushCookies(profile: String? = null) {}

    /** True when [profile]'s cookie jar holds any cookie for one of [urls]. */
    fun hasCookies(profile: String, urls: List<String>): Boolean = false

    /** Expires every cookie that [urls] can see in [profile]'s jar only (other profiles and other sites are untouched). */
    fun clearSiteCookies(profile: String, urls: List<String>) {}

    /** Builds one idle spare view for [profile] (never the private profile) so the next new tab opens faster. Optional. */
    fun warmUp(profile: String) {}

    /** Drops the spare view (profile switch, sign-out, guest). */
    fun releaseWarm() {}

    /** Android `onTrimMemory`: free what can be rebuilt. */
    fun onTrimMemory(level: Int) {}

    /** The userscripts tabs run. Set before the first tab; call [refreshPageScripts] when the scripts change. */
    var pageScripts: PageScripts?
        get() = null
        set(_) {}
    /** Installs [pageScripts] again in every tab, for pages loaded from now on. */
    fun refreshPageScripts() {}

    /** Data Saver (Save-Data header, lazy images, no autoplay). Applies to pages loaded afterwards. */
    var dataSaver: Boolean
        get() = false
        set(_) {}

    /**
     * Hidden switch: `Sec-GPC: 1` on every request of a profile, where the WebView can add headers itself. Off, or on an older
     * WebView, it goes only with the page loads Mack starts. Applies to tabs created afterwards.
     */
    var gpcOnAllRequests: Boolean
        get() = false
        set(_) {}
    /** False on a WebView that cannot add headers: [gpcOnAllRequests] then changes nothing. */
    val canAddGpcToAllRequests: Boolean
        get() = false

    /** A viewer for a page saved with [EngineTab.saveArchive], or null when this engine has none. Links tapped in it go to [onLink]. */
    fun createArchiveViewer(onLink: (String) -> Unit): ArchiveViewer? = null

    /** Deletes everything the private profile stored (cookies, storage, cache). Call when the last private tab is gone. */
    fun deletePrivateData(profile: String = Profiles.PRIVATE)
}

/**
 * Shows one saved page file. It is not a tab: scripts are off, the network is cut off, and it can read no other file. Tabs never get
 * file access, so this is the only way a saved page is shown.
 */
interface ArchiveViewer {
    val view: View
    /** [path] is an absolute file path written by [EngineTab.saveArchive]. */
    fun show(path: String)
    fun destroy()
}

/** Rules about creating profiles that depend on what the engine can isolate. */
object ProfilePolicy {
    /** A user-facing reason why a new profile must not be created, or null when it may be. */
    fun createBlockedReason(supportsProfiles: Boolean): String? =
        if (supportsProfiles) null else "This Android WebView cannot keep profiles apart, so extra profiles are off. Update Android System WebView to use them."
}

object Profiles {
    const val DEFAULT = "default"
    /** Incognito: a separate engine profile, deleted when the last private tab closes, and at a start unless a locked private session is kept. */
    const val PRIVATE = "private"
    /** The private profile that goes with a Mack profile's own engine profile, so each keeps its own sign-ins. [PRIVATE] is the Guest's. */
    fun privateFor(engineProfile: String) = "${PRIVATE}_$engineProfile"
    fun isPrivate(profile: String) = profile == PRIVATE || profile.startsWith("${PRIVATE}_")
}

data class TabRequest(
    val profile: String = Profiles.DEFAULT,
    val desktopMode: Boolean = true,
    val zoomPercent: Int = 100,
    val popupsAllowed: Boolean = false,
    /** Blocked until the chrome has judged the page ([AuthCookiePolicy.allowThirdParty]). */
    val blockThirdPartyCookies: Boolean = true,
    val forceZoom: Boolean = false,
) {
    val isPrivate: Boolean get() = Profiles.isPrivate(profile)
}

/**
 * A named channel between page JavaScript and native code (`addWebMessageListener`, never `addJavascriptInterface`).
 * Only pages whose origin matches [allowedOrigins] get the object, and [acceptOrigin] is checked again in native code.
 */
data class PageBridge(
    val name: String,
    val allowedOrigins: Set<String>,
    val documentStartScript: String? = null,
    /** The messages a frame inside the page may send too; a frame gets no reply. By default only the main frame is heard. */
    val acceptFromFrame: (String) -> Boolean = { false },
    val acceptOrigin: (String) -> Boolean = { true },
)

enum class MediaKind { CAMERA, MICROPHONE }

enum class LoadError { NETWORK, TLS, CRASHED }

interface TabListener {
    fun onUrlChanged(tab: EngineTab, url: String)
    fun onTitleChanged(tab: EngineTab, title: String)
    fun onFaviconChanged(tab: EngineTab) {}
    /** A tapped link to a `.user.js` file. True: the browser takes it (to show its review screen) and the page does not navigate. */
    fun onUserscriptLink(tab: EngineTab, url: String): Boolean = false
    /** A userscript of this tab asks to open a tab (`GM_openInTab`) or to copy text (`GM_setClipboard`). */
    fun onScriptOpenTab(tab: EngineTab, url: String, active: Boolean) {}
    fun onScriptCopy(tab: EngineTab, scriptName: String, text: String) {}

    /** Page `console.*` output and uncaught errors (developer tools). [level] is log, info, warn, error or debug. */
    fun onConsoleMessage(tab: EngineTab, level: String, message: String, source: String, line: Int) {}

    /** One request seen by the engine, for the network log. [status] is 0 when the engine does not know it. Runs on a background thread. */
    fun onRequestSeen(tab: EngineTab, method: String, url: String, kind: String, blocked: Boolean, status: Int) {}
    fun onProgressChanged(tab: EngineTab, progress: Int)
    fun onNavigationStateChanged(tab: EngineTab)
    fun onLoadError(tab: EngineTab, failingUrl: String?, error: LoadError)

    /**
     * Android took the memory of the tab's page process back: not a crash. True: the browser takes it quietly, the engine puts the tab
     * to sleep (address and title kept, and the steps of [EngineTab.keepStateForReclaim]) once this returns, and the browser wakes it. False: it is reported as [LoadError.CRASHED].
     */
    fun onRendererReclaimed(tab: EngineTab): Boolean = false

    /**
     * A page's process crashed (not memory taken back), for the crash log. [webViewVersion] is all that is said: which tab or page it
     * was is not passed on, and a private tab does not report at all ([CrashLog.notesPageCrash]). One crash can be told once per tab that shared the process.
     */
    fun onPageCrashed(webViewVersion: String) {}

    /** A page asked for a new window (user gesture only). Return the tab that should host it, or null to refuse. */
    fun onCreateTab(opener: EngineTab): EngineTab?
    fun onCloseRequested(tab: EngineTab)

    /** A new page load began in the main frame (not fired for same-document navigation such as pushState). */
    fun onPageStarted(tab: EngineTab, url: String) {}
    /** False when the user turned "Desktop site" off for this site, so a meeting site keeps the phone user agent after all. */
    fun allowsMeetingDesktop(tab: EngineTab, url: String): Boolean = true

    /** True when this profile chose "Always allow HTTP" for [host]. Default: no. */
    fun allowsHttp(tab: EngineTab, host: String): Boolean = false
    /** The user chose "Always allow HTTP on this site" on the warning page. Never called for a private tab. */
    fun onAllowHttpAlways(tab: EngineTab, host: String) {}

    /** A plain-http navigation was rewritten to https. */
    fun onHttpsUpgrade(tab: EngineTab, from: String, to: String) {}
    /** The page navigated to a link another app handles (`tel:`, `upi:`, `intent:` ...). Nothing has been opened; the UI must ask first. */
    fun onExternalLink(tab: EngineTab, link: ExternalLinks.Link) {}

    /** The page's own host wants a name and password (HTTP Basic or Digest). Call [answer] exactly once; null refuses. */
    fun onHttpAuthRequest(tab: EngineTab, challenge: HttpAuthPolicy.Challenge, answer: (HttpAuthPolicy.Login?) -> Unit) = answer(null)

    /** A message from a [PageBridge]. Main frame only unless the bridge lets a frame send it, origin already checked. */
    fun onPageMessage(tab: EngineTab, bridge: String, origin: String, message: String) {}

    /** [activeIndex] is 1-based, 0 when nothing matched. */
    fun onFindResult(tab: EngineTab, activeIndex: Int, total: Int) {}

    /** A page wants camera and/or microphone. Call [decision] exactly once with the kinds to allow (empty = deny). */
    fun onMediaPermissionRequest(tab: EngineTab, origin: String, kinds: Set<MediaKind>, decision: (Set<MediaKind>) -> Unit) = decision(emptySet())

    /** A page asked for a file; [capture] is its field's `capture` attribute. Call [result] exactly once with content URIs (null = cancelled). */
    fun onFileChooser(tab: EngineTab, acceptTypes: List<String>, capture: Boolean, multiple: Boolean, result: (List<String>?) -> Unit) = result(null)

    /** Full-screen video (or other custom view). [onHidden] must be called when the chrome removes it. */
    fun onShowCustomView(tab: EngineTab, view: View, onHidden: () -> Unit) { onHidden() }
    fun onHideCustomView(tab: EngineTab) {}

    /** A page wants the device location. Call [decision] once. Default: deny. */
    fun onGeolocationRequest(tab: EngineTab, origin: String, decision: (Boolean) -> Unit) = decision(false)

    /** A window.open() without a user gesture was refused. */
    fun onPopupBlocked(tab: EngineTab) {}

    /**
     * The user asked for a context menu (long-press on a link or image, right-click, Menu key). [x]/[y] are view pixels inside the tab;
     * [fromMouse] is true for a secondary click. Not called when there is nothing for a menu to say and the system should keep the gesture.
     */
    fun onContextMenuRequested(tab: EngineTab, probe: ContextProbe, fromMouse: Boolean) {}

    fun onDownloadRequested(tab: EngineTab, url: String, userAgent: String?, contentDisposition: String?, mimeType: String?, contentLength: Long) {}
}

interface EngineTab {
    val id: Int
    /** Opens a connection to [origin] early (user-initiated only; see [Preconnect]). Default: nothing. */
    fun preconnect(origin: String) {}
    val view: View
    val url: String
    val title: String
    val progress: Int
    val canGoBack: Boolean
    /** False while the tab has never shown a page of its own, as in a window that was opened only to download a file. */
    val hasOwnPage: Boolean get() = true
    val canGoForward: Boolean
    val desktopMode: Boolean
    val isErrorPage: Boolean
    /** A TLS problem with the shown page (certificate error, blocked protocol), or null. See [SecurityIssue]. */
    val securityIssue: SecurityIssue? get() = null
    /** The user chose "Proceed anyway" for [securityIssue]'s host: remember it for this session and load the page. */
    fun proceedAnyway() {}
    /** Loads the plain-HTTP twin of a page whose HTTPS protocol is blocked (explicit user choice; HTTPS-first is skipped for this one load). */
    fun tryHttp() {}
    /** Takes the exception for this host back and reloads (the error page returns). */
    fun revokeSslException() {}
    val isPrivate: Boolean

    /** Engine profile this tab lives in. */
    val profile: String
    val userAgent: String

    /** The page's icon once the page has reported one, else null. */
    val favicon: android.graphics.Bitmap?

    /** True when [setMuted] silences everything the page plays; false when some sound can get past it. */
    val silencesFully: Boolean get() = false
    /** Makes a new tab a sleeping one for [url]: nothing is loaded until [wake]. */
    fun restoreAsleep(url: String, title: String) {}

    /** A sleeping tab has no WebView running; [view] must be re-added to its parent after [wake]. */
    val isSleeping: Boolean

    /** Whether the user touched, keyed or sent this tab somewhere just now. True where a tab cannot tell. */
    val usedRecently: Boolean get() = true

    fun sleep()
    fun wake()

    fun loadUrl(url: String)
    /** [url] is the https address of a host typed without a scheme: if HTTPS fails there, plain HTTP is offered. */
    fun loadTypedHost(url: String) = loadUrl(url)

    /** Shows [CrashRecovery]'s "This page stopped unexpectedly" page for [url] (a tab opened to replace one whose renderer died). Never reloads by itself. Default: nothing. */
    fun showCrashed(url: String) {}

    /** The built-in new-tab page. Reported as about:blank with the title [HomePageTarget.TITLE] ("New Tab"). */
    fun loadHomePage(html: String)
    fun goBack()
    fun goForward()
    fun reload()
    fun stop()
    fun setDesktopMode(enabled: Boolean)
    fun setZoomPercent(percent: Int)
    /** [ForceZoom]. Turning it on changes the open page too; turning it off shows after the next load. */
    fun setForceZoom(on: Boolean) {}

    /** Lets pages that do not have a dark theme of their own be darkened to match the browser (when the WebView supports it). */
    fun setDarkTheme(dark: Boolean) {}
    fun setPopupsAllowed(allowed: Boolean)
    fun setThirdPartyCookies(enabled: Boolean)

    /** Writes this tab's profile cookies to disk now. */
    fun flushCookies() {}

    /** Silences every audio and video element of the page (and of pages it later loads) while true. */
    val isMuted: Boolean get() = false
    fun setMuted(muted: Boolean) {}

    /** True while the page is playing sound that is not muted. Refreshed by [refreshAudio]. */
    val isAudible: Boolean get() = false
    fun refreshAudio() {}

    /** Pauses, and later resumes, sound a script run in the top page cannot reach (embedded frames of other sites). */
    fun pauseMedia() {}
    fun resumeMedia() {}

    /** True while an embedded frame plays a video that is heard. */
    val isFrameVideoPlaying: Boolean get() = false
    /** Width and height of that video, when the frame told them. */
    val frameVideoSize: Pair<Int, Int>? get() = null
    /** The shape of the video a framed player last filled itself with, also when it is muted or paused. */
    val frameShape: Pair<Int, Int>? get() = null
    /** A button for the players in embedded frames: one of [FrameAudio]'s words. */
    fun frameCommand(command: String) {}
    /** Next or previous: the player's own if it has one, else [otherwise], run in the top page. */
    fun mediaTrack(forward: Boolean, otherwise: String) {}

    /** Asks for the context menu where the pointer last touched (keyboard: Shift+F10 / Menu). */
    fun requestContextMenuAtLastPoint() {}

    /** How far the page is scrolled, in view pixels, for reopening a closed tab where it was. */
    val scrollOffset: Int get() = 0

    /** A print adapter for Android's Print / Save as PDF dialog, or null when the engine cannot print. */
    fun printAdapter(jobName: String): android.print.PrintDocumentAdapter? = null

    /** Height of the whole page in view pixels (full-page screenshots). 0 when unknown. */
    val contentHeightPx: Int get() = 0

    /** True when the engine runs [BrowserEngine.pageScripts] itself, at document start; else the UI runs userscripts after the load. */
    val runsUserscripts: Boolean get() = false

    /** Runs JavaScript in the current page (userscripts). Fire and forget. */
    fun runScript(js: String)

    /** The network log costs a callback per request: only report while developer tools are open. */
    fun setRequestLogging(on: Boolean)

    /** TLS certificate of the current page (issuer, subject, validity), or null for non-HTTPS pages. */
    fun certificate(): CertInfo?

    /** Developer tools: bypass the HTTP cache for this tab. */
    fun setDisableCache(on: Boolean)

    /** Developer tools: user-agent override (null restores the normal one). Applies to the next load. */
    fun setUserAgentOverride(ua: String?)

    /** Runs JavaScript and hands back its JSON-encoded result (developer tools console). */
    fun evaluate(js: String, result: (String?) -> Unit)

    fun find(query: String)
    fun findNext(forward: Boolean)
    fun clearFind()

    fun postToPage(bridge: String, text: String)
    fun postToPage(bridge: String, bytes: ByteArray)

    fun saveState(): Bundle?
    /** Mack is going to the background: keep back/forward in memory (never on disk), for after [TabListener.onRendererReclaimed]. */
    fun keepStateForReclaim() {}
    fun restoreState(state: Bundle)
    /** What to save of this tab so Back works after a restart. Null when there is nothing to keep, and always for a private tab. */
    fun snapshot(): TabSnapshot? = null
    /** Gives a sleeping tab a saved state for [wake]. Ignored when it shows another address than [TabSnapshot.url]. */
    fun restoreSnapshot(snapshot: TabSnapshot) {}
    /** The addresses in the tab's Back/Forward list, as far as they are known without loading anything. */
    fun backForwardUrls(): List<String> = emptyList()
    /** Drops the Back and Forward steps (history was cleared, or a site forgotten). The page shown stays. */
    fun forgetBackHistory() {}
    fun onPause()
    fun onResume()
    /** Writes the page as it is now, with its images and styles, to [path]. [done] runs on the main thread. */
    fun saveArchive(path: String, done: (Boolean) -> Unit) = done(false)

    /** The page is sharing the screen: it must keep running while another app is in front. */
    fun setSharing(sharing: Boolean) {}
    /** The page's sound goes on after Mack is left ([BackgroundPlayback]): it keeps running like a sharing one, but may still be slept or locked. */
    fun setBackgroundPlay(on: Boolean) {}
    fun destroy()
}

/** Hook for the shields. [shouldBlock] runs for every sub-resource and navigation request, on a background thread. */
interface RequestFilter {
    fun shouldBlock(tabId: Int, url: String, sourceUrl: String?, isMainFrame: Boolean): Boolean

    /** A main-frame page load began in [tabId]: per-page counters reset here. */
    fun onNavigation(tabId: Int, url: String) {}

    /** Lets the shields clean a main-frame URL (tracking parameters) before it loads. Return [url] unchanged to leave it. */
    fun rewriteNavigation(url: String): String = url

    /** For a request [shouldBlock] just refused: a stand-in body to answer with (a `$redirect` rule matched) instead of a 204. Same thread, straight after. */
    fun replacementFor(tabId: Int, url: String): Replacement? = null

    /**
     * JavaScript to run in a page of [url] before its own scripts (anti-adblock scriptlets such as set-constant and json-prune), or ""
     * when Shields are off for the site, the site is a sign-in / payment / meeting host, or no list rule applies. Never null.
     */
    fun scriptletsFor(url: String): String = ""

    /** [scriptletsFor] for the main thread: null, instead of waiting, while the filter lists are still loading. */
    fun scriptletsNow(url: String): String? = scriptletsFor(url)

    /** The fingerprinting protection to run at document start in every page of a normal or private tab ([Fingerprint]), or "" for none. */
    fun fingerprintScript(isPrivate: Boolean): String = ""

    /** Private data was deleted: what was kept in memory for private tabs goes with it. */
    fun onPrivateSessionEnded() {}
    /** The same filter as a private tab has to see it: with the site switches flipped in private tabs on top. */
    fun forPrivate(): RequestFilter = this

    companion object {
        val ALLOW_ALL = object : RequestFilter {
            override fun shouldBlock(tabId: Int, url: String, sourceUrl: String?, isMainFrame: Boolean) = false
        }
    }
}

/** What the hit test and the selection probe found under the pointer. [viewWidth]/[viewHeight] let the chrome turn x/y into page fractions. */
data class ContextProbe(
    val x: Int, val y: Int, val viewWidth: Int, val viewHeight: Int,
    val linkUrl: String? = null, val linkText: String? = null, val imageUrl: String? = null, val selection: String? = null, val editable: Boolean = false,
)

/** Summary of a TLS certificate for the Security panel. */
data class CertInfo(val issuedTo: String, val issuedBy: String, val validFrom: Long, val validUntil: Long)
