package io.github.mackweb.browser.ui

import android.app.Activity
import android.app.Dialog
import android.content.Context
import android.content.SharedPreferences
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.view.Gravity
import android.view.View
import android.widget.LinearLayout
import android.widget.LinearLayout.LayoutParams
import android.widget.TextView
import androidx.core.content.edit
import androidx.core.view.isVisible
import io.github.mackweb.browser.engine.EngineTab
import io.github.mackweb.browser.engine.PageEntryPoints
import io.github.mackweb.browser.engine.PageTranslate
import io.github.mackweb.browser.engine.ReaderScript
import io.github.mackweb.browser.engine.UrlPolicy
import org.json.JSONException
import org.json.JSONObject
import org.json.JSONTokener
import java.util.Locale

/**
 * "Translate with Google" for the page in front, and its bar: what is being translated into what, show the original, options,
 * close. Never in a private tab: nothing from one is handed to ML Kit, which reports the languages it sees to Google.
 */
class TranslateBar(
    private val context: Context, private val theme: ChromeTheme, private val model: TabsModel, private val prefs: SharedPreferences,
    private val sites: SiteStore, private val profiles: ProfileRepository, private val signals: UiSignals,
) {
    private val kit get() = theme.kit
    private fun dp(v: Int) = context.dpPx(v)
    /** Set by the chrome: a full-screen video or a Picture-in-Picture window has the screen. */
    var covered: () -> Boolean = { false }

    private class Job(val tab: EngineTab, val url: String, val session: Int) {
        var texts: List<String> = emptyList()
        var declared = ""
        var source: String? = null
        var target = ""
        var status = "Reading the page…"
        var run: MlKitTranslator.Run? = null
        var finished = false
        var original = false
    }

    /** Tab id to its translation. */
    private val jobs = HashMap<Int, Job>()
    private var sessions = 0
    private var dialog: Dialog? = null

    /** Created on first use only, and only after consent: that is what starts ML Kit. */
    private val translator by lazy { MlKitTranslator(context) }

    private var consented: Boolean
        get() = prefs.getBoolean(PrefKeys.TRANSLATE_CONSENT, false)
        set(v) { prefs.edit { putBoolean(PrefKeys.TRANSLATE_CONSENT, v) } }
    private var wifiOnly: Boolean
        get() = prefs.getBoolean(PrefKeys.TRANSLATE_WIFI_ONLY, true)
        set(v) { prefs.edit { putBoolean(PrefKeys.TRANSLATE_WIFI_ONLY, v) } }
    private var target: String
        get() = PageTranslate.target(prefs.getString(PrefKeys.TRANSLATE_TARGET, null), Locale.getDefault().language, MlKitTranslator.languages)
        set(v) { prefs.edit { putString(PrefKeys.TRANSLATE_TARGET, v) } }

    private fun name(language: String) = Locale(language).getDisplayLanguage(Locale.ENGLISH).ifEmpty { language }

    // ---- the bar ----

    private val buttons = ArrayList<TextView>()
    private fun button(label: String, description: String, onClick: () -> Unit) = TextView(context).apply {
        text = label; contentDescription = description; textSize = 14f; gravity = Gravity.CENTER; minWidth = dp(44); setPadding(dp(8), 0, dp(8), 0)
        isClickable = true; isFocusable = true; setOnClickListener { onClick() }
    }.also { buttons += it }

    private val label = TextView(context).apply { textSize = 13f; maxLines = 2; gravity = Gravity.CENTER_VERTICAL; setPadding(dp(4), 0, dp(4), 0) }
    private val original = button("Original", "Show the original text") { toggleOriginal() }
    private val options = button("Options", "Translation options") { showOptions() }
    private val close = button("✕", "Close translation") { model.current?.let { leave(it) } }

    val view = LinearLayout(context).apply {
        gravity = Gravity.CENTER_VERTICAL; setPadding(dp(8), dp(2), dp(8), dp(2)); isVisible = false
        addView(label, LayoutParams(0, dp(44), 1f))
        for (b in listOf(original, options, close)) addView(b, LayoutParams(LayoutParams.WRAP_CONTENT, dp(44)))
    }
    val isVisible get() = view.isVisible

    fun restyle() {
        view.setBackgroundColor(kit.surfaceChrome)
        label.setTextColor(kit.ink)
        buttons.forEach { it.setTextColor(kit.ink); it.background = pressFeedback(context) }
    }

    /** Called whenever the tab in front or its page may have changed. */
    fun sync() {
        val job = model.current?.let { jobs[it.id] }?.takeIf { alive(it) }
        view.isVisible = job != null && !covered()
        if (job == null) return
        label.text = job.status; label.contentDescription = job.status
        original.isVisible = job.run != null
        original.text = if (job.original) "Translation" else "Original"
        original.contentDescription = if (job.original) "Show the translation" else "Show the original text"
    }

    // ---- entry points ----

    private fun usable(tab: EngineTab) = !tab.isPrivate && !tab.isSleeping && PageEntryPoints.isWebPage(tab.url, tab.isErrorPage)
    private fun never(host: String) = sites.perm(host, SiteStore.TRANSLATE, Perm.ASK) == Perm.BLOCK

    /** The row of both menus; none on a private tab. */
    fun rows(): List<PageMenuRow> {
        val tab = model.current?.takeIf { usable(it) } ?: return emptyList()
        val off = never(UrlPolicy.hostOf(tab.url))
        return listOf(PageMenuRow("translate", if (off) "Translate with Google (off for this site)" else "Translate with Google", true) { open() })
    }

    private fun open() {
        val tab = model.current?.takeIf { usable(it) } ?: return
        val host = UrlPolicy.hostOf(tab.url)
        when {
            jobs[tab.id]?.let { alive(it) } == true -> showOptions()
            never(host) -> ask("Translation is off for this site", "You chose never to translate $host.", "Allow again") {
                sites.setPerm(host, SiteStore.TRANSLATE, Perm.ASK, false); open()
            }
            !consented -> ask("Translate with Google", DISCLOSURE, "Agree and translate") { consented = true; open() }
            else -> start(tab)
        }
    }

    private fun alive(job: Job) = jobs[job.tab.id] === job && !job.tab.isPrivate && ReaderScript.samePage(job.url, job.tab.url)
    /** True while a question about [job] may be put: its page is still the one in front. */
    private fun inFront(job: Job) = alive(job) && model.current === job.tab && canShow()
    private fun canShow() = (context as? Activity)?.let { !it.isFinishing && !it.isDestroyed } != false

    private fun status(job: Job, text: String) { job.status = text; sync() }

    private fun start(tab: EngineTab, source: String? = null, into: String? = null) {
        forget(tab)
        val job = Job(tab, tab.url, ++sessions)
        job.source = source; job.target = into ?: target
        jobs[tab.id] = job
        sync()
        tab.evaluate(PageTranslate.collect(job.session)) { answer ->
            if (!alive(job)) return@evaluate
            val page = decode(answer)
            if (page == null || page.second.isEmpty()) { drop(job); signals.toast("No text to translate on this page"); return@evaluate }
            job.declared = page.first; job.texts = page.second
            if (job.source != null) prepare(job) else translator.identify(PageTranslate.sample(job.texts)) { found ->
                if (!alive(job)) return@identify
                job.source = PageTranslate.source(found, job.declared, MlKitTranslator.languages)
                if (job.source != null) prepare(job)
                else chooseLanguage(job, "What language is this page in?") { job.source = it; prepare(job) }
            }
        }
    }

    /** The page's answer (a JSON string holding JSON) as declared language and texts, capped again: the page could have made it up. */
    private fun decode(answer: String?): Pair<String, List<String>>? = try {
        val json = (answer?.let { JSONTokener(it).nextValue() } as? String)?.let { JSONObject(it) }
        json?.getJSONArray("texts")?.let { texts ->
            json.optString("lang").take(35) to List(minOf(texts.length(), PageTranslate.MAX_BLOCKS)) { texts.getString(it).take(PageTranslate.MAX_BLOCK_CHARS) }
        }
    } catch (_: JSONException) { null }

    private fun prepare(job: Job) {
        val source = job.source ?: return
        if (source == job.target) {
            ask(job, "Already in ${name(source)}", "This page looks like it is already in ${name(source)}.", "Choose another language") {
                chooseLanguage(job, "Translate into") { job.target = it; prepare(job) }
            }
            return
        }
        status(job, "Checking language models…")
        translator.downloaded { have ->
            if (!alive(job)) return@downloaded
            if (have == null) { drop(job); signals.toast("Translation is not available"); return@downloaded }
            val needed = PageTranslate.needed(source, job.target, have)
            if (needed.isEmpty()) translate(job) else askDownload(job, needed)
        }
    }

    private fun askDownload(job: Job, needed: List<String>) {
        if (!inFront(job)) { drop(job); return }
        val mobile = StyledDialog.check(context, kit, "Also use mobile data").apply { isChecked = !wifiOnly; isVisible = !onWifi() }
        val list = needed.joinToString("\n") { "${name(it)}: about ${PageTranslate.MODEL_MB} MB" }
        dialog = StyledDialog.show(
            context, kit, "Download to translate?", "$list\n\nDownloaded once from Google, then kept on this device. You can delete models in Settings.",
            content = mobile, positive = "Download", onDecline = { drop(job) },
        ) {
            val onlyWifi = !mobile.isChecked
            if (onlyWifi && !onWifi()) { drop(job); signals.toast("Not on Wi-Fi. Connect, or tick Also use mobile data") }
            else download(job, needed, onlyWifi)
        }
    }

    private fun download(job: Job, left: List<String>, onlyWifi: Boolean) {
        val language = left.firstOrNull() ?: return translate(job)
        status(job, "Downloading ${name(language)}, about ${PageTranslate.MODEL_MB} MB…")
        translator.download(language, onlyWifi) { ok ->
            if (!alive(job)) return@download
            if (ok) download(job, left.drop(1), onlyWifi) else { drop(job); signals.toast("The language model could not be downloaded") }
        }
    }

    @android.annotation.SuppressLint("MissingPermission") // ACCESS_NETWORK_STATE is in the app manifest
    private fun onWifi(): Boolean {
        val network = context.getSystemService(ConnectivityManager::class.java) ?: return false
        return network.getNetworkCapabilities(network.activeNetwork)?.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) == true
    }

    private fun translate(job: Job) {
        val run = translator.open(job.source ?: return, job.target)
        job.run = run
        val pair = "${name(job.source!!)} → ${name(job.target)}"
        val batch = ArrayList<String?>(PageTranslate.BATCH)
        var translated = 0
        fun step(i: Int) {
            if (!alive(job)) return
            if (i == job.texts.size) {
                job.finished = true
                if (translated == 0) { drop(job); signals.toast("This page could not be translated") }
                else status(job, "$pair · Translated by Google Translate")
                return
            }
            status(job, "$pair · ${i * 100 / job.texts.size}% · Google Translate")
            run.translate(job.texts[i]) { result ->
                batch.add(result); if (result != null) translated++
                if (batch.size == PageTranslate.BATCH || i == job.texts.lastIndex) {
                    val from = i + 1 - batch.size
                    job.tab.evaluate(PageTranslate.apply(job.session, from, batch, !job.original)) { if (it == "false") drop(job) }
                    batch.clear()
                }
                step(i + 1)
            }
        }
        step(0)
    }

    // ---- showing the original, options, leaving ----

    private fun toggleOriginal() {
        val tab = model.current ?: return
        val job = jobs[tab.id]?.takeIf { alive(it) && it.run != null } ?: return
        job.original = !job.original
        tab.evaluate(PageTranslate.show(job.session, job.original)) { answer ->
            if (answer == "false" && job.finished) { drop(job); signals.toast("The page has changed. Translate it again") }
        }
        sync()
    }

    private fun showOptions() {
        val tab = model.current ?: return
        val job = jobs[tab.id]?.takeIf { alive(it) } ?: return
        if (job.run == null) return
        val host = UrlPolicy.hostOf(job.url)
        val col = LinearLayout(context).apply { orientation = LinearLayout.VERTICAL }
        var shown: Dialog? = null
        fun entry(title: String, sub: String?, action: () -> Unit) = col.addView(kit.row(null, title, sub, kit.icon("chevron", kit.faint, 18)) { shown?.dismiss(); action() })
        entry("Translate into", name(job.target)) { chooseLanguage(job, "Translate into") { target = it; restart(job, job.source, it) } }
        entry("Page language", job.source?.let { name(it) }) { chooseLanguage(job, "What language is this page in?") { restart(job, it, job.target) } }
        entry("Translate again", "For text that has appeared since") { restart(job, job.source, job.target) }
        if (!profiles.isGuest) entry("Never translate this site", host) { sites.setPerm(host, SiteStore.TRANSLATE, Perm.BLOCK, false); leave(job.tab) }
        shown = StyledDialog.choices(context, kit, "Translation", content = col, buttons = listOf(StyledDialog.Btn("Close")))
        dialog = shown
    }

    private fun restart(job: Job, source: String?, into: String) { if (alive(job) && usable(job.tab)) start(job.tab, source, into) }

    /** A list of every language. For a [job] that is waiting on the answer, closing it without one ends the job. */
    private fun chooseLanguage(job: Job?, title: String, picked: (String) -> Unit) {
        if (if (job != null) !inFront(job) else !canShow()) { job?.let { drop(it) }; return }
        val col = LinearLayout(context).apply { orientation = LinearLayout.VERTICAL }
        var shown: Dialog? = null
        // A local flag: the next question may already be up when this dialog's dismissal is delivered.
        var answered = false
        MlKitTranslator.languages.sortedBy { name(it) }.forEach { code ->
            col.addView(kit.row(null, name(code), onClick = { answered = true; shown?.dismiss(); picked(code) }))
        }
        shown = StyledDialog.choices(context, kit, title, content = col, buttons = listOf(StyledDialog.Btn("Cancel")))
        if (job != null && job.run == null) shown.setOnDismissListener { if (!answered) drop(job) }
        dialog = shown
    }

    private fun ask(job: Job, title: String, message: String, positive: String, yes: () -> Unit) {
        if (!inFront(job)) { drop(job); return }
        dialog = StyledDialog.show(context, kit, title, message, positive = positive, onDecline = { drop(job) }) { yes() }
    }

    private fun ask(title: String, message: String, positive: String, yes: () -> Unit) {
        dialog = StyledDialog.show(context, kit, title, message, positive = positive, consent = true) { yes() }
    }

    /** ✕ and "Never": put the original text back and forget the translation. */
    private fun leave(tab: EngineTab) {
        jobs[tab.id]?.takeIf { it.run != null && alive(it) }?.let { tab.runScript(PageTranslate.show(it.session, true)) }
        forget(tab)
    }

    private fun drop(job: Job) { if (jobs[job.tab.id] === job) forget(job.tab) }

    fun forget(tab: EngineTab) {
        jobs.remove(tab.id)?.run?.close()
        sync()
    }

    /** A tab started loading a page: whatever was translated is gone. */
    fun onPageStarted(tab: EngineTab) = forget(tab)

    /** An address change without a load (a single-page site). A jump within the page keeps the translation. */
    fun onUrlChanged(tab: EngineTab, url: String) {
        if (jobs[tab.id]?.let { !ReaderScript.samePage(it.url, url) } == true) forget(tab)
    }

    /** Leaving Mack or locking: a dialog is a window of its own and would stay above the lock screen. */
    fun dismiss() { dialog?.dismiss(); dialog = null }

    /** The activity is going: each translator holds a model in memory, and nothing more may be asked of the pages. */
    fun close() {
        dismiss()
        jobs.values.forEach { it.run?.close() }
        jobs.clear()
    }

    // ---- Settings > Privacy & Shields > Translate pages ----

    fun showSettings() {
        dismiss()
        val col = LinearLayout(context).apply { orientation = LinearLayout.VERTICAL }
        fun reopen() { showSettings() }
        col.addView(kit.row(null, "Translate into", name(target), kit.icon("chevron", kit.faint, 18)) { dismiss(); chooseLanguage(null, "Translate into") { target = it; reopen() } })
        col.addView(kit.toggleRow("Download models on Wi-Fi only", "Each language is about ${PageTranslate.MODEL_MB} MB", wifiOnly, { wifiOnly = it }))
        col.addView(kit.section("Downloaded languages"))
        val models = LinearLayout(context).apply { orientation = LinearLayout.VERTICAL }
        col.addView(models)
        fun note(text: String) = kit.text(text, 12.5f, kit.mute).apply { setPadding(dp(12), dp(6), dp(12), dp(6)) }
        if (!consented) models.addView(note("None. Translation has not been used yet."))
        else translator.downloaded { have ->
            models.removeAllViews()
            val languages = have.orEmpty().filter { it != PageTranslate.BUILT_IN }.sortedBy { name(it) }
            if (languages.isEmpty()) models.addView(note("None."))
            languages.forEach { code ->
                models.addView(kit.row(null, name(code), "About ${PageTranslate.MODEL_MB} MB", kit.smallButton("Delete", danger = true) { dismiss(); translator.delete(code) { reopen() } }))
            }
        }
        val blocked = sites.hosts().filter { never(it) }
        if (blocked.isNotEmpty()) col.addView(kit.section("Never translate"))
        blocked.forEach { host -> col.addView(kit.row(null, host, trailing = kit.smallButton("Allow") { sites.setPerm(host, SiteStore.TRANSLATE, Perm.ASK, false); dismiss(); reopen() })) }
        col.addView(kit.section("About"))
        col.addView(note(DISCLOSURE))
        col.addView(note(DISCLAIMER))
        val off = StyledDialog.Btn("Turn translation off", StyledDialog.Btn.Kind.DANGER) { turnOff() }
        dialog = StyledDialog.choices(context, kit, "Translate pages", content = col, buttons = listOfNotNull(StyledDialog.Btn("Close"), off.takeIf { consented }))
    }

    /** Takes the agreement back and deletes the models. The library stays loaded until Mack is closed. */
    private fun turnOff() {
        jobs.values.map { it.tab }.forEach { leave(it) }
        translator.downloaded { have -> have.orEmpty().filter { it != PageTranslate.BUILT_IN }.forEach { translator.delete(it) {} } }
        consented = false
        signals.toast("Translation is off. Close Mack to unload the translator")
    }

    private companion object {
        const val DISCLOSURE = "Pages are translated on this device by Google's ML Kit, which is closed source. The page's text is not sent " +
            "anywhere. ML Kit does send Google information about your device and Mack, an installation identifier, performance and error " +
            "figures and the languages involved, and it offers no switch for that. Not available in private tabs."
        const val DISCLAIMER = "THIS SERVICE MAY CONTAIN TRANSLATIONS POWERED BY GOOGLE. GOOGLE DISCLAIMS ALL WARRANTIES RELATED TO THE " +
            "TRANSLATIONS, EXPRESS OR IMPLIED, INCLUDING ANY WARRANTIES OF ACCURACY, RELIABILITY, AND ANY IMPLIED WARRANTIES OF " +
            "MERCHANTABILITY, FITNESS FOR A PARTICULAR PURPOSE AND NONINFRINGEMENT."
    }
}
