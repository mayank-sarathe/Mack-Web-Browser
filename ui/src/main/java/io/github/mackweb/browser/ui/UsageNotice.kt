package io.github.mackweb.browser.ui

import android.app.Dialog
import android.content.Context
import io.github.mackweb.browser.engine.UsageAssets
import io.github.mackweb.browser.engine.UsageCounts
import io.github.mackweb.browser.engine.UsageState

/**
 * The words about usage counts: the notice shown once (to new and to existing users) before anything is sent, and "See exactly what is
 * sent". [state] reads the few counted settings.
 */
class UsageNotice(private val context: Context, private val kit: () -> Kit, private val state: () -> UsageState, private val changed: () -> Unit) {
    private val usage get() = UsageReporter.of(context)
    private var dialog: Dialog? = null
    val isOpen get() = dialog?.isShowing == true
    private var asked = false

    var on: Boolean
        get() = usage.store.on
        set(v) = usage.setOn(v) // no counting from here: Settings may be open from a private tab or a Guest session

    /** Shows the notice until it has been closed once; after that, Mack being used is what is counted. */
    fun offer() {
        if (usage.store.noticed) used() else if (!asked) show()
    }

    private fun used() = usage.used(state())

    /** On by default, as in Brave and Chrome: closing it with Back leaves counting on. Nothing is sent while it is still on screen. */
    private fun show() {
        asked = true
        dialog = StyledDialog.choices(context, kit(), TITLE, NOTICE, buttons = listOf(
            StyledDialog.Btn(SEE) { details { if (!usage.store.noticed) show() } },
            StyledDialog.Btn("Turn off") { usage.setOn(false); changed() },
            StyledDialog.Btn("Keep on", StyledDialog.Btn.Kind.PRIMARY) { usage.setOn(true); changed(); used() },
        )).apply { setCanceledOnTouchOutside(false); setOnCancelListener { usage.setOn(true); changed(); used() } }
    }

    /** "See exactly what is sent". [onClosed] runs however the window is closed. */
    fun details(onClosed: () -> Unit = {}) {
        val k = kit()
        val text = k.text(describe(), 13f, k.ink).apply { setTextIsSelectable(true); setLineSpacing(0f, 1.15f) }
        dialog = StyledDialog.choices(context, k, SEE, content = text, buttons = listOf(StyledDialog.Btn("Close")))
            .apply { setOnDismissListener { onClosed() } }
    }

    private fun describe(): String {
        val store = usage.store
        val today = UsageCounts.epochDay(System.currentTimeMillis())
        val ping = UsageAssets.ping(usage.version, usage.sdk, usage.smallestWidthDp, today, null).filterNot { it in ONCE }
        val waiting = usage.counter.pending().sortedBy { it.dueMillis }.map { it.counter }
        val recent = usage.counter.recent()
        return listOfNotNull(
            "This is a debug build: it sends nothing.".takeIf { usage.debug },
            when {
                !store.on -> "Usage counts are off. Nothing is sent."
                !store.noticed -> "Nothing has been sent yet. Counting starts when you close the notice, unless you turn it off."
                else -> "Usage counts are on."
            },
            "Each count is one request to fetch a tiny file from Mack's release page on GitHub:\n${UsageAssets.url("NAME")}\n" +
                "GitHub passes it on to a githubusercontent.com address and counts the download. No body, no cookies, no token, no id; " +
                "the user agent is ${UsageCounts.USER_AGENT}. GitHub sees your IP address. The totals are public.",
            "NAME, on a day you use Mack:\n${ping.joinToString("\n")}",
            "Also with the first one of a week:\nweekly\n${UsageAssets.answers(state()).joinToString("\n")}",
            "Also with the first one of a month: monthly. With the very first one: first.",
            "Each goes on its own, after a random delay of up to six hours, and is tried once. Nothing from private tabs or guest sessions.",
            "Waiting to be sent:\n" + if (waiting.isEmpty()) "nothing" else waiting.joinToString("\n"),
            "Last ten sent:\n" + if (recent.isEmpty()) "nothing" else recent.joinToString("\n"),
        ).joinToString("\n\n")
    }

    companion object {
        const val TITLE = "Anonymous usage counts"
        const val SEE = "See exactly what is sent"
        const val NOTICE = "Mack now counts how many people use it, and it is on unless you turn it off. It fetches a few tiny files from " +
            "Mack's release page on GitHub, and GitHub counts the downloads: that Mack was used, its version, your Android version group, " +
            "phone or tablet, and a few settings. No id, no addresses or searches, nothing from private tabs or guest sessions. GitHub sees " +
            "your IP address, and the totals are public. It starts when you close this notice; you can turn it off here or later in Settings, under Privacy & Shields."
        private val ONCE = setOf("weekly", "monthly", "first")
    }
}
