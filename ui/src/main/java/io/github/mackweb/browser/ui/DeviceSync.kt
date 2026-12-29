package io.github.mackweb.browser.ui

import android.app.Activity
import android.content.Context
import android.os.Handler
import android.os.Looper
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import androidx.activity.ComponentActivity
import androidx.core.content.edit
import io.github.mackweb.browser.engine.DevicePayload
import io.github.mackweb.browser.engine.DeviceSyncCrypto
import io.github.mackweb.browser.engine.DeviceSyncRules
import io.github.mackweb.browser.engine.EngineTab
import io.github.mackweb.browser.engine.HistoryRemoval
import io.github.mackweb.browser.engine.OpenPage
import io.github.mackweb.browser.engine.PrivateSession
import io.github.mackweb.browser.engine.SentTab
import io.github.mackweb.browser.engine.SyncRetryPolicy
import io.github.mackweb.browser.engine.SyncPage
import org.json.JSONArray
import org.json.JSONObject
import java.security.KeyStore
import java.util.Base64
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey

/**
 * Tabs on the user's other devices, for the active profile: its open tabs, tabs sent between devices and, only if switched on, its
 * history, in files of the profile's own Google Drive app folder that are encrypted with a passphrase. Off until set up. Guests and
 * private tabs take no part. All state is read and written on the main thread; Drive and the key derivation run on [io].
 */
class DeviceSync(
    private val context: Context, private val theme: ChromeTheme, private val session: ProfileSession, private val model: TabsModel,
    private val tabs: TabController, private val signals: UiSignals, private val sharing: () -> Boolean,
) {
    private val state = context.getSharedPreferences(DeviceSyncQueue.PREFS, Context.MODE_PRIVATE)
    /** What still has to reach Drive if this process cannot send it: see [DeviceSyncJob]. */
    private val queue = DeviceSyncQueue(state)
    private val drive = DriveSync { context as? Activity }
    private val remote = DriveAppDataRemote()
    private val main = Handler(Looper.getMainLooper())
    private val profiles get() = session.profiles
    private val kit get() = theme.kit

    /** Draws the settings card and the panel again. */
    var onChanged: () -> Unit = {}

    private fun email() = profiles.active.account?.email?.takeIf { !profiles.isGuest && it.isNotBlank() }
    /** A profile signed in with Google, not a guest. */
    val available get() = email() != null
    private fun k(name: String, id: String = profiles.activeId) = "$id.$name"
    /** Set up for the active profile and the Google account it is signed in with now. */
    val enabled get() = email().let { it != null && state.getString(k("email"), null) == it && state.contains(k("key")) }
    val deviceName get() = state.getString(k("name"), "").orEmpty()
    private val deviceId get() = state.getString(k("device"), "").orEmpty()
    private var withHistory: Boolean
        get() = state.getBoolean(k("history"), false)
        set(v) { state.edit { putBoolean(k("history"), v) } }

    /** The other devices as of the last sync of this run. Kept in memory only. */
    private var found: Pair<String, List<DevicePayload>>? = null
    val others: List<DevicePayload>? get() = found?.takeIf { enabled && it.first == profiles.activeId }?.second

    fun status(): String {
        val t = state.getLong(k("last"), 0L)
        return if (t <= 0L) context.getString(R.string.not_synced_yet) else context.getString(R.string.last_synced, android.text.format.DateUtils.getRelativeTimeSpanString(t, System.currentTimeMillis(), android.text.format.DateUtils.MINUTE_IN_MILLIS))
    }

    // ---- syncing ----

    private var busy = false
    private var again = false
    private var againDeliver = false
    private val waiting = ArrayList<(Boolean, String) -> Unit>()
    private var lastAttempt = HashMap<String, Long>()
    /** A file is being deleted: no sync may start, or go on to write, until that is done. */
    private var closing = false

    /** Mack came to the front, or the profile changed: at most once a minute. */
    fun onOpen() {
        if (!enabled || android.os.SystemClock.elapsedRealtime() - (lastAttempt[profiles.activeId] ?: -MIN_GAP_MS) < MIN_GAP_MS) return
        run(deliver = true)
    }

    /** Mack is being left: the list of open tabs goes up, if it changed. */
    fun onLeave() {
        if (!enabled || closing) return
        val mine = payload()
        // Drive holds exactly this already: an older list that still waits must not replace it.
        if (DeviceCodec.digest(mine) == state.getString(k("digest"), "")) { dropPending(profiles.activeId); return }
        queueRetry(mine) // first: Android may end Mack before the upload below is through
        run(deliver = false)
    }

    private fun queueRetry(mine: DevicePayload = payload()) {
        if (!enabled || closing) return
        val id = profiles.activeId
        val account = email() ?: return
        val key = unwrapKey(id) ?: return
        queue.put(id, account, state.getString(k("salt", id), "").orEmpty(), mine, key, System.currentTimeMillis())
        DeviceSyncJob.schedule(context.applicationContext)
    }

    private fun dropPending(id: String) { queue.drop(id); DeviceSyncJob.cancelIfIdle(context.applicationContext) }

    fun syncNow(done: (Boolean, String) -> Unit) = run(deliver = true, interactive = true, done = done)

    private fun outbox(id: String = profiles.activeId): List<SentTab> = DeviceSyncRules.outbox(
        runCatching { DeviceCodec.outbox(JSONArray(state.getString(k("outbox", id), "[]"))) }.getOrDefault(emptyList()), System.currentTimeMillis())

    private fun seen(id: String): Map<String, Long> = runCatching {
        JSONObject(state.getString(k("seen", id), "{}").orEmpty()).let { o -> o.keys().asSequence().associateWith { o.getLong(it) } }
    }.getOrDefault(emptyMap())

    private fun payload() = DevicePayload(
        deviceId, deviceName, System.currentTimeMillis(),
        DeviceSyncRules.tabs(model.tabs.map { OpenPage(it.title, it.url, it.isPrivate) }),
        outbox(),
        if (withHistory) DeviceSyncRules.history(session.store.history().map { SyncPage(it.title, it.url, it.time) }) else null,
    )

    private fun run(deliver: Boolean, interactive: Boolean = false, done: (Boolean, String) -> Unit = { _, _ -> }) {
        if (!enabled || closing) return done(false, "Tab sync is off")
        if (busy) { again = true; againDeliver = againDeliver || deliver; waiting += done; return }
        val act = window() ?: return done(false, "No window to ask Google for permission in")
        val id = profiles.activeId
        val account = email()!!
        busy = true
        lastAttempt[id] = android.os.SystemClock.elapsedRealtime()
        val finish = { ok: Boolean, msg: String ->
            busy = false
            done(ok, msg)
            onChanged()
            if (again) {
                val next = waiting.toList(); val d = againDeliver
                again = false; againDeliver = false; waiting.clear()
                run(d) { o, m -> next.forEach { it(o, m) } }
            }
        }
        drive.authorize(act, account, interactive) { token, err ->
            if (token == null && err == DriveSync.NEEDS_CONSENT) dropPending(id) // only the user can give it: no tries behind their back
            // Turned off, or another profile, while Google was answering: nothing is read or written.
            if (token == null || !enabled || closing || profiles.activeId != id) { finish(false, err); return@authorize }
            val mine = payload()
            val mark = queue.mark(id)
            val key = unwrapKey(id)
            val salt = runCatching { Base64.getDecoder().decode(state.getString(k("salt", id), "")) }.getOrNull()
            if (key == null || salt == null) { forget(id); finish(false, "This device lost its sync key. Set up tab sync again."); return@authorize }
            val digest = state.getString(k("digest", id), "").orEmpty()
            val uploaded = state.getLong(k("uploaded", id), 0L)
            tabSyncIo.execute {
                val result = runCatching { DeviceRounds.sync(remote, token, salt, key, mine, digest, uploaded, mine.time) }
                // Here, on the sync thread, so a background try cannot send an older list in between. A refused one is not tried again.
                if (result.getOrNull() is DeviceRounds.Result.Done || result.exceptionOrNull()?.let(PendingUploads::outcomeOf) == SyncRetryPolicy.Outcome.REFUSED) {
                    queue.settled(id, mark)
                    DeviceSyncJob.cancelIfIdle(context.applicationContext)
                }
                main.post {
                    result.onSuccess { r ->
                        when (r) {
                            DeviceRounds.Result.Gone -> {
                                // Not when it was set up again while this sync was on its way.
                                if (state.getString(k("salt", id), null) != Base64.getEncoder().encodeToString(salt)) { finish(false, ""); return@onSuccess }
                                forget(id)
                                val m = "Tab sync was turned off: the synced data was deleted from another device"
                                signals.toast(context.accountMessage(m)); finish(false, m)
                            }
                            is DeviceRounds.Result.Done -> {
                                if (!state.contains(k("key", id))) { finish(false, "Tab sync is off"); return@onSuccess }
                                state.edit { putString(k("digest", id), r.digest); putLong(k("last", id), System.currentTimeMillis()); if (r.uploaded) putLong(k("uploaded", id), mine.time) }
                                found = id to r.others
                                if (deliver) receive(id, mine.id, r.others)
                                finish(true, "Synced with your other devices")
                            }
                        }
                    }.onFailure { finish(false, drive.explain(it)) }
                }
            }
        }
    }

    /** Opens what was sent here, in the background. What cannot open now (tab limit, screen share, another profile) waits for the next sync. */
    private fun receive(id: String, me: String, from: List<DevicePayload>) {
        val window = window() ?: return
        if (window.isDestroyed || profiles.activeId != id || profiles.isGuest || sharing()) return
        val now = System.currentTimeMillis()
        val seen = DeviceSyncRules.pruneSeen(seen(id), now).toMutableMap()
        val opened = ArrayList<String>()
        for ((device, sent) in DeviceSyncRules.incoming(from, me, seen, now)) {
            val url = DeviceSyncRules.cleanUrl(sent.url) ?: continue
            tabs.openTab(url, select = false) ?: break
            seen[sent.id] = sent.time
            opened += device.name
        }
        state.edit { putString(k("seen", id), JSONObject().also { o -> seen.forEach { (s, t) -> o.put(s, t) } }.toString()) }
        if (opened.isNotEmpty()) signals.toast(if (opened.size == 1) context.getString(R.string.tab_from_opened, opened[0]) else context.resources.getQuantityString(R.plurals.tabs_from_devices, opened.size, opened.size))
    }

    // ---- send a tab ----

    /** The menu row of a page: nothing for a private tab, a guest, a page that may not travel, or with tab sync off. */
    fun pageRows(tab: EngineTab): List<PageMenuRow> {
        if (tab.isPrivate || !enabled || DeviceSyncRules.cleanUrl(tab.url) == null) return emptyList()
        val title = tab.title; val url = tab.url
        return listOf(PageMenuRow("share", context.getString(R.string.send_to_devices), true) { chooseDevice(title, url) })
    }

    private fun chooseDevice(title: String, url: String) {
        fun show(list: List<DevicePayload>) {
            if (list.isEmpty()) { signals.toast(context.getString(R.string.no_device_toast)); return }
            StyledDialog.choices(context, kit, context.getString(R.string.send_to_devices), context.getString(R.string.send_waits),
                buttons = list.map { d -> StyledDialog.Btn(d.name) { send(d, title, url) } } + StyledDialog.Btn(context.getString(R.string.cancel)))
        }
        others?.takeIf { it.isNotEmpty() }?.let { show(it); return }
        signals.toast(context.getString(R.string.looking_devices))
        syncNow { ok, msg -> if (ok) show(others.orEmpty()) else signals.toast(context.accountMessage(msg)) }
    }

    private fun send(to: DevicePayload, title: String, url: String) {
        if (!enabled) return
        val box = DeviceSyncRules.send(outbox(), to.id, title, url, System.currentTimeMillis()) ?: return
        state.edit { putString(k("outbox"), DeviceCodec.outbox(box).toString()) }
        queueRetry()
        syncNow { ok, _ -> signals.toast(if (ok) context.getString(R.string.sent_to, to.name) else context.getString(R.string.not_sent_yet)) }
    }

    // ---- set up, turn off, delete ----

    /** Android's own consent, then [use] the token on [io] and hand the answer back on the main thread. */
    private fun <T> withDrive(use: (String) -> T, got: (Result<T>) -> Unit) {
        val act = window(); val account = email()
        if (act == null || account == null) { signals.toast(context.getString(R.string.sign_in_first)); got(Result.failure(IllegalStateException("not signed in"))); return }
        drive.authorize(act, account, true) { token, err ->
            if (token == null) { signals.toast(context.accountMessage(err)); got(Result.failure(IllegalStateException(err))); return@authorize }
            tabSyncIo.execute { val r = runCatching { use(token) }; main.post { r.onFailure { signals.toast(context.accountMessage(drive.explain(it))) }; got(r) } }
        }
    }

    fun setUp() {
        signals.toast(context.getString(R.string.looking_drive))
        withDrive({ DeviceRounds.keyFile(remote, it) }) { r -> r.onSuccess { askPassphrase(it) } }
    }

    private fun secretField(hint: String) = StyledDialog.field(context, kit, hint).apply {
        inputType = android.text.InputType.TYPE_CLASS_TEXT or android.text.InputType.TYPE_TEXT_VARIATION_PASSWORD
    }

    private fun askPassphrase(existing: DeviceSyncCrypto.KeyFile?) {
        val id = profiles.activeId; val account = email() ?: return
        val body = android.widget.LinearLayout(context).apply { orientation = android.widget.LinearLayout.VERTICAL }
        fun add(v: android.view.View) = body.addView(v, android.widget.LinearLayout.LayoutParams(-1, -2).apply { topMargin = kit.dp(8) })
        val name = StyledDialog.field(context, kit, context.getString(R.string.device_name), android.os.Build.MODEL.orEmpty())
        val first = secretField(if (existing == null) context.getString(R.string.new_passphrase_hint, DeviceSyncCrypto.MIN_PASSPHRASE) else context.getString(R.string.your_passphrase))
        val second = if (existing == null) secretField(context.getString(R.string.passphrase_again)) else null
        add(name); add(first); second?.let { add(it) }
        val error = kit.text("", 12.5f, kit.danger); add(error)
        var dialog: android.app.Dialog? = null
        if (existing != null) add(kit.smallButton(context.getString(R.string.forgot_passphrase), danger = true) { dialog?.dismiss(); confirmDeleteAll() })
        var working = false
        dialog = StyledDialog.show(context, kit, if (existing == null) context.getString(R.string.create_passphrase) else context.getString(R.string.enter_your_passphrase),
            context.getString(R.string.passphrase_explain),
            content = android.widget.ScrollView(context).apply { addView(body) }, positive = context.getString(R.string.turn_on), autoClose = false) {
            if (working) return@show
            val pass = CharArray(first.text.length).also { first.text.getChars(0, it.size, it, 0) }
            error.text = when {
                existing == null && pass.size < DeviceSyncCrypto.MIN_PASSPHRASE -> context.getString(R.string.passcode_too_short, DeviceSyncCrypto.MIN_PASSPHRASE)
                second != null && second.text.toString() != first.text.toString() -> context.getString(R.string.passphrase_mismatch)
                pass.isEmpty() -> context.getString(R.string.enter_passphrase)
                else -> ""
            }
            if (error.text.isNotEmpty()) { pass.fill('\u0000'); return@show }
            working = true
            error.setTextColor(kit.mute); error.text = context.getString(R.string.working)
            fun fail(m: String) { working = false; error.setTextColor(kit.danger); error.text = m }
            val device = DeviceSyncRules.cleanName(name.text.toString(), android.os.Build.MODEL.orEmpty().ifBlank { "Android" })
            withDrive({ token ->
                try {
                    if (existing != null) DeviceSyncCrypto.unlock(pass, existing)?.let { existing.salt to it }
                    else DeviceSyncCrypto.create(pass).let { (file, key) -> if (DeviceRounds.create(remote, token, file)) file.salt to key else null }
                } finally { pass.fill('\u0000') }
            }) { r ->
                val made = r.getOrNull()
                when {
                    r.isFailure -> fail(context.getString(R.string.drive_unreachable_dot))
                    made == null -> fail(if (existing != null) context.getString(R.string.wrong_passphrase) else context.getString(R.string.sync_race))
                    !save(id, account, device, made.first, made.second) -> fail(context.getString(R.string.key_not_kept))
                    else -> {
                        dialog?.dismiss(); onChanged()
                        if (profiles.activeId == id) syncNow { _, msg -> signals.toast(context.accountMessage(msg)) }
                    }
                }
            }
        }
        dialog.window?.addFlags(android.view.WindowManager.LayoutParams.FLAG_SECURE)
    }

    private fun save(id: String, account: String, name: String, salt: ByteArray, key: ByteArray): Boolean {
        val wrapped = runCatching { PrivateSession.seal(key, deviceKey()) }.getOrNull() ?: return false
        forget(id)
        state.edit {
            putString(k("email", id), account); putString(k("device", id), DeviceSyncRules.randomId()); putString(k("name", id), name)
            putString(k("salt", id), Base64.getEncoder().encodeToString(salt)); putString(k("key", id), Base64.getEncoder().encodeToString(wrapped))
        }
        return true
    }

    private fun unwrapKey(id: String): ByteArray? = unwrap(state, id)

    /** Drops everything this device keeps for profile [id]. Nothing in Drive is touched. */
    fun forget(id: String) {
        queue.forget(id)
        DeviceSyncJob.cancelIfIdle(context.applicationContext)
        if (found?.first == id) found = null
        lastAttempt.remove(id)
    }

    fun rename() = kit.prompt(context.getString(R.string.device_name), deviceName) { n ->
        if (!enabled) return@prompt
        state.edit { putString(k("name"), DeviceSyncRules.cleanName(n, deviceName)) }
        onChanged(); run(deliver = true)
    }

    fun setHistory(on: Boolean) {
        if (!enabled) return
        withHistory = on
        queueRetry() // off leaves Drive even if this sync cannot get there now
        run(deliver = true, interactive = true) { ok, msg -> if (!ok) signals.toast(context.accountMessage(msg)) } // off takes it out of Drive at once
    }

    fun confirmTurnOff() {
        val id = profiles.activeId; val device = deviceId
        StyledDialog.show(context, kit, context.getString(R.string.turn_off_sync_title), context.getString(R.string.turn_off_sync_message), positive = context.getString(R.string.turn_off)) {
            closing = true
            dropPending(id) // no background try may put the file back
            withDrive({ DeviceRounds.removeDevice(remote, it, device) }) { r ->
                closing = false
                if (r.isSuccess) { forget(id); onChanged() }
                else StyledDialog.show(context, kit, context.getString(R.string.turn_off_anyway_title), context.getString(R.string.turn_off_anyway_message), positive = context.getString(R.string.turn_off)) { forget(id); onChanged() }
            }
        }
    }

    fun confirmDeleteAll() {
        val id = profiles.activeId
        StyledDialog.show(context, kit, context.getString(R.string.delete_synced_title), context.getString(R.string.delete_synced_message), positive = context.getString(R.string.delete), danger = true) {
            closing = true
            dropPending(id)
            withDrive({ DeviceRounds.deleteAll(remote, it) }) { r -> closing = false; if (r.isSuccess) { forget(id); onChanged(); signals.toast(context.getString(R.string.synced_deleted)) } }
        }
    }

    fun confirmRemove(device: DevicePayload) {
        StyledDialog.show(context, kit, context.getString(R.string.remove_device_title, device.name), context.getString(R.string.remove_device_message), positive = context.getString(R.string.remove), danger = true) {
            withDrive({ DeviceRounds.removeDevice(remote, it, device.id) }) { r ->
                if (r.isSuccess) { found = found?.let { (p, l) -> p to l.filter { it.id != device.id } }; onChanged() }
            }
        }
    }

    // ---- the settings card ----

    /** The rows under the profile in Settings; null where tab sync is not offered. */
    fun settingsView(): android.view.View? {
        if (!available) return null
        val box = android.widget.LinearLayout(context).apply { orientation = android.widget.LinearLayout.VERTICAL }
        if (!enabled) {
            box.addView(kit.row(kit.icon("device", kit.mute), context.getString(R.string.tabs_other_devices), context.getString(R.string.tab_sync_off_note), kit.smallButton(context.getString(R.string.set_up)) { setUp() }))
            return box
        }
        box.addView(kit.row(kit.icon("device", kit.ink), context.getString(R.string.tab_sync_named, deviceName), status(), kit.smallButton(context.getString(R.string.sync_now), primary = true) { syncNow { _, m -> signals.toast(context.accountMessage(m)) } }))
        box.addView(kit.toggleRow(context.getString(R.string.include_history), context.getString(R.string.include_history_note, DeviceSyncRules.MAX_HISTORY), withHistory, { setHistory(it) }, kit.icon("history", kit.mute)))
        box.addView(kit.text(context.getString(R.string.sent_tab_note), 12f, kit.mute).apply { setPaddingRelative(kit.dp(48), 0, kit.dp(14), kit.dp(4)) })
        val acts = android.widget.LinearLayout(context).apply { setPadding(kit.dp(12), kit.dp(4), kit.dp(12), kit.dp(8)) }
        fun act(v: android.view.View) = acts.addView(v, android.widget.LinearLayout.LayoutParams(-2, -2).apply { marginEnd = kit.dp(6) })
        act(kit.smallButton(context.getString(R.string.rename)) { rename() })
        act(kit.smallButton(context.getString(R.string.turn_off)) { confirmTurnOff() })
        act(kit.smallButton(context.getString(R.string.delete_all), danger = true) { confirmDeleteAll() })
        box.addView(android.widget.HorizontalScrollView(context).apply { isHorizontalScrollBarEnabled = false; addView(acts) })
        return box
    }

    private fun window() = (context as? ComponentActivity ?: GoogleProfileAuth.activityOf(context) as? ComponentActivity)?.takeUnless { it.isFinishing || it.isDestroyed }

    companion object {
        private const val MIN_GAP_MS = 60_000L
        private const val KEYSTORE = "AndroidKeyStore"
        private const val ALIAS = "mack_device_sync"

        /** History of profile [id] was deleted: it must not reach Drive from a list that waits. Needs no window. */
        fun followRemoval(context: Context, id: String, removal: HistoryRemoval) {
            val state = context.getSharedPreferences(DeviceSyncQueue.PREFS, Context.MODE_PRIVATE)
            DeviceSyncQueue(state).follow(id, removal) { unwrap(state, it) }
            DeviceSyncJob.cancelIfIdle(context)
        }

        private fun unwrap(state: android.content.SharedPreferences, id: String): ByteArray? =
            runCatching { PrivateSession.open(Base64.getDecoder().decode(state.getString("$id.key", "")), deviceKey()) }.getOrNull()

        private fun deviceKey(): SecretKey {
            val store = KeyStore.getInstance(KEYSTORE).apply { load(null) }
            (store.getKey(ALIAS, null) as? SecretKey)?.let { return it }
            return KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, KEYSTORE).apply {
                init(KeyGenParameterSpec.Builder(ALIAS, KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT)
                    .setBlockModes(KeyProperties.BLOCK_MODE_GCM).setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE).setKeySize(256).build())
            }.generateKey()
        }
    }
}
