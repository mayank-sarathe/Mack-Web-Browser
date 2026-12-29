package io.github.mackweb.browser.ui

import android.content.Context
import android.content.SharedPreferences
import android.view.Gravity
import android.view.View
import android.widget.LinearLayout
import android.widget.LinearLayout.LayoutParams
import android.widget.TextView
import androidx.core.content.edit
import androidx.core.view.isVisible
import io.github.mackweb.browser.engine.EngineTab
import io.github.mackweb.browser.engine.InternalPage
import io.github.mackweb.browser.engine.ReaderPrefs
import io.github.mackweb.browser.engine.ReaderScript
import io.github.mackweb.browser.engine.ReaderTheme
import io.github.mackweb.browser.engine.UrlPolicy
import org.json.JSONException
import org.json.JSONObject
import org.json.JSONTokener

/**
 * The reader view and its bar: listen, speed, font size, page colour, close. It knows which tabs show an article; the bar is on
 * screen only while such a tab is in front. Speech stops as soon as that tab is left or loads something else.
 */
class ReaderBar(private val context: Context, private val theme: ChromeTheme, private val model: TabsModel, private val prefs: SharedPreferences, private val signals: UiSignals) {
    private val kit get() = theme.kit
    private fun dp(v: Int) = context.dpPx(v)

    /** Tab id to the address whose article it shows. */
    private val showing = HashMap<Int, String>()
    /** Tab id to the address an article was asked for and not yet answered. */
    private val asked = HashMap<Int, String>()
    private var speaking: Int? = null
    /** The tab whose article is being read, or was paused in; null when nothing is. */
    var speakingTab: EngineTab? = null
        private set
    /** Set by the composition root: reading started, paused or ended. */
    var onSpeech: () -> Unit = {}
    /** Set by the chrome: a full-screen video or a Picture-in-Picture window has the screen. */
    var covered: () -> Boolean = { false }
    private val speech: ReadAloud = ReadAloud(context, signals.ui, signals::toast) { labels(); onSpeech() }
    private val readability by lazy { context.assets.open("reader/Readability.js").bufferedReader().use { it.readText() } }

    private var pageTheme: ReaderTheme
        get() = ReaderTheme.of(prefs.getString(PrefKeys.READER_THEME, null), theme.dark)
        set(v) { prefs.edit { putString(PrefKeys.READER_THEME, v.id) } }
    private var size: Int
        get() = ReaderPrefs.size(prefs.getInt(PrefKeys.READER_SIZE, ReaderPrefs.DEFAULT_SIZE))
        set(v) { prefs.edit { putInt(PrefKeys.READER_SIZE, v) } }
    private var rate: Float
        get() = ReaderPrefs.rate(prefs.getFloat(PrefKeys.READER_RATE, ReaderPrefs.DEFAULT_RATE))
        set(v) { prefs.edit { putFloat(PrefKeys.READER_RATE, v) } }

    private val buttons = ArrayList<TextView>()
    private fun button(label: String, onClick: () -> Unit) = TextView(context).apply {
        text = label; textSize = 14f; gravity = Gravity.CENTER; minWidth = dp(48); setPadding(dp(8), 0, dp(8), 0)
        isClickable = true; isFocusable = true; setOnClickListener { onClick() }; announceAs()
    }.also { buttons += it }

    private val listen = button("") { toggleSpeech() }
    private val speed = button("1×") { rate = ReaderPrefs.nextRate(rate); speech.setRate(rate); labels() }
    private val smaller = button("A−") { size = ReaderPrefs.stepSize(size, -1); restyleArticle() }
    private val larger = button("A+") { size = ReaderPrefs.stepSize(size, 1); restyleArticle() }
    private val colours = button("Light") { pageTheme = pageTheme.next(); restyleArticle() }
    private val close = button("✕") { model.current?.let { leave(it) } }

    val view = LinearLayout(context).apply {
        gravity = Gravity.CENTER_VERTICAL; setPadding(dp(8), dp(2), dp(8), dp(2)); isVisible = false
        addView(listen, LayoutParams(LayoutParams.WRAP_CONTENT, dp(48))); addView(speed, LayoutParams(LayoutParams.WRAP_CONTENT, dp(48)))
        addView(View(context), LayoutParams(0, 1, 1f))
        for (b in listOf(smaller, larger, colours, close)) addView(b, LayoutParams(LayoutParams.WRAP_CONTENT, dp(48)))
    }
    val isVisible get() = view.isVisible

    fun restyle() {
        view.setBackgroundColor(kit.surfaceChrome)
        buttons.forEach { it.setTextColor(kit.ink); it.background = pressFeedback(context) }
        labels()
    }

    private fun labels() {
        listen.setText(when (speech.state) { ReadAloud.State.IDLE -> R.string.listen; ReadAloud.State.STARTING -> R.string.starting; ReadAloud.State.PLAYING -> R.string.pause; ReadAloud.State.PAUSED -> R.string.resume })
        listen.contentDescription = if (speech.state == ReadAloud.State.IDLE) context.getString(R.string.read_aloud) else listen.text
        speed.text = ReaderPrefs.rateLabel(rate); speed.contentDescription = context.getString(R.string.reading_speed_value, speed.text)
        colours.text = pageTheme.words(context); colours.contentDescription = context.getString(R.string.page_colour_value, pageTheme.words(context))
        smaller.contentDescription = context.getString(R.string.smaller_text); larger.contentDescription = context.getString(R.string.larger_text)
        close.contentDescription = context.getString(R.string.close_reader)
    }

    private fun shows(tab: EngineTab) = showing[tab.id]?.let { ReaderScript.samePage(it, tab.url) } == true && !tab.isSleeping

    /** The menu item and the phone tile: into the reader view, or out of it again. */
    fun toggle() {
        val tab = model.current ?: return
        if (shows(tab)) { leave(tab); return }
        val url = tab.url
        if (url == UrlPolicy.BLANK || tab.isErrorPage || InternalPage.isInternal(url)) { signals.toast(context.getString(R.string.reader_web_only)); return }
        if (asked[tab.id] == url) return
        asked[tab.id] = url
        tab.evaluate(ReaderScript.enter(readability, pageTheme, size)) { answer ->
            if (asked.remove(tab.id, url) && tab.url == url) {
                if (answer == ReaderScript.SHOWN) { showing[tab.id] = url; sync() } else signals.toast(context.getString(R.string.no_article))
            }
        }
    }

    private fun leave(tab: EngineTab) { forget(tab); tab.reload() }

    private fun restyleArticle() {
        model.current?.takeIf { shows(it) }?.runScript(ReaderScript.restyle(pageTheme, size))
        labels()
    }

    val speechState get() = speech.state
    fun pauseSpeech() = speech.pause()
    fun resumeSpeech() = speech.resume()

    private fun toggleSpeech() {
        when (speech.state) {
            ReadAloud.State.PLAYING -> speech.pause()
            ReadAloud.State.PAUSED -> speech.resume()
            ReadAloud.State.STARTING -> speech.stop()
            ReadAloud.State.IDLE -> {
                val tab = model.current?.takeIf { shows(it) } ?: return
                tab.evaluate(ReaderScript.text()) { answer ->
                    if (model.current !== tab || !shows(tab)) return@evaluate
                    val article = decode(answer)
                    if (article == null) signals.toast(context.getString(R.string.nothing_to_read))
                    else { speaking = tab.id; speakingTab = tab; speech.start(article.second, article.first, rate) }
                }
            }
        }
    }

    /** The page's answer (a JSON string holding JSON) as language and paragraphs. */
    private fun decode(answer: String?): Pair<String, List<String>>? = try {
        val json = (answer?.let { JSONTokener(it).nextValue() } as? String)?.let { JSONObject(it) }
        json?.getJSONArray("blocks")?.let { blocks -> json.optString("lang") to List(blocks.length()) { blocks.getString(it) } }
    } catch (_: JSONException) { null }

    /** A tab started loading a page: whatever article it showed is gone. */
    fun onPageStarted(tab: EngineTab) { forget(tab) }

    /** A tab's address changed without a load (a single-page site): a jump within the page keeps the reader, anything else ends it. */
    fun onUrlChanged(tab: EngineTab, url: String) {
        if (showing[tab.id]?.let { !ReaderScript.samePage(it, url) } == true) forget(tab)
    }

    fun forget(tab: EngineTab) {
        asked.remove(tab.id); showing.remove(tab.id)
        if (speaking == tab.id) stopSpeech()
        sync()
    }

    /** Locking the private tab being read, the notification's Stop, closing Mack. */
    fun stopSpeech() { speaking = null; speakingTab = null; speech.stop() }

    /** Called whenever the tab in front or its page may have changed. */
    fun sync() {
        val front = model.current
        if (speaking != null && (front == null || front.id != speaking || !shows(front))) stopSpeech()
        val show = front != null && shows(front) && !covered()
        if (show && !view.isVisible) labels()
        view.isVisible = show
    }
}
