package io.github.mackweb.browser.ui

import android.content.Context
import android.content.Intent
import android.view.ViewGroup
import android.widget.LinearLayout
import io.github.mackweb.browser.engine.GpcInfo
import io.github.mackweb.browser.engine.HelperState
import io.github.mackweb.browser.engine.InternalPage
import io.github.mackweb.browser.engine.MackDexChip
import io.github.mackweb.browser.engine.MackDexModal
import io.github.mackweb.browser.engine.StartChip
import org.json.JSONObject

/** Answers the `chip:*` messages of both Start Pages. */
interface ChipHandler { fun handle(message: String): Boolean }

/** The live state of the two status chips, read fresh each time. */
class ChipStates(private val helper: () -> HelperState) {
    /** `{gpc, mackdex}`, each `{state, label}`: what the pages draw. */
    fun json(): JSONObject {
        val h = helper()
        return JSONObject()
            .put("gpc", JSONObject().put("state", "on").put("label", "GPC on"))
            .put("mackdex", JSONObject().put("state", h.key).put("label", MackDexChip.label(h)))
    }
}

/**
 * The one handler behind the GPC and MackDex chips of the Classic and the Material You Start Page (desktop and phone
 * layouts share the same page). The pages only send `chip:<key>` and draw the state this returns; every dialog, permission request and
 * settings route lives here.
 */
class ChipsController(
    private val context: Context,
    private val kit: () -> Kit,
    private val helper: () -> HelperState,
    private val workModeActive: () -> Boolean,
    private val openPage: (InternalPage, String?) -> Unit,
    private val openUrl: (String) -> Unit,
) : ChipHandler {

    private val states = ChipStates(helper)

    fun stateJson(): JSONObject = states.json()

    override fun handle(message: String): Boolean {
        when (StartChip.parse(message) ?: return false) {
            StartChip.GPC -> showGpc()
            StartChip.MACKDEX -> showMackDex()
        }
        return true
    }

    private fun showGpc() {
        val k = kit()
        val col = LinearLayout(context).apply { orientation = LinearLayout.VERTICAL }
        fun block(head: String, lines: List<String>) {
            col.addView(k.text(head, 12f, k.faint, true).apply { setPadding(0, k.dp(8), 0, k.dp(4)) })
            lines.forEach { col.addView(k.text("\u2022  ${context.said(it)}", 13.5f, k.ink).apply { setLineSpacing(0f, 1.12f); setPadding(0, k.dp(2), 0, k.dp(2)) }) }
        }
        block(context.getString(R.string.what_mack_does), GpcInfo.SENDS)
        block(context.getString(R.string.what_not_covered), GpcInfo.LIMITS)
        StyledDialog.choices(context, k, context.said(GpcInfo.TITLE), null, col, listOf(
            StyledDialog.Btn(context.said(GpcInfo.SETTINGS_LINK), StyledDialog.Btn.Kind.PRIMARY) { route(GpcInfo.SETTINGS_ROUTE) },
            StyledDialog.Btn(context.getString(R.string.close)),
        ))
    }

    /** Same path the pages' own `page:` messages take. */
    private fun route(message: String) {
        io.github.mackweb.browser.engine.PageRoutes.parse(message)?.let { (page, section) -> openPage(page, section) }
    }

    private fun showMackDex() {
        val k = kit()
        val state = helper()
        val m = MackDexChip.modal(state, workModeActive())
        val col = LinearLayout(context).apply { orientation = LinearLayout.VERTICAL }
        m.status?.let { col.addView(k.text(context.said(it), 13f, if (state == HelperState.READY) k.accent else k.danger, true).apply { setPadding(0, 0, 0, k.dp(6)) }) }
        m.headline?.let { col.addView(k.text(context.said(it), 14.5f, k.ink, true).apply { setLineSpacing(0f, 1.12f); setPadding(0, k.dp(2), 0, k.dp(8)) }) }
        m.bullets.forEach { col.addView(k.text("\u2022  ${context.said(it)}", 13.5f, k.mute).apply { setLineSpacing(0f, 1.12f); setPadding(0, k.dp(3), 0, k.dp(3)) }) }
        val primary = when (m.primaryAction) {
            MackDexModal.Action.OPEN_MACKDEX -> StyledDialog.Btn(context.said(m.primary), StyledDialog.Btn.Kind.PRIMARY) { launchMackDex() }
            MackDexModal.Action.DOWNLOAD -> StyledDialog.Btn(context.said(m.primary), StyledDialog.Btn.Kind.PRIMARY) { openUrl(MackDexChip.DOWNLOAD_URL) }
            MackDexModal.Action.CLOSE -> StyledDialog.Btn(context.said(m.primary), StyledDialog.Btn.Kind.PRIMARY)
        }
        StyledDialog.choices(context, k, context.said(m.title), null, col, listOf(primary, StyledDialog.Btn(context.said(m.secondary))))
    }

    private fun launchMackDex() {
        val i = context.packageManager.getLaunchIntentForPackage(MackDexChip.PACKAGE)
        if (i != null) context.startActivity(i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
    }
}
