package io.github.mackweb.browser.ui

import io.github.mackweb.browser.engine.AskWhere
import io.github.mackweb.browser.engine.ByteFormat
import io.github.mackweb.browser.engine.DownloadFlyoutText
import io.github.mackweb.browser.engine.DownloadStage
import io.github.mackweb.browser.engine.DownloadStages
import io.github.mackweb.browser.engine.DownloadState
import io.github.mackweb.browser.engine.Profiles
import org.json.JSONArray
import org.json.JSONObject

/** Which store a download record lives in, who may see it, and when a private one is forgotten. Pure rules. */
object DownloadScope {
    /** The [BrowserStore] suffix of a normal (not private) engine profile. */
    fun suffix(engineProfile: String) = if (engineProfile == Profiles.DEFAULT) "" else "_" + engineProfile.removePrefix("p_")

    /**
     * Whether a row is listed: a private download only while a private tab of its own profile is in front. A Guest window is private
     * as a whole ([guestWindow]), its Downloads page included.
     */
    fun visible(priv: Boolean, profile: String, frontPrivate: Boolean, frontProfile: String?, guestWindow: Boolean) =
        !priv || (guestWindow && profile == Profiles.PRIVATE) || (frontPrivate && frontProfile == profile)

    /**
     * True when the private session of engine profile [profile] is over: the Guest's when the window is no longer a Guest's, another
     * one when it has no private tab left. While the lock may be holding tabs out of sight ([lockOn]) that cannot be told from here.
     */
    fun sessionOver(profile: String, openPrivateProfiles: Set<String>, guestWindow: Boolean, lockOn: Boolean) =
        if (profile == Profiles.PRIVATE) !guestWindow else !lockOn && profile !in openPrivateProfiles
}

/**
 * The Start Pages' live downloads state and the messages their Turbo panel may send. Pure rules, no Android.
 *
 * **Browser to page**: the object `downloads` inside the Material You `my` message, and by itself as `{"type":"dl","downloads":{...}}`
 * while a page is watching:
 * ```
 * "downloads": {
 *   "active": [ { "id": "1766800000000123", "name": "ubuntu.iso", "stage": "downloading",   // queued | connecting | downloading | saving | paused | waiting
 *                 "pct": 38, "fill": 38.4,            // null when the size is unknown
 *                 "done": "38.4 MB", "total": "100 MB", "speed": "3.8 MB/s", "left": "16 s left", "conns": 8,
 *                 "note": "", "can": ["pause", "cancel"] } ],
 *   "recent": [ { "id": "...", "name": "notes.pdf", "stage": "done", "size": "2.10 MB", "at": 1766800000000, "note": "", "expired": false, "can": ["open"] } ],
 *   "running": 1, "paused": 0, "more": 0,              // counts over the whole list; `more` = active rows beyond the first eight
 *   "wifiOnly": false, "ask": true, "max": 2, "maxChoices": [1, 2, 3, 4]
 * }
 * ```
 * A page never gets a web address, a file path or a content URI: only the name, formatted figures and an opaque id.
 *
 * **Page to browser**: `dl:pause:<id>`, `dl:resume:<id>`, `dl:cancel:<id>`, `dl:retry:<id>`, `dl:open:<id>`, `dl:pauseall`,
 * `dl:wifi:on|off`, `dl:ask:on|off`, `dl:max:<1..4>`, `dl:watch:on|off`. An id must be all digits and must name a download this tab may
 * see ([visibleTo]) whose state allows the action ([can]); anything else is dropped.
 */
object DownloadsPayload {
    const val MAX_ACTIVE = 8
    const val MAX_RECENT = 5
    val MAX_CHOICES = listOf(1, 2, 3, 4)

    /** One download as the rules need it; built from [DownloadController.Row] by [DownloadsBridge]. */
    data class Item(
        val id: Long, val name: String, val kind: String, val state: DownloadState, val stage: DownloadStage, val done: Long, val total: Long,
        val bytesPerSecond: Double = 0.0, val threads: Int = 0, val error: String? = null, val priv: Boolean = false, val profile: String = "default",
        val hasFile: Boolean = false, val linkExpired: Boolean = false,
    )

    enum class Verb { PAUSE, RESUME, CANCEL, RETRY, OPEN }

    sealed interface Msg {
        data class Act(val verb: Verb, val id: Long) : Msg
        data class Wifi(val on: Boolean) : Msg
        data class Ask(val on: Boolean) : Msg
        data class Max(val n: Int) : Msg
        data class Watch(val on: Boolean) : Msg
        object PauseAll : Msg
    }

    /** How a row's words are said. The default is the English the rules are written in; the app passes its own language ([DownloadsBridge.wording]). */
    interface Wording {
        fun note(english: String): String = english
        fun left(seconds: Long): String = DownloadFlyoutText.timeLeft(seconds)
        fun size(bytes: Long): String = AskWhere.sizeLabel(bytes)

        companion object { val ENGLISH = object : Wording {} }
    }

    private val ACT = Regex("^dl:(pause|resume|cancel|retry|open):([0-9]{1,19})$")
    private val FLAG = Regex("^dl:(wifi|ask|watch):(on|off)$")
    private val MAX = Regex("^dl:max:([1-4])$")

    /** The message, or null for anything that is not exactly one of the forms above (signs, spaces, paths, addresses, extra parts). */
    fun parse(message: String): Msg? {
        if (message.length > 40) return null
        if (message == "dl:pauseall") return Msg.PauseAll
        ACT.matchEntire(message)?.let { m -> val id = m.groupValues[2].toLongOrNull() ?: return null; return Msg.Act(Verb.valueOf(m.groupValues[1].uppercase()), id) }
        FLAG.matchEntire(message)?.let { m ->
            val on = m.groupValues[2] == "on"
            return when (m.groupValues[1]) { "wifi" -> Msg.Wifi(on); "ask" -> Msg.Ask(on); else -> Msg.Watch(on) }
        }
        MAX.matchEntire(message)?.let { return Msg.Max(it.groupValues[1].toInt()) }
        return null
    }

    /**
     * What a Start Page in this tab may see: the profile's own downloads, and a private tab's downloads only on a private tab of the same
     * engine profile. A normal tab's page never learns that a private download exists.
     */
    fun visibleTo(items: List<Item>, tabPrivate: Boolean, tabProfile: String): List<Item> = items.filter { !it.priv || (tabPrivate && it.profile == tabProfile) }

    /** Held by the network watcher ("Waiting for Wi-Fi", "Waiting for network"): paused, and it continues by itself. */
    fun waiting(i: Item) = i.stage == DownloadStage.PAUSED && i.error?.startsWith("Waiting for") == true

    /** What may be done to [i] right now; the same rules [DownloadController] applies. */
    fun can(i: Item): List<Verb> = when (i.stage) {
        DownloadStage.QUEUED, DownloadStage.PROBING, DownloadStage.DOWNLOADING -> if (i.kind == "http") listOf(Verb.PAUSE, Verb.CANCEL) else listOf(Verb.CANCEL)
        DownloadStage.SAVING -> emptyList()
        DownloadStage.PAUSED -> if (i.kind == "http") listOf(Verb.RESUME, Verb.CANCEL) else listOf(Verb.CANCEL)
        DownloadStage.FAILED -> if (i.kind == "http" && !i.linkExpired) listOf(Verb.RETRY) else emptyList()   // an expired link needs a new address: that is done on the Downloads page
        DownloadStage.COMPLETED -> if (i.hasFile) listOf(Verb.OPEN) else emptyList()
        DownloadStage.CANCELED -> emptyList()
    }

    /** The download [act] names, when this tab may see it and its state allows the action; otherwise null. */
    fun target(act: Msg.Act, visible: List<Item>): Item? = visible.firstOrNull { it.id == act.id }?.takeIf { act.verb in can(it) }

    private fun isActive(i: Item) = i.stage != DownloadStage.COMPLETED && i.stage != DownloadStage.FAILED && i.stage != DownloadStage.CANCELED
    private fun stageName(i: Item) = when (i.stage) {
        DownloadStage.QUEUED -> "queued"; DownloadStage.PROBING -> "connecting"; DownloadStage.DOWNLOADING -> "downloading"; DownloadStage.SAVING -> "saving"
        DownloadStage.PAUSED -> if (waiting(i)) "waiting" else "paused"
        DownloadStage.COMPLETED -> "done"; DownloadStage.FAILED -> "failed"; DownloadStage.CANCELED -> "canceled"
    }
    private fun note(i: Item): String = when {
        waiting(i) -> if (i.error!!.startsWith("Waiting for Wi-Fi")) "Waiting for Wi-Fi" else "Waiting for network"
        i.stage == DownloadStage.FAILED && i.linkExpired -> "Link expired"
        i.stage == DownloadStage.FAILED -> DownloadFlyoutText.friendlyError(i.error) ?: "Download failed"
        else -> ""
    }
    private fun cans(i: Item) = JSONArray().also { a -> can(i).forEach { a.put(it.name.lowercase()) } }
    private fun name(i: Item) = i.name.take(200)

    private fun active(i: Item, say: Wording): JSONObject {
        val pct = DownloadStages.percentDone(i.done, i.total)
        val moving = i.stage == DownloadStage.DOWNLOADING
        return JSONObject().put("id", i.id.toString()).put("name", name(i)).put("stage", stageName(i))
            .put("pct", pct ?: JSONObject.NULL)
            .put("fill", if (pct == null) JSONObject.NULL else (i.done.coerceIn(0L, i.total) * 1000 / i.total) / 10.0)
            .put("done", ByteFormat.size(i.done.coerceAtLeast(0L))).put("total", if (i.total > 0) ByteFormat.size(i.total) else JSONObject.NULL)
            .put("speed", if (moving) DownloadFlyoutText.speed(i.bytesPerSecond) else "")
            .put("left", if (moving && i.total > i.done && i.bytesPerSecond >= 1.0) say.left(((i.total - i.done) / i.bytesPerSecond).toLong().coerceAtLeast(1)) else "")
            .put("conns", if (moving) i.threads.coerceIn(0, 32) else 0)
            .put("note", say.note(note(i))).put("can", cans(i))
    }
    private fun recent(i: Item, now: Long, say: Wording): JSONObject = JSONObject().put("id", i.id.toString()).put("name", name(i)).put("stage", stageName(i))
        .put("size", if (i.stage == DownloadStage.COMPLETED) say.size(maxOf(i.done, i.total)) else "")
        .put("at", (i.id / 1000).takeIf { it in 1_500_000_000_000L..(now + 60_000L) } ?: 0L)   // ids are made from the start time
        .put("note", say.note(note(i))).put("expired", i.stage == DownloadStage.FAILED && i.linkExpired).put("can", cans(i))

    /** The `downloads` object for one tab. [visible] must already be [visibleTo] that tab. Newest first. */
    fun json(visible: List<Item>, wifiOnly: Boolean, ask: Boolean, max: Int, now: Long, say: Wording = Wording.ENGLISH): JSONObject {
        val sorted = visible.sortedByDescending { it.id }
        val act = sorted.filter(::isActive)
        val rec = sorted.filter { it.stage == DownloadStage.COMPLETED || it.stage == DownloadStage.FAILED }
        return JSONObject()
            .put("active", JSONArray().also { a -> act.take(MAX_ACTIVE).forEach { a.put(active(it, say)) } })
            .put("recent", JSONArray().also { a -> rec.take(MAX_RECENT).forEach { a.put(recent(it, now, say)) } })
            .put("running", act.count { it.stage == DownloadStage.PROBING || it.stage == DownloadStage.DOWNLOADING || it.stage == DownloadStage.SAVING })
            .put("paused", act.count { it.stage == DownloadStage.PAUSED })
            .put("more", (act.size - MAX_ACTIVE).coerceAtLeast(0))
            .put("wifiOnly", wifiOnly).put("ask", ask).put("max", max.coerceIn(1, 4)).put("maxChoices", JSONArray(MAX_CHOICES))
    }

    /** Changes only when a row appears, leaves or changes stage, or a setting changes: never with progress. Decides when a page that is not watching is told. */
    fun signature(visible: List<Item>, wifiOnly: Boolean, ask: Boolean, max: Int): String =
        visible.sortedByDescending { it.id }.joinToString(",") { "${it.id}:${stageName(it)}:${can(it).size}" } + "|$wifiOnly|$ask|$max"

    /** True while a watching page needs fresh numbers. */
    fun moving(visible: List<Item>) = visible.any { DownloadStages.isMoving(it.stage) }
}
