package io.github.mackweb.browser.ui

import android.content.Context
import android.content.Intent
import android.graphics.Typeface
import android.os.Build
import android.view.View
import android.view.ViewGroup
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.Toast
import io.github.mackweb.browser.engine.CrashLog

/** The "Crash log" card of About > Contact: view, share or delete what [CrashReports] keeps on the device. */
internal class CrashLogSection(private val context: Context, private val kit: Kit, private val host: AboutHost, private val open: (String) -> Unit, private val changed: () -> Unit) {

    fun view(): View {
        val entries = CrashReports.entries(context)
        val card = kit.card(14)
        card.addView(kit.text(context.getString(R.string.crash_explain), 13f, kit.mute))
        card.addView(kit.text(context.said(CrashLog.summary(entries)), 13f, kit.ink, true).apply { setPadding(0, kit.dp(8), 0, 0) })
        if (entries.isEmpty()) return card
        val row = LinearLayout(context)
        fun add(label: String, spoken: String, primary: Boolean = false, danger: Boolean = false, onClick: () -> Unit) {
            val button = kit.smallButton(label, primary, danger, onClick).apply { contentDescription = spoken }
            row.addView(button, LinearLayout.LayoutParams(0, kit.dp(48), 1f).apply { if (row.childCount > 0) marginStart = kit.dp(8) })
        }
        add(context.getString(R.string.view_word), context.getString(R.string.view_crash_log), primary = true) { show(entries) }
        add(context.getString(R.string.share), context.getString(R.string.share_crash_log)) { share(entries) }
        add(context.getString(R.string.delete), context.getString(R.string.delete_crash_log), danger = true) { confirmDelete() }
        card.addView(row, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { topMargin = kit.dp(12) })
        card.addView(kit.smallButton(context.getString(R.string.report_on_github), false, false) { confirmReport(entries) },
            LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, kit.dp(48)).apply { topMargin = kit.dp(8) })
        return card
    }

    /** What is shared: the versions that help to read it, then the entries. */
    private fun report(entries: List<String>) =
        "Mack Web Browser ${host.appVersion()} · Android ${Build.VERSION.RELEASE} (API ${Build.VERSION.SDK_INT}) · ${Build.MANUFACTURER} ${Build.MODEL} · ${host.engineName()}\n\n" +
            entries.joinToString("\n\n")

    /** The very text that Share sends, so it can be read first. */
    private fun show(entries: List<String>) {
        val text = kit.text(report(entries), 12f, kit.ink).apply { typeface = Typeface.MONOSPACE; setTextIsSelectable(true) }
        StyledDialog.show(context, kit, context.getString(R.string.crash_log), content = ScrollView(context).apply { addView(text) }, positive = context.getString(R.string.share), negative = context.getString(R.string.close)) { share(entries) }
    }

    private fun share(entries: List<String>) {
        val send = Intent(Intent.ACTION_SEND).setType("text/plain")
            .putExtra(Intent.EXTRA_SUBJECT, "Mack Web Browser crash log").putExtra(Intent.EXTRA_TEXT, report(entries))
        try { context.startActivity(Intent.createChooser(send, context.getString(R.string.share_crash_log)).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }
        catch (_: Exception) { Toast.makeText(context, context.getString(R.string.no_share_app), Toast.LENGTH_SHORT).show() }
    }

    /** Said first, because the address of the page takes the log to GitHub as soon as it opens. */
    private fun confirmReport(entries: List<String>) {
        StyledDialog.show(context, kit, context.getString(R.string.report_on_github_title), context.getString(R.string.report_on_github_explain), positive = context.getString(R.string.open_github)) {
            open(CrashLog.issueUrl(report(entries)))
        }
    }

    private fun confirmDelete() {
        StyledDialog.show(context, kit, context.getString(R.string.delete_crash_log_title), context.getString(R.string.crash_log_removed), positive = context.getString(R.string.delete), danger = true) {
            CrashReports.delete(context); changed()
        }
    }
}
