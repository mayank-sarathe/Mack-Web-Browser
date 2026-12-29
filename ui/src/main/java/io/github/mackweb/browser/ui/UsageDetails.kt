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
        dialog = StyledDialog.choices(context, k, context.said(SEE), content = text, buttons = listOf(StyledDialog.Btn(context.getString(R.string.close))))
    }

    private fun describe(): String {
        val store = usage.store
        val today = UsageCounts.epochDay(System.currentTimeMillis())
        val ping = UsageAssets.ping(usage.version, usage.sdk, usage.smallestWidthDp, today, null).filterNot { it in ONCE }
        val waiting = usage.counter.pending().sortedBy { it.dueMillis }.map { it.counter }
        val recent = usage.counter.recent()
        return listOfNotNull(
            context.getString(R.string.usage_debug).takeIf { usage.debug },
            when {
                !store.on -> context.getString(R.string.usage_off)
                !started() -> context.getString(R.string.usage_not_yet)
                else -> context.getString(R.string.usage_on)
            },
            context.getString(R.string.usage_how, UsageAssets.url("NAME"), UsageCounts.USER_AGENT),
            context.getString(R.string.usage_daily, ping.joinToString("\n")),
            context.getString(R.string.usage_weekly, UsageAssets.answers(state()).joinToString("\n")),
            context.getString(R.string.usage_monthly),
            context.getString(R.string.usage_delay),
            context.getString(R.string.usage_waiting, if (waiting.isEmpty()) context.getString(R.string.nothing_word) else waiting.joinToString("\n")),
            context.getString(R.string.usage_last, if (recent.isEmpty()) context.getString(R.string.nothing_word) else recent.joinToString("\n")),
        ).joinToString("\n\n")
    }

    companion object {
        const val SEE = GuideText.DONE_USAGE_SEE
        private val ONCE = setOf("weekly", "monthly", "first")
    }
}
