package io.github.mackweb.browser.ui

import android.content.Context
import android.content.Intent
import android.content.SharedPreferences
import android.net.Uri
import android.provider.Settings
import android.view.ViewGroup
import android.widget.LinearLayout
import io.github.mackweb.browser.engine.GpcInfo
import io.github.mackweb.browser.engine.HelperState
import io.github.mackweb.browser.engine.InternalPage
import io.github.mackweb.browser.engine.MackDexChip
import io.github.mackweb.browser.engine.MackDexModal
import io.github.mackweb.browser.engine.PermState
import io.github.mackweb.browser.engine.PermissionChip
import io.github.mackweb.browser.engine.StartChip
import org.json.JSONObject

/** Answers the `chip:*` messages of both Start Pages. */
interface ChipHandler { fun handle(message: String): Boolean }

/** Remembers which permissions Android has permanently denied for Mack (needed to tell "asks first" from "blocked"). */
interface AskedStore { fun asked(key: String): Boolean; fun setAsked(key: String, value: Boolean) }
class PrefsAskedStore(private val prefs: SharedPreferences) : AskedStore {
    override fun asked(key: String) = prefs.getBoolean(key, false)
    override fun setAsked(key: String, value: Boolean) { if (value) prefs.edit().putBoolean(key, true).apply() else prefs.edit().remove(key).apply() }
}

/** The live state of the four chips, read fresh from Android each time (so a change made in Android Settings shows up on the next refresh). */
class ChipStates(private val host: BrowserHost, private val asked: AskedStore, private val helper: () -> HelperState) {
    class Device(val chip: StartChip, val permission: String, val label: String, val noun: String)
    val camera = Device(StartChip.CAMERA, "android.permission.CAMERA", "Camera", "camera")
    val mic = Device(StartChip.MICROPHONE, "android.permission.RECORD_AUDIO", "Microphone", "microphone")
    private fun key(d: Device) = "perm_blocked_" + d.permission

    fun stateOf(d: Device): PermState {
        val granted = host.hasPermission(d.permission)
        // Once granted, forget that we ever asked: if the user later revokes it in Android Settings the prompt can come back.
        if (granted && asked.asked(key(d))) asked.setAsked(key(d), false)
        return PermissionChip.state(granted, asked.asked(key(d)), host.shouldShowRationale(d.permission))
    }
    fun markAsked(d: Device) = asked.setAsked(key(d), true)
    fun clearAsked(d: Device) = asked.setAsked(key(d), false)

    /** `{gpc, camera, mic, mackdex}`, each `{state, label}`: what the pages draw. */
    fun json(): JSONObject {
        fun perm(d: Device) = stateOf(d).let { JSONObject().put("state", it.key).put("label", PermissionChip.label(d.label, it)) }
        val h = helper()
        return JSONObject()
            .put("gpc", JSONObject().put("state", "on").put("label", "GPC on"))
            .put("camera", perm(camera)).put("mic", perm(mic))
            .put("mackdex", JSONObject().put("state", h.key).put("label", MackDexChip.label(h)))
    }
}

/**
 * The one handler behind the GPC, Camera, Microphone and MackDex chips of the Classic and the Material You Start Page (desktop and phone
 * layouts share the same page). The pages only send `chip:<key>` and draw the state this returns; every dialog, permission request and
 * settings route lives here.
 */
class ChipsController(
    private val context: Context,
    private val host: BrowserHost,
    private val prefs: SharedPreferences,
    private val kit: () -> Kit,
    private val helper: () -> HelperState,
    private val workModeActive: () -> Boolean,
    private val openPage: (InternalPage, String?) -> Unit,
    private val openUrl: (String) -> Unit,
    /** Redraws every open Start Page (Classic and Material You) from the current state. */
    private val refresh: () -> Unit,
) : ChipHandler {

    private val states = ChipStates(host, PrefsAskedStore(prefs), helper)
    private val camera = states.camera
    private val mic = states.mic

    fun stateJson(): JSONObject = states.json()

    override fun handle(message: String): Boolean {
        when (StartChip.parse(message) ?: return false) {
            StartChip.GPC -> showGpc()
            StartChip.CAMERA -> tap(camera)
            StartChip.MICROPHONE -> tap(mic)
            StartChip.MACKDEX -> showMackDex()
        }
        return true
    }

    private fun tap(d: ChipStates.Device) = when (states.stateOf(d)) {
        PermState.ASKS_FIRST -> {
            val before = host.shouldShowRationale(d.permission); val t0 = android.os.SystemClock.uptimeMillis()
            host.requestPermission(d.permission) { granted ->
                val instant = android.os.SystemClock.uptimeMillis() - t0 < 350
                if (PermissionChip.deniedForGood(granted, before, host.shouldShowRationale(d.permission), instant)) states.markAsked(d)
                refresh()
            }
        }
        // Blocked: ask Android once more. If it really is permanently denied the answer is instant and the card below opens; if Android shows its
        // dialog after all (the block was lifted, e.g. permissions were reset) the stale "blocked" mark is dropped.
        PermState.BLOCKED -> {
            val t0 = android.os.SystemClock.uptimeMillis()
            host.requestPermission(d.permission) { granted ->
                if (granted) refresh()
                else if (android.os.SystemClock.uptimeMillis() - t0 < 350) showBlocked(d)
                else { states.clearAsked(d); refresh() }
            }
        }
        PermState.READY -> showReady(d)
    }

    fun openAppSettings() {
        context.startActivity(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:" + context.packageName)).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
    }

    private fun showBlocked(d: ChipStates.Device) {
        val k = kit()
        StyledDialog.choices(context, k, "${d.label} is blocked in Android", PermissionChip.blockedNote(d.noun), null, listOf(
            StyledDialog.Btn("Open App Settings", StyledDialog.Btn.Kind.PRIMARY) { openAppSettings() },
            StyledDialog.Btn("Cancel"),
        ))
    }

    private fun showReady(d: ChipStates.Device) {
        val k = kit()
        StyledDialog.choices(context, k, "${d.label} ready", PermissionChip.grantedNote(d.noun), null, listOf(
            StyledDialog.Btn("Site permissions", StyledDialog.Btn.Kind.PRIMARY) { openPage(InternalPage.SETTINGS, "permissions") },
            StyledDialog.Btn("App Settings") { openAppSettings() },
            StyledDialog.Btn("Close"),
        ))
    }

    private fun showGpc() {
        val k = kit()
        val col = LinearLayout(context).apply { orientation = LinearLayout.VERTICAL }
        fun block(head: String, lines: List<String>) {
            col.addView(k.text(head, 12f, k.faint, true).apply { setPadding(0, k.dp(8), 0, k.dp(4)) })
            lines.forEach { col.addView(k.text("\u2022  $it", 13.5f, k.ink).apply { setLineSpacing(0f, 1.12f); setPadding(0, k.dp(2), 0, k.dp(2)) }) }
        }
        block("WHAT MACK DOES", GpcInfo.SENDS)
        block("WHAT IT DOES NOT COVER", GpcInfo.LIMITS)
        StyledDialog.choices(context, k, GpcInfo.TITLE, null, col, listOf(
            StyledDialog.Btn(GpcInfo.SETTINGS_LINK, StyledDialog.Btn.Kind.PRIMARY) { route(GpcInfo.SETTINGS_ROUTE) },
            StyledDialog.Btn("Close"),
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
        m.status?.let { col.addView(k.text(it, 13f, if (state == HelperState.READY) k.accent else k.danger, true).apply { setPadding(0, 0, 0, k.dp(6)) }) }
        m.headline?.let { col.addView(k.text(it, 14.5f, k.ink, true).apply { setLineSpacing(0f, 1.12f); setPadding(0, k.dp(2), 0, k.dp(8)) }) }
        m.bullets.forEach { col.addView(k.text("\u2022  $it", 13.5f, k.mute).apply { setLineSpacing(0f, 1.12f); setPadding(0, k.dp(3), 0, k.dp(3)) }) }
        val primary = when (m.primaryAction) {
            MackDexModal.Action.OPEN_MACKDEX -> StyledDialog.Btn(m.primary, StyledDialog.Btn.Kind.PRIMARY) { launchMackDex() }
            MackDexModal.Action.DOWNLOAD -> StyledDialog.Btn(m.primary, StyledDialog.Btn.Kind.PRIMARY) { openUrl(MackDexChip.DOWNLOAD_URL) }
            MackDexModal.Action.CLOSE -> StyledDialog.Btn(m.primary, StyledDialog.Btn.Kind.PRIMARY)
        }
        StyledDialog.choices(context, k, m.title, null, col, listOf(primary, StyledDialog.Btn(m.secondary)))
    }

    private fun launchMackDex() {
        val i = context.packageManager.getLaunchIntentForPackage(MackDexChip.PACKAGE)
        if (i != null) context.startActivity(i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
    }
}
