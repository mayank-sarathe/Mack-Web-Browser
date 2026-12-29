package io.github.mackweb.browser.ui

import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.LinearLayout
import android.widget.LinearLayout.LayoutParams
import io.github.mackweb.browser.engine.PrivacyEstimates
import io.github.mackweb.browser.engine.PrivacyStatsSnapshot
import io.github.mackweb.browser.engine.ShieldsHistory

/** `mack://shields`: what Shields blocked, from the same local [ShieldsHistory] the Start Pages read. Hostnames and counts only. */
class ShieldsPanel(
    private val env: PanelEnv, private val history: ShieldsHistory, private val showNumbers: () -> Boolean,
    private val openSettings: () -> Unit, private val onCleared: () -> Unit,
) : SidebarPanel {
    override val id = "shields"; override val label get() = context.getString(R.string.shields_history); override val icon = "shield"; override val searchHint: String? = null
    private val k = PanelKit(env)
    private val kit get() = env.theme.kit
    private val context get() = env.context
    private fun dp(v: Int) = k.dp(v)

    override fun render(body: LinearLayout, query: String) {
        val snap = PrivacyStatsSnapshot.of(history, showNumbers())
        val show = snap.showNumbers
        fun n(v: Long) = if (show) String.format(java.util.Locale.US, "%,d", v) else "\u2022\u2022\u2022"

        // Summary: Today, 7 days, All-time
        val cards = LinearLayout(context)
        listOf(context.getString(R.string.today) to snap.blockedToday, context.getString(R.string.seven_days) to snap.blocked7Days, context.getString(R.string.all_time) to snap.blockedAllTime).forEachIndexed { i, (label, value) ->
            val c = kit.card().apply { setPadding(dp(14), dp(12), dp(14), dp(12)) }
            c.addView(kit.text(label.uppercase(), 11f, kit.faint, true).apply { letterSpacing = .08f })
            c.addView(kit.text(n(value), 26f, kit.ink, true).apply { setPadding(0, dp(2), 0, 0) })
            c.addView(kit.text(context.getString(R.string.blocked_word), 12f, kit.mute))
            cards.addView(c, LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply { if (i > 0) marginStart = dp(8) })
        }
        body.addView(cards, LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { topMargin = dp(8) })

        // Estimated savings (same formula as both Start Pages)
        body.addView(kit.section(context.getString(R.string.estimated_savings)))
        val sav = kit.card()
        fun mask(s: String) = if (show) s else "\u2022\u2022\u2022"
        sav.addView(kit.row(null, context.getString(R.string.data_saved), context.getString(R.string.today_all_time, mask(snap.dataToday), mask(snap.dataAllTime))))
        sav.addView(kit.hairline(12))
        sav.addView(kit.row(null, context.getString(R.string.time_saved), context.getString(R.string.today_all_time, mask(snap.timeToday), mask(snap.timeAllTime))))
        body.addView(sav, LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))
        body.addView(kit.text(context.getString(R.string.estimates_note, PrivacyEstimates.BYTES_PER_BLOCK / 1000, PrivacyEstimates.MILLIS_PER_BLOCK), 12f, kit.mute).apply { setPadding(dp(4), dp(6), dp(4), 0) })
        if (!show) body.addView(kit.text(context.getString(R.string.numbers_hidden), 12f, kit.mute).apply { setPadding(dp(4), dp(4), dp(4), 0) })

        // Top blocked domains
        body.addView(kit.section(context.getString(R.string.top_blocked_sites)))
        val top = history.topHosts(30, 10)
        if (top.isEmpty()) {
            val msg = if (history.allTime() > 0 && !history.hasPerDomainData())
                context.getString(R.string.no_per_site_data)
            else context.getString(R.string.nothing_blocked)
            body.addView(kit.card().apply { setPadding(dp(14), dp(14), dp(14), dp(14)); addView(kit.text(msg, 13f, kit.mute).apply { setLineSpacing(0f, 1.15f) }) })
        } else {
            val max = top.maxOf { it.second }.coerceAtLeast(1)
            val card = kit.card()
            top.forEachIndexed { i, (host, count) ->
                if (i > 0) card.addView(kit.hairline(12))
                val row = LinearLayout(context).apply { orientation = LinearLayout.VERTICAL; setPadding(dp(14), dp(10), dp(14), dp(10)) }
                val line = LinearLayout(context).apply { gravity = Gravity.CENTER_VERTICAL }
                line.addView(kit.text(host, 14f, kit.ink, false, 1), LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
                line.addView(kit.text(n(count), 13f, kit.mute, true))
                row.addView(line)
                val bar = LinearLayout(context).apply { background = kit.shape(kit.surfacePill, dp(3)) }
                val frac = if (show) (count.toFloat() / max).coerceIn(.03f, 1f) else .0f
                bar.addView(View(context).apply { background = kit.shape(kit.accent, dp(3)) }, LayoutParams(0, dp(5), frac))
                bar.addView(View(context), LayoutParams(0, dp(5), 1f - frac))
                row.addView(bar, LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(5)).apply { topMargin = dp(6) })
                card.addView(row)
            }
            body.addView(card, LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))
            history.domainsSince()?.let { body.addView(kit.text(context.getString(R.string.per_site_since, it), 12f, kit.mute).apply { setPadding(dp(4), dp(6), dp(4), 0) }) }
        }

        // Breakdown by category: only what the engine really tells us
        body.addView(kit.section(context.getString(R.string.breakdown)))
        val cat = kit.card()
        cat.addView(kit.row(null, context.getString(R.string.blocked_requests), context.getString(R.string.today_all_time, n(snap.blockedToday), n(snap.blockedAllTime))))
        body.addView(cat, LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))
        body.addView(kit.text(context.getString(R.string.breakdown_note), 12f, kit.mute).apply { setPadding(dp(4), dp(6), dp(4), 0); setLineSpacing(0f, 1.15f) })

        // Actions
        body.addView(kit.section(context.getString(R.string.actions)))
        val act = kit.card()
        act.addView(kit.row(kit.icon("shield", kit.accent, 20), context.getString(R.string.open_shields), context.getString(R.string.open_shields_note), kit.icon("chevron", kit.faint, 16)) { openSettings() })
        act.addView(kit.hairline(52))
        val checkRow = kit.row(kit.icon("download", kit.accent, 20), context.getString(R.string.check_filters), context.getString(R.string.check_filters_note), kit.icon("chevron", kit.faint, 16))
        checkRow.isClickable = true; checkRow.isFocusable = true; checkRow.background = kit.ripple(null); checkRow.announceAs()
        checkRow.setOnClickListener {
            env.toast(context.getString(R.string.checking_filters))
            Thread({
                val r = try { io.github.mackweb.browser.shields.FilterManager.of(context).checkNow() } catch (e: Throwable) { null }
                val failed = r?.count { it.outcome == io.github.mackweb.browser.engine.UpdateOutcome.FAILED || it.outcome == io.github.mackweb.browser.engine.UpdateOutcome.REJECTED } ?: -1
                val changed = r?.count { it.outcome == io.github.mackweb.browser.engine.UpdateOutcome.UPDATED } ?: 0
                env.ui.post { env.toast(if (r == null) context.getString(R.string.update_check_failed) else if (failed > 0 && changed == 0) context.getString(R.string.filters_unreachable, failed) else if (changed > 0) context.getString(R.string.filters_updated, changed) else context.getString(R.string.up_to_date)) }
            }, "mdx-filter-check").start()
        }
        act.addView(checkRow)
        act.addView(kit.hairline(52))
        act.addView(kit.row(kit.icon("trash", kit.danger, 20), context.getString(R.string.clear_shields_history), context.getString(R.string.clear_shields_note), null) { confirmClear() })
        body.addView(act, LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))
    }

    private fun confirmClear() {
        StyledDialog.show(context, kit, context.getString(R.string.clear_shields_title), context.getString(R.string.clear_shields_message), positive = context.getString(R.string.clear), danger = true) {
            history.clear(); onCleared(); env.sidebar().renderBody(); env.toast(context.getString(R.string.shields_cleared))
        }
    }
}
