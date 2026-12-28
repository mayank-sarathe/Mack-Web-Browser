package io.github.mackweb.browser.ui

import android.content.Context
import android.view.View
import android.widget.CheckBox
import android.widget.LinearLayout
import android.widget.LinearLayout.LayoutParams
import android.widget.PopupMenu
import android.widget.ScrollView
import io.github.mackweb.browser.engine.ClearDataText
import io.github.mackweb.browser.engine.ClearRange
import io.github.mackweb.browser.engine.ClearSelection

/**
 * The "Clear browsing data" question: how far back, what to delete, and in plain words what that comes to. It only asks;
 * [onClear] does the clearing. [scope] says whose data goes and [note] what else it closes.
 */
internal object ClearDataDialog {
    fun show(context: Context, kit: Kit, scope: String, note: () -> String, onClear: (ClearSelection) -> Unit) {
        var choice = ClearSelection()
        var clear: View? = null
        val col = LinearLayout(context).apply { orientation = LinearLayout.VERTICAL }
        fun match() = LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT)
        col.addView(kit.text(scope, 14f, kit.ink, true), match())

        val summary = kit.text("", 13f, kit.mute).apply { accessibilityLiveRegion = View.ACCESSIBILITY_LIVE_REGION_POLITE }
        val range = kit.smallButton("") {}
        fun refresh() {
            range.text = "Time range: ${choice.range.label}  \u25BE"
            range.contentDescription = "Time range, ${choice.range.label}"
            summary.text = ClearDataText.summary(choice) + if (choice.siteData) note() else ""
            clear?.let { it.isEnabled = choice.any; it.alpha = if (choice.any) 1f else .4f }
        }
        range.setOnClickListener {
            PopupMenu(context, range).apply {
                ClearRange.entries.forEachIndexed { i, r -> menu.add(0, i, i, r.label) }
                setOnMenuItemClickListener { choice = choice.copy(range = ClearRange.entries[it.itemId]); refresh(); true }
            }.show()
        }
        col.addView(range, LayoutParams(LayoutParams.MATCH_PARENT, kit.dp(48)).apply { topMargin = kit.dp(12); bottomMargin = kit.dp(4) })

        fun option(label: String, hint: String, on: Boolean, change: (Boolean) -> Unit) {
            val box: CheckBox = StyledDialog.check(context, kit, label)
            box.isChecked = on
            box.setOnCheckedChangeListener { _, v -> change(v); refresh() }
            col.addView(box, match())
            col.addView(kit.text(hint, 12f, kit.mute).apply { setPaddingRelative(kit.dp(32), 0, 0, kit.dp(6)) }, match())
        }
        option("History", "Also your recently closed tabs, and the Back history of open tabs.", choice.history) { choice = choice.copy(history = it) }
        option("Cookies, site data and cache", "Always all time: Android cannot delete these by time.", choice.siteData) { choice = choice.copy(siteData = it) }
        option("Download list", "Finished entries only. Downloaded files stay.", choice.downloads) { choice = choice.copy(downloads = it) }
        col.addView(summary, match().apply { topMargin = kit.dp(8) })

        refresh()
        val scroll = ScrollView(context).apply { addView(col) }
        StyledDialog.show(context, kit, "Clear browsing data?", content = scroll, positive = "Clear", danger = true,
            positiveView = { clear = it; refresh() }) { onClear(choice) }
    }
}
