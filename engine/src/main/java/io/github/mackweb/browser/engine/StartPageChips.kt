package io.github.mackweb.browser.engine

/** The four chips on both Start Pages. The pages send `chip:<key>`; one Kotlin handler answers it for Classic and Material You alike. */
enum class StartChip(val key: String) {
    GPC("gpc"), CAMERA("camera"), MICROPHONE("mic"), MACKDEX("mackdex");

    val message: String get() = PREFIX + key

    companion object {
        const val PREFIX = "chip:"
        fun parse(message: String): StartChip? = if (message.startsWith(PREFIX)) values().firstOrNull { it.key == message.removePrefix(PREFIX) } else null
    }
}

/** What Android says about one runtime permission, as the chip words it. */
enum class PermState { READY, ASKS_FIRST, BLOCKED;
    val key: String get() = when (this) { READY -> "ready"; ASKS_FIRST -> "asks"; BLOCKED -> "blocked" }
}

object PermissionChip {
    /**
     * Granted is READY. Not granted is BLOCKED only when we asked before, Android no longer offers the dialog (no rationale to show)
     * and so the only way back is App Settings; otherwise Android will still show its dialog, so the chip says "asks first".
     */
    fun state(granted: Boolean, requestedBefore: Boolean, showRationale: Boolean): PermState = when {
        granted -> PermState.READY
        requestedBefore && !showRationale -> PermState.BLOCKED
        else -> PermState.ASKS_FIRST
    }

    /**
     * What to remember after Android's dialog came back denied. Backing out of the dialog also reports "denied" and changes nothing in Android,
     * so a denial only counts as permanent when Android itself moved: it offered a rationale before and no longer does (second "Don't allow"),
     * or the answer came back instantly because Android did not show the dialog at all.
     */
    fun deniedForGood(granted: Boolean, rationaleBefore: Boolean, rationaleAfter: Boolean, instant: Boolean): Boolean =
        !granted && ((rationaleBefore && !rationaleAfter) || instant)

    fun label(device: String, state: PermState): String = when (state) {
        PermState.READY -> "$device ready"
        PermState.ASKS_FIRST -> "$device asks first"
        PermState.BLOCKED -> "$device blocked"
    }

    const val GRANTED_NOTE = "Android %s permission granted. Sites still ask before accessing the %s."
    fun grantedNote(noun: String) = GRANTED_NOTE.format(noun, noun)

    fun blockedNote(noun: String) = "Android is blocking the $noun for Mack, so it cannot show its permission prompt any more. Open App Settings, choose Permissions, and allow the $noun."
}

enum class HelperState { READY, UNTRUSTED, MISSING;
    val key: String get() = when (this) { READY -> "ready"; UNTRUSTED -> "untrusted"; MISSING -> "missing" }
    companion object { fun of(installed: Boolean, trusted: Boolean) = if (!installed) MISSING else if (!trusted) UNTRUSTED else READY }
}

/** Text and actions of the MackDex dialog. Pure data so each state can be unit-tested. */
data class MackDexModal(
    val title: String, val status: String?, val headline: String?, val bullets: List<String>,
    val primary: String, val secondary: String, val primaryAction: Action,
) { enum class Action { OPEN_MACKDEX, DOWNLOAD, CLOSE } }

object MackDexChip {
    /** The real Releases page of the MackDex project (the README's own Download link). */
    const val DOWNLOAD_URL = "https://github.com/mayank-sarathe/MackDex/releases"
    const val PACKAGE = "io.github.mackdex"

    fun label(state: HelperState): String = when (state) {
        HelperState.READY -> "MackDex connected"
        HelperState.UNTRUSTED -> "MackDex untrusted"
        HelperState.MISSING -> "Get MackDex"
    }

    fun modal(state: HelperState, workModeActive: Boolean): MackDexModal = when (state) {
        HelperState.READY -> MackDexModal(
            title = "MackDex",
            status = "Installed & trusted \u00b7 Work Mode IPC ready \u00b7 FrameService screen sharing ready",
            headline = if (workModeActive) "This window was opened from MackDex Work Mode." else "Work Mode is ready, but this window was not opened from it. Nothing is being streamed.",
            bullets = listOf(
                "Meeting links opened from MackDex land straight in Mack.",
                "Screen sharing is offered through FrameService and always asks for your consent first.",
                "Mack runs as a freeform window next to your other apps on the MackDex desktop.",
                "The same signature check protects both channels: only the MackDex you installed can talk to Mack.",
            ),
            primary = "Open MackDex", secondary = "Close", primaryAction = MackDexModal.Action.OPEN_MACKDEX)
        HelperState.UNTRUSTED -> MackDexModal(
            title = "MackDex is not trusted",
            status = "Installed, but not signed with the same key as Mack",
            headline = "Mack refuses to share frames or accept Work Mode handoffs from it, so meetings open in this browser only.",
            bullets = listOf(
                "Install a MackDex build from the official Releases page, signed with the same key.",
                "Until then Mack works as a normal standalone browser.",
            ),
            primary = "Download MackDex", secondary = "Close", primaryAction = MackDexModal.Action.DOWNLOAD)
        HelperState.MISSING -> MackDexModal(
            title = "Get MackDex",
            status = null,
            headline = "Turn your Android tablet or phone into a real desktop, with Mack as its browser.",
            bullets = listOf(
                "A real desktop workspace and taskbar on Android tablets and phones.",
                "Work Mode hands meeting links straight into Mack.",
                "FrameService screen sharing, behind an explicit consent guard.",
                "Dock and freeform window integration, so Mack sits beside your other apps.",
            ),
            primary = "Download MackDex", secondary = "Maybe later", primaryAction = MackDexModal.Action.DOWNLOAD)
    }
}

/** The "GPC on" popover. Says exactly what Mack does and where it stops. */
object GpcInfo {
    const val TITLE = "Global Privacy Control is on"
    val SENDS = listOf(
        "Sends Sec-GPC: 1 on main-frame page loads.",
        "Sets navigator.globalPrivacyControl = true in pages (a document-start script).",
    )
    val LIMITS = listOf(
        "Not sent for sub-resources: images, scripts and XHR/fetch requests.",
        "Not sent on redirects the WebView follows on its own, on form POSTs, or on back/forward loads.",
        "Sites can still ignore it: GPC is a request, not enforcement.",
        "X-Requested-With: io.github.mackweb.browser is still sent. That is a known Android WebView limitation Mack cannot remove.",
    )
    const val SETTINGS_LINK = "Open Shields settings"
    /** The bridge message the link sends; [PageRoutes] turns it into Settings at the Privacy & Shields section. */
    const val SETTINGS_ROUTE = "page:settings:privacy"
}
