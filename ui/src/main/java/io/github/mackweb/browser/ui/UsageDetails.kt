package io.github.mackweb.browser.ui

import android.app.Dialog
import android.content.Context
import io.github.mackweb.browser.engine.GuideText
import io.github.mackweb.browser.engine.UsageAssets
import io.github.mackweb.browser.engine.UsageCounts
import io.github.mackweb.browser.engine.UsageState

/**
 * "See exactly what is sent", and the usage counts switch behind Settings and the setup guide's last page. [state] reads the few counted
 * settings; [started] is false until the setup guide was finished or skipped, and nothing is counted before that.
 */
class UsageDetails(private val context: Context, private val kit: () -> Kit, private val state: () -> UsageState, private val started: () -> Boolean) {
    private val usage get() = UsageReporter.of(context)

    private var dialog: Dialog? = null
    val isOpen get() = dialog?.isShowing == true

    var on: Boolean
        get() = usage.store.on
        set(v) = usage.setOn(v) // no counting from here: Settings may be open from a private tab or a Guest session

    fun show() {
        val k = kit()
        val text = k.text(describe(), 13f, k.ink).apply { setTextIsSelectable(true); setLineSpacing(0f, 1.15f) }
        dialog = StyledDialog.choices(context, k, SEE, content = text, buttons = listOf(StyledDialog.Btn("Close")))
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
                !started() -> "Nothing has been sent yet. Counting starts when you finish or skip the setup guide, unless you turn it off."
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
        const val SEE = GuideText.DONE_USAGE_SEE
        private val ONCE = setOf("weekly", "monthly", "first")
    }
}
