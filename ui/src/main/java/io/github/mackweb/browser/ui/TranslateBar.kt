package io.github.mackweb.browser.ui

import android.app.Activity
import android.app.Dialog
import android.content.Context
import android.content.SharedPreferences
import android.icu.util.ULocale
import android.os.Handler
import android.os.Looper
import android.view.Gravity
import android.view.View
import android.widget.LinearLayout
import android.widget.LinearLayout.LayoutParams
import android.view.textclassifier.TextClassificationManager
import android.view.textclassifier.TextLanguage
import android.widget.TextView
import androidx.core.content.edit
import androidx.core.view.isVisible
import io.github.mackweb.browser.engine.EngineTab
import io.github.mackweb.browser.engine.PageEntryPoints
import io.github.mackweb.browser.engine.PageTranslate
import io.github.mackweb.browser.engine.ReaderScript
import io.github.mackweb.browser.engine.TranslateModels
import io.github.mackweb.browser.engine.UrlPolicy
import org.json.JSONException
import org.json.JSONObject
import org.json.JSONTokener
import java.util.Locale
import kotlin.concurrent.thread

/**
 * "Translate page" for the page in front, and its bar: what is being translated into what, show the original, options, close.
 * The same bar offers a translation when a page says it is in another language. Translation happens on the device
 * ([BergamotTranslator]); language models are downloaded from Mozilla after a question that says how large they are. Never in a
 * private tab.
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
        var status = ""
        var run: BergamotTranslator.Run? = null
        /** Read by the download thread: the user closed the bar, so what is being downloaded for it is no longer wanted. */
        @Volatile var stopped = false
        var finished = false
        var original = false
        /** Finished, with some of the text left untranslated. */
        var partial = false
    }

    /** A finished page in another language, waiting for an answer. */
    private class Offer(val tab: EngineTab, val url: String, val source: String)

    /** Tab id to its translation. */
    private val jobs = HashMap<Int, Job>()
    private val offers = HashMap<Int, Offer>()
    /** Tab id to the site it was told "Not now" for. */
    private val declined = HashMap<Int, String>()
    private var sessions = 0
    private var dialog: Dialog? = null

    private val catalogue by lazy {
        TranslateModels.parse(context.assets.open("translate/catalogue.json").bufferedReader().use { it.readText() })
    }
    private val store by lazy { TranslationModelStore(context) }
    private val translator by lazy { BergamotTranslator(context, catalogue, store) }

    private var wifiOnly: Boolean
        get() = prefs.getBoolean(PrefKeys.TRANSLATE_WIFI_ONLY, true)
        set(v) { prefs.edit { putBoolean(PrefKeys.TRANSLATE_WIFI_ONLY, v) } }
    private var target: String
        get() = PageTranslate.target(prefs.getString(PrefKeys.TRANSLATE_TARGET, null), Locale.getDefault().toLanguageTag(), catalogue.languages)
        set(v) { prefs.edit { putString(PrefKeys.TRANSLATE_TARGET, v) } }
    private var offering: Boolean
        get() = prefs.getBoolean(OFFER_KEY, true)
        set(v) { prefs.edit { putBoolean(OFFER_KEY, v) }; if (!v) { offers.clear(); sync() } }
    private var neverLanguages: Set<String>
        get() = prefs.getStringSet(NEVER_LANGUAGES_KEY, null)?.toSet().orEmpty()
        set(v) { prefs.edit { putStringSet(NEVER_LANGUAGES_KEY, v) } }

    private fun name(language: String): String = Locale.forLanguageTag(language).getDisplayName(context.resources.configuration.locales[0]).ifEmpty { language }
    private fun pair(from: String, to: String) = "${name(from)} → ${name(to)}"
    private fun megabytes(bytes: Long) = context.getString(R.string.megabytes, "${maxOf(1L, (bytes + 500_000) / 1_000_000)}")

    // ---- the bar ----

    private val buttons = ArrayList<TextView>()
    /** [label] 0 is the ✕ button. */
    private fun button(label: Int, description: Int, onClick: () -> Unit) = TextView(context).apply {
        textSize = 14f; gravity = Gravity.CENTER; minWidth = dp(48); setPadding(dp(8), 0, dp(8), 0)
        isClickable = true; isFocusable = true; setOnClickListener { onClick() }; announceAs()
    }.localized { if (label == 0) text = "✕" else setText(label); contentDescription = context.getString(description) }.also { buttons += it }

    private val label = TextView(context).apply { textSize = 13f; maxLines = 2; gravity = Gravity.CENTER_VERTICAL; setPadding(dp(4), 0, dp(4), 0); accessibilityLiveRegion = View.ACCESSIBILITY_LIVE_REGION_POLITE }
    private val retry = button(R.string.retry, R.string.translate_page_again) { translateAgain() }
    private val original = button(R.string.original_text, R.string.show_original) { toggleOriginal() }
    private val options = button(R.string.options_word, R.string.translation_options) { showOptions() }
    private val close = button(0, R.string.close_translation) { model.current?.let { decline(it); leave(it) } }
    private val accept = button(R.string.translate, R.string.translate_this_page) { acceptOffer() }.apply { setTypeface(typeface, android.graphics.Typeface.BOLD) }
    private val notNow = button(R.string.not_now, R.string.not_now_description) { model.current?.let { decline(it); forget(it) } }
    private val neverOffer = button(R.string.never_ellipsis, R.string.stop_offering_description) { showNever() }

    val view = LinearLayout(context).apply {
        gravity = Gravity.CENTER_VERTICAL; setPadding(dp(8), dp(2), dp(8), dp(2)); isVisible = false
        addView(label, LayoutParams(0, dp(48), 1f))
        for (b in listOf(neverOffer, notNow, accept, retry, original, options, close)) addView(b, LayoutParams(LayoutParams.WRAP_CONTENT, dp(48)))
    }
    val isVisible get() = view.isVisible

    fun restyle() {
        view.setBackgroundColor(kit.surfaceChrome)
        label.setTextColor(kit.ink)
        buttons.forEach { it.setTextColor(kit.ink); it.background = pressFeedback(context) }
        accept.setTextColor(kit.accent)
        // A change of language has just put "Original" back on a button that may be offering the translation.
        model.current?.let { jobs[it.id] }?.let { nameOriginal(it.original) }
    }

    /** Called whenever the tab in front or its page may have changed. */
    fun sync() {
        val job = model.current?.let { jobs[it.id] }?.takeIf { alive(it) }
        val offer = if (job == null) offered() else null
        view.isVisible = (job != null || offer != null) && !covered()
        for (b in listOf(accept, notNow)) b.isVisible = offer != null
        neverOffer.isVisible = offer != null && !profiles.isGuest // Guest keeps no "never"
        close.isVisible = job != null
        options.isVisible = job != null
        if (offer != null) {
            val question = context.getString(R.string.translate_from_question, name(offer.source))
            label.text = question; label.contentDescription = question
            accept.contentDescription = context.getString(R.string.translate_page_from_into, name(offer.source), name(target))
            retry.isVisible = false; original.isVisible = false
        }
        if (job == null) return
        label.text = job.status; label.contentDescription = job.status
        retry.isVisible = job.partial
        original.isVisible = job.run != null
        nameOriginal(job.original)
    }

    private fun nameOriginal(shown: Boolean) {
        original.setText(if (shown) R.string.translation_shown else R.string.original_text)
        original.contentDescription = context.getString(if (shown) R.string.show_translation else R.string.show_original)
    }

    // ---- the offer ----

    /** A page finished loading: offer to translate it if it says it is in another language. Only that declaration is read. */
    fun onPageLoaded(tab: EngineTab) {
        if (!offering || !usable(tab) || jobs[tab.id]?.let { alive(it) } == true) return
        val url = tab.url
        tab.evaluate(PageTranslate.DECLARED) { answer ->
            if (!usable(tab) || !ReaderScript.samePage(url, tab.url) || jobs[tab.id] != null) return@evaluate
            val declared = try { answer?.let { JSONTokener(it).nextValue() } as? String } catch (_: JSONException) { null }
            val source = if (PageTranslate.declares(declared)) offerFor(tab, declared) else null
            if (source == null) offers.remove(tab.id) else offers[tab.id] = Offer(tab, url, source)
            sync()
        }
    }

    /** The language to offer [tab]'s page from, when it declares [declared]; null when a rule says not to or it cannot be done. */
    private fun offerFor(tab: EngineTab, declared: String?): String? {
        val host = UrlPolicy.hostOf(tab.url)
        val into = target
        return PageTranslate.offer(
            declared, into, catalogue.languages, neverLanguages,
            enabled = offering, privateTab = tab.isPrivate, neverSite = never(host), declinedHere = declined[tab.id] == host,
        )?.takeIf { catalogue.plan(it, into) != null }
    }

    /** The offer for the page in front, if it still stands: the settings may have changed since it was made. */
    private fun offered(): Offer? {
        val offer = model.current?.let { offers[it.id] } ?: return null
        val stands = usable(offer.tab) && ReaderScript.samePage(offer.url, offer.tab.url) && offerFor(offer.tab, offer.source) != null
        return offer.takeIf { stands }
    }

    private fun decline(tab: EngineTab) { declined[tab.id] = UrlPolicy.hostOf(tab.url) }

    private fun acceptOffer() {
        val offer = offered() ?: return
        start(offer.tab, offer.source) // asks before any download
    }

    private fun showNever() {
        val offer = offered() ?: return
        val host = UrlPolicy.hostOf(offer.url)
        val col = LinearLayout(context).apply { orientation = LinearLayout.VERTICAL }
        var shown: Dialog? = null
        fun entry(title: String, sub: String?, action: () -> Unit) = col.addView(kit.row(null, title, sub) { shown?.dismiss(); action(); forget(offer.tab) })
        entry(context.getString(R.string.never_for_language, name(offer.source)), context.getString(R.string.never_for_language_note, name(offer.source))) { neverLanguages = neverLanguages + offer.source }
        entry(context.getString(R.string.never_for_site), host) { sites.setPerm(host, SiteStore.TRANSLATE, Perm.BLOCK, false) }
        shown = StyledDialog.choices(context, kit, context.getString(R.string.stop_offering), content = col, buttons = listOf(StyledDialog.Btn(context.getString(R.string.cancel))))
        dialog = shown
    }

    // ---- entry points ----

    private fun usable(tab: EngineTab) = !tab.isPrivate && !tab.isSleeping && PageEntryPoints.isWebPage(tab.url, tab.isErrorPage)
    private fun never(host: String) = sites.perm(host, SiteStore.TRANSLATE, Perm.ASK) == Perm.BLOCK

    /** The row of both menus; none on a private tab. */
    fun rows(): List<PageMenuRow> {
        val tab = model.current?.takeIf { usable(it) } ?: return emptyList()
        val off = never(UrlPolicy.hostOf(tab.url))
        return listOf(PageMenuRow("translate", if (off) context.getString(R.string.translate_page_off) else context.getString(R.string.translate_page), true) { open() })
    }

    private fun open() {
        val tab = model.current?.takeIf { usable(it) } ?: return
        val host = UrlPolicy.hostOf(tab.url)
        when {
            jobs[tab.id]?.let { alive(it) } == true -> showOptions()
            never(host) -> ask(context.getString(R.string.translation_off_title), context.getString(R.string.translation_off_message, host), context.getString(R.string.allow_again)) {
                sites.setPerm(host, SiteStore.TRANSLATE, Perm.ASK, false); open()
            }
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
        val job = Job(tab, tab.url, ++sessions).apply { status = context.getString(R.string.reading_page) }
        job.source = source; job.target = into ?: target
        jobs[tab.id] = job
        sync()
        tab.evaluate(PageTranslate.collect(job.session)) { answer ->
            if (!alive(job)) return@evaluate
            val page = decode(answer)
            if (page == null || page.second.isEmpty()) { drop(job); signals.toast(context.getString(R.string.no_text_to_translate)); return@evaluate }
            job.declared = page.first; job.texts = page.second
            fun known(detected: String?) {
                job.source = PageTranslate.source(job.declared, detected, catalogue.languages)
                if (job.source != null) prepare(job)
                else chooseLanguage(job, context.getString(R.string.what_language)) { job.source = it; prepare(job) }
            }
            when {
                job.source != null -> prepare(job)
                PageTranslate.declares(job.declared) -> known(null)
                else -> detect(PageTranslate.sample(job.texts)) { if (alive(job)) known(it) }
            }
        }
    }

    /** The language of [text] as Android's on-device text classifier sees it; [done] runs on the main thread, with null when unsure. */
    private fun detect(text: String, done: (String?) -> Unit) {
        val classifier = context.getSystemService(TextClassificationManager::class.java)?.textClassifier ?: return done(null)
        val main = Handler(Looper.getMainLooper())
        thread(name = "detect-language") {
            val found = try {
                val result = classifier.detectLanguage(TextLanguage.Request.Builder(text).build())
                if (result.localeHypothesisCount == 0) null
                else result.getLocale(0).takeIf { result.getConfidenceScore(it) >= 0.5f }?.let { locale: ULocale -> locale.toLanguageTag() }
            } catch (_: RuntimeException) {
                null // a device may come without a classifier, or with one that refuses
            }
            main.post { done(found) }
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
            ask(job, context.getString(R.string.already_in, name(source)), context.getString(R.string.already_in_message, name(source)), context.getString(R.string.choose_language)) {
                chooseLanguage(job, context.getString(R.string.translate_into)) { job.target = it; prepare(job) }
            }
            return
        }
        val plan = catalogue.plan(source, job.target)
        if (plan == null) { drop(job); signals.toast(context.getString(R.string.cannot_translate_pair, pair(source, job.target))); return }
        val missing = plan.filterNot { store.has(it) }
        if (missing.isEmpty()) translate(job, plan) else askDownload(job, plan, missing)
    }

    private fun askDownload(job: Job, plan: List<TranslateModels.Model>, missing: List<TranslateModels.Model>) {
        if (!inFront(job)) { drop(job); return }
        val mobile = StyledDialog.check(context, kit, context.getString(R.string.also_mobile_data)).apply { isChecked = !wifiOnly; isVisible = !store.onWifi() }
        val list = missing.joinToString("\n") { "${pair(it.from, it.to)}: ${megabytes(it.downloadSize)}" }
        val through = if (plan.size == 2) "\n" + context.getString(R.string.through_english) else ""
        dialog = StyledDialog.show(
            context, kit, context.getString(R.string.download_to_translate),
            "$list\n\n${megabytes(missing.sumOf { it.downloadSize })} from Mozilla (${TranslateModels.HOST}), once, " +
                "using ${megabytes(missing.sumOf { it.diskSize })} on this device. The page's text is not sent anywhere. " +
                "You can delete languages in Settings.$through",
            content = mobile, positive = context.getString(R.string.download), onDecline = { drop(job) },
        ) {
            val onlyWifi = !mobile.isChecked
            if (onlyWifi && !store.onWifi()) { drop(job); signals.toast(context.getString(R.string.not_on_wifi)) }
            else download(job, plan, missing, onlyWifi)
        }
    }

    private fun download(job: Job, plan: List<TranslateModels.Model>, missing: List<TranslateModels.Model>, onlyWifi: Boolean) {
        if (!alive(job)) return
        val total = megabytes(missing.sumOf { it.downloadSize })
        status(job, context.getString(R.string.downloading_models, total))
        store.download(missing, onlyWifi, { job.stopped }, { if (alive(job)) status(job, context.getString(R.string.downloading_of, megabytes(it), total)) }) { outcome ->
            if (!alive(job)) return@download
            val problem = when (outcome) {
                TranslationModelStore.Outcome.DONE -> return@download translate(job, plan)
                TranslationModelStore.Outcome.STOPPED -> null
                TranslationModelStore.Outcome.NOT_ON_WIFI -> context.getString(R.string.stopped_no_wifi)
                TranslationModelStore.Outcome.NO_SPACE -> context.getString(R.string.no_space_models)
                TranslationModelStore.Outcome.FAILED -> context.getString(R.string.models_failed)
            }
            drop(job)
            problem?.let { signals.toast(it) }
        }
    }

    private fun translate(job: Job, plan: List<TranslateModels.Model>) {
        val run = translator.open(plan)
        job.run = run
        val pair = pair(job.source!!, job.target)
        val batch = ArrayList<String?>(PageTranslate.BATCH)
        var translated = 0
        status(job, context.getString(R.string.pair_starting, pair))
        fun step(i: Int) {
            if (!alive(job)) return
            if (i == job.texts.size) {
                job.finished = true
                run.close() // frees the models; the translated text stays with the page
                val end = translatedStatus(pair, translated, job.texts.size) { id, what -> context.getString(id, what) }
                if (end == null) { drop(job); signals.toast(context.getString(R.string.translate_failed)) }
                else { job.partial = translated < job.texts.size; status(job, end) }
                return
            }
            run.translate(job.texts[i]) { result ->
                batch.add(result); if (result != null) translated++
                if (batch.size == PageTranslate.BATCH || i == job.texts.lastIndex) {
                    val from = i + 1 - batch.size
                    job.tab.evaluate(PageTranslate.apply(job.session, from, batch, !job.original)) { if (it == "false") drop(job) }
                    batch.clear()
                    status(job, "$pair · ${(i + 1) * 100 / job.texts.size}%")
                }
                step(i + 1)
            }
        }
        step(0)
    }

    // ---- showing the original, options, leaving ----

    /** Translates a partly translated page again, from the start, with a new engine. */
    private fun translateAgain() {
        val job = model.current?.let { jobs[it.id] }?.takeIf { it.partial } ?: return
        restart(job, job.source, job.target)
    }

    private fun toggleOriginal() {
        val tab = model.current ?: return
        val job = jobs[tab.id]?.takeIf { alive(it) && it.run != null } ?: return
        job.original = !job.original
        tab.evaluate(PageTranslate.show(job.session, job.original)) { answer ->
            if (answer == "false" && job.finished) { drop(job); signals.toast(context.getString(R.string.page_changed)) }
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
        entry(context.getString(R.string.translate_into), name(job.target)) { chooseLanguage(job, context.getString(R.string.translate_into)) { target = it; restart(job, job.source, it) } }
        entry(context.getString(R.string.page_language), job.source?.let { name(it) }) { chooseLanguage(job, context.getString(R.string.what_language)) { restart(job, it, job.target) } }
        entry(context.getString(R.string.translate_again), context.getString(R.string.translate_again_note)) { restart(job, job.source, job.target) }
        if (!profiles.isGuest) entry(context.getString(R.string.never_translate_site), host) { sites.setPerm(host, SiteStore.TRANSLATE, Perm.BLOCK, false); leave(job.tab) }
        shown = StyledDialog.choices(context, kit, context.getString(R.string.translation_shown), content = col, buttons = listOf(StyledDialog.Btn(context.getString(R.string.close_word))))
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
        catalogue.languages.sortedBy { name(it) }.forEach { code ->
            col.addView(kit.row(null, name(code), onClick = { answered = true; shown?.dismiss(); picked(code) }))
        }
        shown = StyledDialog.choices(context, kit, title, content = col, buttons = listOf(StyledDialog.Btn(context.getString(R.string.cancel))))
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

    /** ✕ and "Never": put the original text back, stop a download for it and forget the translation. */
    private fun leave(tab: EngineTab) {
        jobs[tab.id]?.stopped = true
        jobs[tab.id]?.takeIf { it.run != null && alive(it) }?.let { tab.runScript(PageTranslate.show(it.session, true)) }
        forget(tab)
    }

    private fun drop(job: Job) { if (jobs[job.tab.id] === job) forget(job.tab) }

    fun forget(tab: EngineTab) {
        offers.remove(tab.id)
        jobs.remove(tab.id)?.run?.close()
        sync()
    }

    /** A tab started loading a page: whatever was translated is gone. */
    fun onPageStarted(tab: EngineTab) = forget(tab)

    /** An address change without a load (a single-page site). A jump within the page keeps the translation. */
    fun onUrlChanged(tab: EngineTab, url: String) {
        val from = jobs[tab.id]?.url ?: offers[tab.id]?.url ?: return
        if (!ReaderScript.samePage(from, url)) forget(tab)
    }

    /** Leaving Mack or locking: a dialog is a window of its own and would stay above the lock screen. */
    fun dismiss() { dialog?.dismiss(); dialog = null }

    /** The activity is going: the translator holds models in memory, and nothing more may be asked of the pages. */
    fun close() {
        dismiss()
        jobs.values.forEach { it.stopped = true; it.run?.close() }
        jobs.clear()
        offers.clear(); declined.clear()
    }

    // ---- Settings > Privacy & Shields > Translate pages ----

    fun showSettings() {
        dismiss()
        val col = LinearLayout(context).apply { orientation = LinearLayout.VERTICAL }
        fun reopen() { showSettings() }
        col.addView(kit.row(null, context.getString(R.string.translate_into), name(target), kit.icon("chevron", kit.faint, 18)) { dismiss(); chooseLanguage(null, context.getString(R.string.translate_into)) { target = it; reopen() } })
        col.addView(kit.toggleRow(context.getString(R.string.offer_translate), context.getString(R.string.offer_translate_note), offering, { offering = it }))
        col.addView(kit.toggleRow(context.getString(R.string.models_wifi_only), context.getString(R.string.models_size_note), wifiOnly, { wifiOnly = it }))
        col.addView(kit.section(context.getString(R.string.downloaded_languages)))
        fun note(text: String) = kit.text(text, 12.5f, kit.mute).apply { setPadding(dp(12), dp(6), dp(12), dp(6)) }
        val downloaded = catalogue.models.filter { store.has(it) }
        if (downloaded.isEmpty()) col.addView(note(context.getString(R.string.none_dot)))
        downloaded.groupBy { it.language }.entries.sortedBy { name(it.key) }.forEach { (code, models) ->
            val sub = models.joinToString(", ") { pair(it.from, it.to) } + " · " + megabytes(models.sumOf { it.diskSize })
            col.addView(kit.row(null, name(code), sub, kit.smallButton(context.getString(R.string.delete), danger = true) { delete(models); reopen() }))
        }
        val unwanted = neverLanguages
        if (unwanted.isNotEmpty()) col.addView(kit.section(context.getString(R.string.never_offer_for)))
        unwanted.sortedBy { name(it) }.forEach { code ->
            col.addView(kit.row(null, name(code), trailing = kit.smallButton(context.getString(R.string.allow)) { neverLanguages = neverLanguages - code; dismiss(); reopen() }))
        }
        val blocked = sites.hosts().filter { never(it) }
        if (blocked.isNotEmpty()) col.addView(kit.section(context.getString(R.string.never_translate)))
        blocked.forEach { host -> col.addView(kit.row(null, host, trailing = kit.smallButton(context.getString(R.string.allow)) { sites.setPerm(host, SiteStore.TRANSLATE, Perm.ASK, false); dismiss(); reopen() })) }
        col.addView(kit.section(context.getString(R.string.section_about)))
        col.addView(note(context.getString(R.string.translate_about, TranslateModels.HOST)))
        val all = StyledDialog.Btn(context.getString(R.string.delete_all_languages), StyledDialog.Btn.Kind.DANGER) { delete(downloaded) }
        dialog = StyledDialog.choices(context, kit, context.getString(R.string.translate_pages), content = col, buttons = listOfNotNull(StyledDialog.Btn(context.getString(R.string.close_word)), all.takeIf { downloaded.isNotEmpty() }))
    }

    /** Translations that are running end first: their models are about to go. */
    private fun delete(models: List<TranslateModels.Model>) {
        dismiss()
        jobs.values.filter { it.run != null && !it.finished }.map { it.tab }.forEach { leave(it) }
        models.forEach { store.delete(it) }
    }

    private companion object {
        /** Offer to translate a page in another language (on by default), and the languages it is never offered for. */
        const val OFFER_KEY = "translate_offer"
        const val NEVER_LANGUAGES_KEY = "translate_never_languages"
    }
}

/**
 * What the bar says once every block was tried; null when none was translated. "Partly" comes first: a narrow bar cuts the end off.
 * [words] puts the pair into one of the two sentences.
 */
internal fun translatedStatus(pair: String, translated: Int, total: Int, words: (Int, String) -> String): String? = when {
    translated <= 0 -> null
    translated < total -> words(R.string.partly_translated, pair)
    else -> words(R.string.translated_on_device, pair)
}
