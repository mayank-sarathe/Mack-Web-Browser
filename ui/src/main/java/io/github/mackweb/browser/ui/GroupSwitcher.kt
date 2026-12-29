package io.github.mackweb.browser.ui

import android.app.Dialog
import android.content.Context
import android.graphics.Color
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.InsetDrawable
import android.text.TextUtils
import android.view.Gravity
import android.view.View
import android.view.accessibility.AccessibilityNodeInfo
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.LinearLayout.LayoutParams
import android.widget.PopupMenu
import android.widget.TextView
import io.github.mackweb.browser.engine.TabGroupLogic
import io.github.mackweb.browser.engine.TabGroupMoves
import io.github.mackweb.browser.engine.TabGroupScope

/**
 * Switching between tab groups, the same control in the tab strip, the side panel, the tab overview and the phone's switcher:
 * a pill naming what is shown, and behind it "All tabs", every group with its own options, and the ways to make one.
 */
class GroupSwitcher(private val context: Context, private val theme: ChromeTheme, private val model: TabsModel, private val actions: TabActions) {
    private val kit get() = theme.kit
    private fun dp(v: Int) = context.dpPx(v)

    /** "All tabs", or the name of the group or workspace being shown. */
    fun name(): String = model.groups.get(model.activeGroup)?.name ?: model.activeWorkspace?.let(context::workspaceName) ?: context.getString(R.string.all_tabs)

    fun color(): Int = model.groups.get(model.activeGroup)?.let { model.groups.color(it) }
        ?: Workspaces.COLORS[model.activeWorkspace]?.let { Color.parseColor(it) } ?: kit.accent

    fun description(): String = context.getString(R.string.group_chip_description, name(), tabsWord(model.visible().size))

    /** Changes whenever the pill or what is shown does: the places that draw it compare this. */
    fun signature(): Any = listOf(model.activeGroup, model.activeWorkspace, model.groups.all().map { listOf(it.id, it.name, it.color, model.groups.count(it.id), it.saved.size) })

    private fun tabsWord(n: Int) = context.resources.getQuantityString(R.plurals.tab_count, n, n)

    private fun dot(color: Int) = View(context).apply { background = GradientDrawable().apply { shape = GradientDrawable.OVAL; setColor(color) } }

    /** The pill that opens the switcher: 48 dp to touch, a lower pill to look at. [label] replaces the name alone. */
    fun chip(label: String = name(), labelColor: Int = kit.ink): View = LinearLayout(context).apply {
        gravity = Gravity.CENTER_VERTICAL; isClickable = true; isFocusable = true
        minimumHeight = dp(48); minimumWidth = dp(48)
        background = InsetDrawable(kit.ripple(kit.shape(kit.surfacePill, dp(18)), dp(18)), 0, dp(6), 0, dp(6))
        setPaddingRelative(dp(12), 0, dp(8), 0)
        addView(dot(color()), LayoutParams(dp(9), dp(9)).apply { marginEnd = dp(8) })
        addView(TextView(context).apply {
            text = label; textSize = 13f; maxLines = 1; ellipsize = TextUtils.TruncateAt.END; maxWidth = dp(128)
            setTypeface(typeface, android.graphics.Typeface.BOLD); setTextColor(labelColor)
        }, LayoutParams(LayoutParams.WRAP_CONTENT, LayoutParams.WRAP_CONTENT))
        addView(kit.icon("chevronDown", kit.mute, 14), LayoutParams(dp(14), dp(14)).apply { marginStart = dp(6) })
        contentDescription = description(); tooltipText = context.getString(R.string.tab_groups)
        setOnClickListener { show() }; announceAs()
    }

    /** The switcher itself. */
    fun show() {
        lateinit var dialog: Dialog
        val list = LinearLayout(context).apply { orientation = LinearLayout.VERTICAL }
        fun pick(block: () -> Unit) { dialog.dismiss(); block() }

        fun row(lead: View, label: String, count: Int?, selected: Boolean, options: TabGroups.Group?, onPick: () -> Unit) {
            val line = LinearLayout(context).apply { gravity = Gravity.CENTER_VERTICAL }
            val main = LinearLayout(context).apply {
                gravity = Gravity.CENTER_VERTICAL; isClickable = true; isFocusable = true; minimumHeight = dp(48); setPaddingRelative(dp(12), 0, dp(10), 0)
                background = kit.ripple(kit.shape(if (selected) kit.surfacePill else Color.TRANSPARENT, dp(12)), dp(12))
                addView(lead, LayoutParams(dp(24), dp(24)).apply { marginEnd = dp(12) })
                addView(kit.text(label, 15f, kit.ink, selected, lines = 2), LayoutParams(0, LayoutParams.WRAP_CONTENT, 1f))
                if (count != null) addView(kit.text(count.toString(), 13f, kit.mute).apply { setPaddingRelative(dp(8), 0, 0, 0) })
                if (selected) addView(kit.icon("check", kit.accent, 18), LayoutParams(dp(18), dp(18)).apply { marginStart = dp(8) })
                contentDescription = listOfNotNull(label, count?.let { tabsWord(it) }, context.getString(R.string.state_shown).takeIf { selected }).joinToString(", ")
                accessibilityDelegate = object : View.AccessibilityDelegate() {
                    override fun onInitializeAccessibilityNodeInfo(host: View, info: AccessibilityNodeInfo) { super.onInitializeAccessibilityNodeInfo(host, info); info.isSelected = selected }
                }
                setOnClickListener { pick(onPick) }
                if (options != null) setOnLongClickListener { groupMenu(options, this) { dialog.dismiss() }; true }
            }
            line.addView(main, LayoutParams(0, LayoutParams.WRAP_CONTENT, 1f))
            if (options != null) line.addView(ImageView(context).apply {
                setImageDrawable(Icons.get("more", kit.mute)); setPadding(dp(14), dp(14), dp(14), dp(14))
                background = pressFeedback(context); isClickable = true; isFocusable = true
                contentDescription = context.getString(R.string.group_options, options.name)
                setOnClickListener { groupMenu(options, this) { dialog.dismiss() } }
            }, LayoutParams(dp(48), dp(48)))
            list.addView(line, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT).apply { bottomMargin = dp(2) })
        }

        fun leadDot(color: Int) = android.widget.FrameLayout(context).apply { addView(dot(color), android.widget.FrameLayout.LayoutParams(dp(12), dp(12), Gravity.CENTER)) }
        fun leadIcon(name: String, color: Int = kit.mute) = kit.icon(name, color, 24).apply { setPadding(dp(2), dp(2), dp(2), dp(2)) }

        val shownGroup = model.activeGroup
        row(leadIcon("tab"), context.getString(R.string.all_tabs), model.size, shownGroup == null && model.activeWorkspace == null, null) { actions.showGroup(null) }
        model.groups.all().forEach { g -> row(leadDot(model.groups.color(g)), g.name, model.groups.count(g.id) + g.saved.size, g.id == shownGroup, g) { actions.showGroup(g.id) } }
        // The workspaces that have tabs (tabs are filed in them from a tab's menu).
        val spaces = Workspaces.NAMES.filter { w -> w == model.activeWorkspace || model.tabs.any { model.workspaces[it.id] == w } }
        if (spaces.isNotEmpty()) {
            list.addView(kit.text(context.getString(R.string.workspaces), 12f, kit.mute, bold = true).apply { setPaddingRelative(dp(12), dp(10), 0, dp(4)) })
            spaces.forEach { w -> row(leadDot(Color.parseColor(Workspaces.COLORS.getValue(w))), context.workspaceName(w), model.tabs.count { model.workspaces[it.id] == w }, w == model.activeWorkspace, null) { actions.showWorkspace(w) } }
        }
        list.addView(View(context).apply { setBackgroundColor(kit.line) }, LayoutParams(LayoutParams.MATCH_PARENT, 1).apply { topMargin = dp(8); bottomMargin = dp(8) })
        row(leadIcon("plus", kit.accent), context.getString(R.string.new_empty_group), null, false, null) { newGroup() }
        model.current?.let { tab -> row(leadIcon("folder", kit.accent), context.getString(R.string.new_group_this_tab), null, false, null) { newGroupWith(tab, show = true) } }

        dialog = StyledDialog.choices(context, kit, context.getString(R.string.tab_groups), content = list, buttons = listOf(StyledDialog.Btn(context.getString(R.string.done))))
    }

    /** A group's own menu; [chosen] runs when an item is picked. */
    fun groupMenu(g: TabGroups.Group, anchor: View, chosen: () -> Unit = {}) {
        PopupMenu(context, anchor).apply {
            val open = model.groups.count(g.id)
            val kept = g.saved.size
            // Moving only means something while every tab is listed.
            val movable = open > 0 && model.activeGroup == null && model.activeWorkspace == null
            val order = model.tabs.map { it.id }
            fun canMove(step: Int) = TabGroupMoves.move(order, model.pinned, { model.groups.groupOf(it) }, g.id, step) != null
            if (kept > 0) menu.add(0, 5, 0, if (open == 0) context.getString(R.string.open_group_pages, pagesWord(kept)) else context.resources.getQuantityString(R.plurals.open_saved_pages, kept, kept))
            if (model.activeGroup != g.id) menu.add(0, 1, 1, context.getString(R.string.show_only_group))
            menu.add(0, 6, 1, context.getString(R.string.new_tab_in_group))
            menu.add(0, 2, 2, context.getString(R.string.rename_group_menu)); menu.add(0, 3, 3, context.getString(R.string.change_colour_menu))
            if (movable) {
                menu.add(0, 7, 3, context.getString(R.string.move_group_start)).isEnabled = canMove(-1)
                menu.add(0, 8, 3, context.getString(R.string.move_group_end)).isEnabled = canMove(1)
            }
            if (open > 0) { menu.add(0, 9, 4, context.getString(R.string.ungroup)); menu.add(0, 10, 4, context.getString(R.string.close_group)) }
            menu.add(0, 4, 4, context.getString(R.string.delete_group_menu))
            setOnMenuItemClickListener { m ->
                chosen()
                when (m.itemId) {
                    1 -> actions.showGroup(g.id)
                    2 -> rename(g)
                    3 -> recolor(g)
                    4 -> delete(g)
                    5 -> actions.openGroup(g.id)
                    6 -> actions.newTabInGroup(g.id)
                    7 -> actions.moveGroup(g.id, -1)
                    8 -> actions.moveGroup(g.id, 1)
                    9 -> ungroup(g)
                    10 -> actions.closeGroup(g.id)
                }
                true
            }
        }.show()
    }

    private fun askName(title: String, value: String, ok: String, done: (String) -> Unit) {
        val (box, edit) = kit.field(context.getString(R.string.group_name), value, context.getString(R.string.name))
        kit.sheet(title, box, ok) { done(edit.text.toString()); true }.show()
    }

    private fun suggested() = TabGroupScope.defaultName(model.groups.all().map { it.name })

    fun newGroup() = askName(context.getString(R.string.new_tab_group), suggested(), context.getString(R.string.create)) { actions.newGroup(it) }

    /** [show] also switches to the group, as choosing it in the switcher would, so making one is seen to have done something. */
    fun newGroupWith(tab: io.github.mackweb.browser.engine.EngineTab, show: Boolean = false) = askName(context.getString(R.string.new_group_this_tab), suggested(), context.getString(R.string.create)) { name ->
        if (tab !in model.tabs) return@askName
        actions.newGroupWith(tab, name)
        if (show) actions.showGroup(model.groups.groupOf(tab.id))
    }

    fun rename(g: TabGroups.Group) = askName(context.getString(R.string.rename_group), g.name, context.getString(R.string.save)) { model.groups.rename(g.id, it); changed() }

    private fun changed() { actions.refreshStrip(); actions.groupsChanged() }

    private fun recolor(g: TabGroups.Group) {
        lateinit var dlg: Dialog
        val rows = LinearLayout(context).apply { orientation = LinearLayout.VERTICAL; gravity = Gravity.CENTER_HORIZONTAL }
        TabGroupLogic.PALETTE.withIndex().chunked(4).forEach { four ->
            val row = LinearLayout(context).apply { gravity = Gravity.CENTER }
            four.forEach { (i, hex) ->
                row.addView(View(context).apply {
                    val circle = GradientDrawable().apply { shape = GradientDrawable.OVAL; setColor(Color.parseColor("#FF" + hex.removePrefix("#"))); if (i == g.color) setStroke(dp(3), kit.ink) }
                    background = InsetDrawable(circle, dp(8))
                    isClickable = true; isFocusable = true
                    val colour = COLOR_NAMES.getOrNull(i)?.let(context::getString) ?: context.getString(R.string.colour_number, i + 1)
                    contentDescription = if (i == g.color) context.getString(R.string.value_selected, colour) else colour
                    setOnClickListener { model.groups.recolor(g.id, i); changed(); dlg.dismiss() }
                }, LayoutParams(dp(52), dp(52)))
            }
            rows.addView(row)
        }
        dlg = kit.sheet(context.getString(R.string.group_colour), rows, context.getString(R.string.close), null) { true }; dlg.show()
    }

    private fun pagesWord(n: Int) = context.resources.getQuantityString(R.plurals.page_count, n, n)
    private fun forgotten(n: Int) = context.resources.getQuantityString(R.plurals.saved_pages_forgotten, n, n)

    /** The tabs stay, the group goes. Asked about only when saved pages would go with it. */
    private fun ungroup(g: TabGroups.Group) {
        val kept = g.saved.size
        if (kept == 0) actions.deleteGroup(g.id, false)
        else StyledDialog.show(context, kit, context.getString(R.string.ungroup_named_title, g.name), context.getString(R.string.ungroup_body) + " " + forgotten(kept), positive = context.getString(R.string.ungroup), danger = true) { actions.deleteGroup(g.id, false) }
    }

    /** Asks whether the group's tabs close with it or stay open. */
    fun delete(g: TabGroups.Group) {
        val n = model.groups.count(g.id)
        if (n == 0) {
            StyledDialog.show(context, kit, context.getString(R.string.delete_named_title, g.name), if (g.saved.isEmpty()) context.getString(R.string.group_empty_body) else forgotten(g.saved.size), positive = context.getString(R.string.delete), danger = true) { actions.deleteGroup(g.id, false) }
            return
        }
        StyledDialog.choices(context, kit, context.getString(R.string.delete_named_title, g.name), context.getString(R.string.delete_group_body, tabsWord(n)) + if (g.saved.isEmpty()) "" else " " + forgotten(g.saved.size), buttons = listOf(
            StyledDialog.Btn(context.resources.getQuantityString(R.plurals.keep_tabs, n), StyledDialog.Btn.Kind.PRIMARY) { actions.deleteGroup(g.id, false) },
            StyledDialog.Btn(context.resources.getQuantityString(R.plurals.close_tab_count, n, n), StyledDialog.Btn.Kind.DANGER) { actions.deleteGroup(g.id, true) },
            StyledDialog.Btn(context.getString(R.string.cancel)),
        ))
    }

    private companion object {
        /** The names of [TabGroupLogic.PALETTE], in order, for screen readers. */
        val COLOR_NAMES = listOf(R.string.colour_blue, R.string.colour_red, R.string.colour_amber, R.string.colour_green, R.string.colour_purple, R.string.colour_teal, R.string.colour_pink, R.string.colour_grey)
    }
}
