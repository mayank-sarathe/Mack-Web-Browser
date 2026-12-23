package io.github.mackdex.browser.engine

/** What the user chose under Interface. */
enum class InterfaceChoice { AUTO, TOUCH, DESKTOP }

/** The orientation the browser asks Android for. [AUTO] hands the decision back to the system (its Auto-rotate tile). */
enum class OrientationLock { AUTO, PORTRAIT, LANDSCAPE }

/** What a tap on the top-right Portrait Mobile / Landscape Desktop button changes. */
data class OrientationPlan(val lock: OrientationLock, val mobileChrome: Boolean, val desktopSite: Boolean)

/**
 * Decides, from facts only, whether the window gets phone (mobile) or desktop chrome, and what the top-right orientation switch does.
 * Automatic depends on how the browser was started. From MackDex it is Desktop Application Mode (desktop chrome and site, any orientation).
 * Standalone it follows the orientation: a window taller than wide is mobile, anything else is desktop. A lock requested by the
 * orientation switch wins over geometry (the window may not have rotated yet), and an explicit Interface choice wins over both.
 */
object OrientationModePolicy {
    fun mobileChrome(choice: InterfaceChoice, widthDp: Float, heightDp: Float, lock: OrientationLock = OrientationLock.AUTO, fromMackDex: Boolean = false): Boolean = when (choice) {
        InterfaceChoice.TOUCH -> true
        InterfaceChoice.DESKTOP -> false
        InterfaceChoice.AUTO -> when (lock) {
            OrientationLock.PORTRAIT -> true
            OrientationLock.LANDSCAPE -> false
            OrientationLock.AUTO -> if (fromMackDex) false else heightDp > widthDp // started from MackDex: Desktop Application Mode until the switch is tapped
        }
    }

    /** The switch always goes to the other side: portrait/mobile becomes landscape/desktop with the desktop site, and back. */
    fun toggle(mobileNow: Boolean): OrientationPlan =
        if (mobileNow) OrientationPlan(OrientationLock.LANDSCAPE, mobileChrome = false, desktopSite = true)
        else OrientationPlan(OrientationLock.PORTRAIT, mobileChrome = true, desktopSite = false)

    /** The site flavour that goes with a chrome: desktop chrome asks for desktop sites, mobile chrome for mobile sites. */
    fun desktopSiteFor(mobileChrome: Boolean) = !mobileChrome
}

/**
 * The orientation lock the switch has set. It lives in memory only, so a cold start is always automatic, and it is dropped
 * whenever the system Auto-rotate setting changes, so the browser can never be left stuck.
 */
class OrientationLockState {
    var lock = OrientationLock.AUTO
        private set

    fun apply(plan: OrientationPlan) { lock = plan.lock }

    /** Long press on the switch, a change of the system Auto-rotate setting, or a cold start. True when something was reset. */
    fun reset(): Boolean { val had = lock != OrientationLock.AUTO; lock = OrientationLock.AUTO; return had }
}

/** Counters behind the Start Page Privacy card. Estimates are deliberately conservative averages per blocked request. */
object PrivacyEstimates {
    const val BYTES_PER_BLOCK = 18_000L
    const val MILLIS_PER_BLOCK = 120L

    fun bytesSaved(blocked: Long) = blocked * BYTES_PER_BLOCK
    fun millisSaved(blocked: Long) = blocked * MILLIS_PER_BLOCK

    fun formatBytes(bytes: Long): String = when {
        bytes < 1_000_000L -> "${bytes / 1000} KB"
        bytes < 1_000_000_000L -> String.format(java.util.Locale.US, "%.1f MB", bytes / 1_000_000.0)
        else -> String.format(java.util.Locale.US, "%.2f GB", bytes / 1_000_000_000.0)
    }

    fun formatMillis(ms: Long): String = when {
        ms < 60_000L -> "${ms / 1000} s"
        ms < 3_600_000L -> "${ms / 60_000} m"
        else -> String.format(java.util.Locale.US, "%.1f h", ms / 3_600_000.0)
    }
}

/** Where [PrivacyStatsStore] keeps its numbers (SharedPreferences in the app, a map in tests). */
interface StatsStorage {
    fun getLong(key: String): Long
    fun putLong(key: String, value: Long)
    fun getBoolean(key: String, default: Boolean): Boolean
    fun putBoolean(key: String, value: Boolean)
}

/** Per-profile, cumulative count of requests Shields really blocked, plus whether the Start Page card is shown. */
class PrivacyStatsStore(private val storage: StatsStorage) {
    private val pending = HashMap<String, Long>()

    fun blocked(profile: String): Long = storage.getLong("blocked:$profile") + (pending[profile] ?: 0L)

    /** One blocked request. Cheap enough to call from the network thread; [flush] writes it out. */
    @Synchronized fun recordBlocked(profile: String) { pending[profile] = (pending[profile] ?: 0L) + 1 }

    @Synchronized fun flush() {
        for ((p, n) in pending) storage.putLong("blocked:$p", storage.getLong("blocked:$p") + n)
        pending.clear()
    }

    fun snapshot(profile: String): Snapshot {
        val n = blocked(profile)
        return Snapshot(n, PrivacyEstimates.formatBytes(PrivacyEstimates.bytesSaved(n)), PrivacyEstimates.formatMillis(PrivacyEstimates.millisSaved(n)))
    }

    fun visible(profile: String) = storage.getBoolean("visible:$profile", true)
    fun setVisible(profile: String, on: Boolean) = storage.putBoolean("visible:$profile", on)
    fun meetingsShown() = storage.getBoolean("meetings", true)
    fun setMeetingsShown(on: Boolean) = storage.putBoolean("meetings", on)

    class Snapshot(val blocked: Long, val dataSaved: String, val timeSaved: String)
}

/** The five thumb buttons of the phone bottom navigation bar, in order, and what a long press does on each. */
enum class MobileNavItem(val label: String, val icon: String, val longPress: String?) {
    HOME("Home", "home", null),
    BOOKMARKS("Bookmarks", "star", "Bookmark this page"),
    SEARCH("Search", "search", null),
    TABS("Tabs", "tab", "New tab, New Guest tab, Close current tab"),
    MENU("Menu", "more", null),
}
