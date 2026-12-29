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
    override val id = "shields"; override val label = "Shields history"; override val icon = "shield"; override val searchHint: String? = null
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
        listOf("Today" to snap.blockedToday, "7 days" to snap.blocked7Days, "All-time" to snap.blockedAllTime).forEachIndexed { i, (label, value) ->
            val c = kit.card().apply { setPadding(dp(14), dp(12), dp(14), dp(12)) }
            c.addView(kit.text(label.uppercase(), 11f, kit.faint, true).apply { letterSpacing = .08f })
            c.addView(kit.text(n(value), 26f, kit.ink, true).apply { setPadding(0, dp(2), 0, 0) })
            c.addView(kit.text("blocked", 12f, kit.mute))
            cards.addView(c, LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply { if (i > 0) marginStart = dp(8) })
        }
        body.addView(cards, LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { topMargin = dp(8) })

        // Estimated savings (same formula as both Start Pages)
        body.addView(kit.section("Estimated savings"))
        val sav = kit.card()
        fun mask(s: String) = if (show) s else "\u2022\u2022\u2022"
        sav.addView(kit.row(null, "Data saved", "Today ${mask(snap.dataToday)} \u00b7 All-time ${mask(snap.dataAllTime)}"))
        sav.addView(kit.hairline(12))
        sav.addView(kit.row(null, "Time saved", "Today ${mask(snap.timeToday)} \u00b7 All-time ${mask(snap.timeAllTime)}"))
        body.addView(sav, LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))
        body.addView(kit.text("Estimates: ${PrivacyEstimates.BYTES_PER_BLOCK / 1000} KB and ${PrivacyEstimates.MILLIS_PER_BLOCK} ms for each blocked request.", 12f, kit.mute).apply { setPadding(dp(4), dp(6), dp(4), 0) })
        if (!show) body.addView(kit.text("Numbers are hidden. Turn on Show numbers in the Start Page's Customize menu.", 12f, kit.mute).apply { setPadding(dp(4), dp(4), dp(4), 0) })

        // Top blocked domains
        body.addView(kit.section("Top blocked sites (last 30 days)"))
        val top = history.topHosts(30, 10)
        if (top.isEmpty()) {
            val msg = if (history.allTime() > 0 && !history.hasPerDomainData())
                "No per-site data yet. Earlier totals are kept above; the list of blocked hostnames starts filling from this version, as pages load."
            else "Nothing blocked yet. Blocked hostnames show up here as pages load."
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
            history.domainsSince()?.let { body.addView(kit.text("Per-site counts have been collected since $it. Totals from before that are included in the cards above.", 12f, kit.mute).apply { setPadding(dp(4), dp(6), dp(4), 0) }) }
        }

        // Breakdown by category: only what the engine really tells us
        body.addView(kit.section("Breakdown by category"))
        val cat = kit.card()
        cat.addView(kit.row(null, "Blocked requests", "Today ${n(snap.blockedToday)} \u00b7 All-time ${n(snap.blockedAllTime)}"))
        body.addView(cat, LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))
        body.addView(kit.text("Ads, trackers, scripts and hidden page elements are not counted separately: the filter engine only reports that a request was blocked, so no split is shown rather than an invented one.", 12f, kit.mute).apply { setPadding(dp(4), dp(6), dp(4), 0); setLineSpacing(0f, 1.15f) })

        // Actions
        body.addView(kit.section("Actions"))
        val act = kit.card()
        act.addView(kit.row(kit.icon("shield", kit.accent, 20), "Open Shields settings", "Mode, filter lists, sign-in protection", kit.icon("chevron", kit.faint, 16)) { openSettings() })
        act.addView(kit.hairline(52))
        val checkRow = kit.row(kit.icon("download", kit.accent, 20), "Check filter updates", "Downloads newer EasyList, EasyPrivacy and uBlock lists", kit.icon("chevron", kit.faint, 16))
        checkRow.isClickable = true; checkRow.isFocusable = true; checkRow.background = kit.ripple(null); checkRow.announceAs()
        checkRow.setOnClickListener {
            env.toast("Checking filter lists\u2026")
            Thread({
                val r = try { io.github.mackweb.browser.shields.FilterManager.of(context).checkNow() } catch (e: Throwable) { null }
                val failed = r?.count { it.outcome == io.github.mackweb.browser.engine.UpdateOutcome.FAILED || it.outcome == io.github.mackweb.browser.engine.UpdateOutcome.REJECTED } ?: -1
                val changed = r?.count { it.outcome == io.github.mackweb.browser.engine.UpdateOutcome.UPDATED } ?: 0
                env.ui.post { env.toast(if (r == null) "Could not check for updates." else if (failed > 0 && changed == 0) "Could not reach $failed list(s); kept the previous copies." else if (changed > 0) "Updated $changed list(s)." else "Already up to date.") }
            }, "mdx-filter-check").start()
        }
        act.addView(checkRow)
        act.addView(kit.hairline(52))
        act.addView(kit.row(kit.icon("trash", kit.danger, 20), "Clear Shields history", "Deletes the counts and blocked hostnames stored on this device", null) { confirmClear() })
        body.addView(act, LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))
    }

    private fun confirmClear() {
        StyledDialog.show(context, kit, "Clear Shields history?", "The blocked counts (today, 7 days, all-time) and the list of blocked hostnames are deleted from this device. Shields keeps blocking. This cannot be undone.", positive = "Clear", danger = true) {
            history.clear(); onCleared(); env.sidebar().renderBody(); env.toast("Shields history cleared")
        }
    }
}
