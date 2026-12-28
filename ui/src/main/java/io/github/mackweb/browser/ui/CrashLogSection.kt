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

/** The "Crash log" card of About > Contact: view, share or delete what [CrashReports] keeps on the device. */
internal class CrashLogSection(private val context: Context, private val kit: Kit, private val host: AboutHost, private val changed: () -> Unit) {

    fun view(): View {
        val entries = CrashReports.entries(context)
        val card = kit.card(14)
        card.addView(kit.text("Kept only on this device. Mack never sends it: you choose whether to share it. It says where Mack's own code failed, with no web addresses, page text or account details.", 13f, kit.mute))
        val count = when (entries.size) { 0 -> "No crashes recorded."; 1 -> "1 entry."; else -> "${entries.size} entries, newest first." }
        card.addView(kit.text(count, 13f, kit.ink, true).apply { setPadding(0, kit.dp(8), 0, 0) })
        if (entries.isEmpty()) return card
        val row = LinearLayout(context)
        fun add(label: String, spoken: String, primary: Boolean = false, danger: Boolean = false, onClick: () -> Unit) {
            val button = kit.smallButton(label, primary, danger, onClick).apply { contentDescription = spoken }
            row.addView(button, LinearLayout.LayoutParams(0, kit.dp(48), 1f).apply { if (row.childCount > 0) marginStart = kit.dp(8) })
        }
        add("View", "View the crash log", primary = true) { show(entries) }
        add("Share", "Share the crash log") { share(entries) }
        add("Delete", "Delete the crash log", danger = true) { confirmDelete() }
        card.addView(row, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { topMargin = kit.dp(12) })
        return card
    }

    /** What is shared: the versions that help to read it, then the entries. */
    private fun report(entries: List<String>) =
        "Mack Web Browser ${host.appVersion()} · Android ${Build.VERSION.RELEASE} (API ${Build.VERSION.SDK_INT}) · ${Build.MANUFACTURER} ${Build.MODEL} · ${host.engineName()}\n\n" +
            entries.joinToString("\n\n")

    /** The very text that Share sends, so it can be read first. */
    private fun show(entries: List<String>) {
        val text = kit.text(report(entries), 12f, kit.ink).apply { typeface = Typeface.MONOSPACE; setTextIsSelectable(true) }
        StyledDialog.show(context, kit, "Crash log", content = ScrollView(context).apply { addView(text) }, positive = "Share", negative = "Close") { share(entries) }
    }

    private fun share(entries: List<String>) {
        val send = Intent(Intent.ACTION_SEND).setType("text/plain")
            .putExtra(Intent.EXTRA_SUBJECT, "Mack Web Browser crash log").putExtra(Intent.EXTRA_TEXT, report(entries))
        try { context.startActivity(Intent.createChooser(send, "Share the crash log").addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }
        catch (_: Exception) { Toast.makeText(context, "No app can share this", Toast.LENGTH_SHORT).show() }
    }

    private fun confirmDelete() {
        StyledDialog.show(context, kit, "Delete the crash log?", "The entries are removed from this device.", positive = "Delete", danger = true) {
            CrashReports.delete(context); changed()
        }
    }
}
