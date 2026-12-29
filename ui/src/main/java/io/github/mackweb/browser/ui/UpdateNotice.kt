package io.github.mackweb.browser.ui

import android.content.Context
import android.content.pm.ApplicationInfo
import android.os.Handler
import android.os.SystemClock
import androidx.core.content.edit
import io.github.mackweb.browser.engine.UpdateCheck

/**
 * The Android side of the new-version check ([UpdateCheck]): its switch and what it remembers, the request off the UI thread, and the
 * quiet "Mack X is available" pill. There is no background job: it runs only from a moment of use ([moment]). A debug build does not check
 * by itself, so that development does not spend GitHub's rate limit; "Check now" works in every build.
 * [screen] says what is in front; [openPage] opens an address in a normal tab.
 */
class UpdateNotice(
    private val context: Context, private val ui: Handler, private val pill: ActionPill,
    private val screen: () -> UpdateCheck.Screen, private val openPage: (String) -> Unit,
) {
    private val prefs = context.getSharedPreferences("update_check", Context.MODE_PRIVATE)
    private val debug = context.applicationInfo.flags and ApplicationInfo.FLAG_DEBUGGABLE != 0
    private val installed: String by lazy {
        try { context.packageManager.getPackageInfo(context.packageName, 0).versionName.orEmpty() } catch (_: Exception) { "" }
    }

    /** "Check for new versions", on by default. */
    var on: Boolean
        get() = prefs.getBoolean("on", true)
        set(v) { prefs.edit { putBoolean("on", v) }; if (!v) pill.dismiss() }

    private val latest get() = prefs.getString("latest", null)

    /** The newer version's number, or null when none is known. */
    val available: String? get() = latest?.takeIf { UpdateCheck.isNewer(it, installed) }?.let { UpdateCheck.name(it) }

    /** Mack is being used in a normal tab. */
    fun moment() {
        val now = System.currentTimeMillis()
        val last = if (prefs.contains("tried")) prefs.getLong("tried", 0) else null
        if (!debug && UpdateCheck.checkDue(on, now, last)) request { offerSoon() } else offerSoon()
    }

    fun checkNow(done: (String) -> Unit) = request { ok -> done(if (ok) status() else context.getString(R.string.update_check_later)) }

    fun status(): String {
        available?.let { return context.getString(R.string.update_available_have, it, installed) }
        val checked = prefs.getLong("checked", 0)
        if (checked == 0L) return context.getString(R.string.you_have, installed)
        val at = java.text.DateFormat.getDateTimeInstance(java.text.DateFormat.MEDIUM, java.text.DateFormat.SHORT).format(java.util.Date(checked))
        return context.getString(R.string.no_newer, installed, at)
    }

    /** The release page of the newest version seen. */
    fun open() = openPage(UpdateCheck.pageUrl(latest.orEmpty()))

    /** The attempt is noted before it is made: once a day also when it fails or the process is ended. */
    private fun request(done: (Boolean) -> Unit) {
        prefs.edit { putLong("tried", System.currentTimeMillis()) }
        Thread({
            val tag = try { UpdateCheck.fetch() } catch (_: Throwable) { null }
            ui.post {
                if (tag != null) prefs.edit { putString("latest", tag); putLong("checked", System.currentTimeMillis()) }
                done(tag != null)
            }
        }, "mdx-update-check").apply { priority = Thread.MIN_PRIORITY }.start()
    }

    private val offer = Runnable { show() }
    /** A moment later: the window has its focus back, and whatever else this launch or return shows is up first. */
    private fun offerSoon() { ui.removeCallbacks(offer); ui.postDelayed(offer, OFFER_AFTER_MS) }

    private fun show() {
        val tag = latest ?: return
        if (!UpdateCheck.shouldShow(on, tag, installed, prefs.getString("announced", null), screen())) return
        prefs.edit { putString("announced", tag) }
        pill.show(context.getString(R.string.update_available, UpdateCheck.name(tag)), listOf(context.getString(R.string.view_word) to { openPage(UpdateCheck.pageUrl(tag)) }), SHOWN_MS)
        hideAt = SystemClock.uptimeMillis() + SHOWN_MS
        ui.removeCallbacks(watch); ui.postDelayed(watch, WATCH_MS)
    }

    private var hideAt = 0L
    /** The pill goes as soon as a private tab, the guide or the tab list comes in front of it. */
    private val watch = object : Runnable {
        override fun run() {
            if (screen().mustHide) pill.dismiss() else if (SystemClock.uptimeMillis() < hideAt) ui.postDelayed(this, WATCH_MS)
        }
    }

    private companion object {
        const val OFFER_AFTER_MS = 1500L
        const val SHOWN_MS = 12_000L
        const val WATCH_MS = 250L
    }
}
