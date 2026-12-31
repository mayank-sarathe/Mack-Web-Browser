package io.github.mackweb.browser.ui

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapShader
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.ColorFilter
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.PixelFormat
import android.graphics.Shader
import android.graphics.SweepGradient
import android.graphics.drawable.BitmapDrawable
import android.graphics.drawable.Drawable
import android.graphics.drawable.GradientDrawable
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import androidx.core.view.isVisible
import io.github.mackweb.browser.engine.EngineTab
import io.github.mackweb.browser.engine.SiteBarPolicy

/** The Mack ring: the logo's colours around an orbit. */
private class RingDrawable(private val width: Float) : Drawable() {
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE; strokeWidth = width }
    override fun onBoundsChange(bounds: android.graphics.Rect) {
        val colours = intArrayOf(0xFF12C4E8.toInt(), 0xFF1E5BF0.toInt(), 0xFF7A2BD0.toInt(), 0xFFD61F8C.toInt(), 0xFFFF5A3C.toInt(), 0xFFFF9A1F.toInt(), 0xFF12C4E8.toInt())
        paint.shader = SweepGradient(bounds.exactCenterX(), bounds.exactCenterY(), colours, null).apply { setLocalMatrix(Matrix().apply { setRotate(-90f, bounds.exactCenterX(), bounds.exactCenterY()) }) }
    }
    override fun draw(canvas: Canvas) = canvas.drawCircle(bounds.exactCenterX(), bounds.exactCenterY(), minOf(bounds.width(), bounds.height()) / 2f - width / 2, paint)
    override fun setAlpha(alpha: Int) { paint.alpha = alpha }
    override fun setColorFilter(filter: ColorFilter?) { paint.colorFilter = filter }
    @Deprecated("Deprecated in Java") override fun getOpacity() = PixelFormat.TRANSLUCENT
}

/**
 * How Mack's bars are called back on video and meeting sites, without covering the site: a "Mack" item in the site's bottom
 * bar ([SiteBarPolicy.tabScript]); where the site has no bar, a button that comes only on a scroll upward and leaves again;
 * and on YouTube Shorts, whose website has no bar, the bar itself, with the Mack item in it, below the video.
 */
class AppBarSwitch(
    private val context: Context,
    private val current: () -> EngineTab?,
    private val onLeft: () -> Boolean,
    private val toggle: () -> Unit,
    /** The site's own bar as last read ([SiteBarPolicy.LOOK_SCRIPT]) without its picture, and where to keep it. */
    private val savedLook: () -> String,
    private val saveLook: (String) -> Unit,
) {
    private fun dp(v: Int) = context.dpPx(v)
    private val density = context.resources.displayMetrics.density
    /** Said by the page's Mack item; made up for each run so that a page cannot say it by itself. */
    private val signal = "mack-bars:" + java.util.UUID.randomUUID()

    private var available = false
    private var barsHidden = true
    private var inPage = false
    private var pulled = 0f
    private var builtLeft: Boolean? = null
    private var lastUrl = ""
    private var look: SiteLook? = null
    private var lookLoaded = false
    private var read = ""
    /** The picture on You: kept in memory only, never written down. */
    private var picture: Bitmap? = null

    /** The floating button for pages with no bottom bar. */
    val button: View = ImageView(context).apply {
        isVisible = false
        scaleType = ImageView.ScaleType.FIT_CENTER
        setPadding(dp(12), dp(12), dp(12), dp(12))
        setImageDrawable(Icons.get("chevronDown", Color.WHITE))
        background = android.graphics.drawable.LayerDrawable(arrayOf(
            GradientDrawable().apply { shape = GradientDrawable.OVAL; setColor(0xF2121316.toInt()) }, RingDrawable(2.5f * density)))
        elevation = 6 * density
        setOnClickListener { toggle() }
    }
    private val leave = Runnable { button.animate().alpha(0f).setDuration(200).withEndAction { button.isVisible = false }.start() }

    /** The bar under YouTube Shorts. */
    val bar = LinearLayout(context).apply { isVisible = false; setBackgroundColor(0xFF0F0F0F.toInt()) }

    /** Whether app mode has anything to show or hide on this page. */
    fun state(shown: Boolean, hidden: Boolean) {
        available = shown
        if (hidden != barsHidden || !shown) {
            barsHidden = hidden
            if (!shown) hideButton() else flash()
        }
        describe()
    }

    /** Called on the ticker and when the page changes. [shorts]: this page is one the browser draws the bar for. */
    fun update(shorts: Boolean) {
        val left = onLeft()
        if (!lookLoaded) { lookLoaded = true; look = SiteLook.of(savedLook()) }
        if (shorts && builtLeft != left) build(left)
        bar.isVisible = shorts
        val tab = current()
        val url = tab?.url.orEmpty()
        val moved = url != lastUrl
        lastUrl = url
        if (moved) inPage = false
        if (tab == null || !available || shorts) { inPage = shorts; if (shorts) hideButton(); return }
        tab.evaluate(SiteBarPolicy.tabScript(signal, left)) { r ->
            if (current() !== tab) return@evaluate
            inPage = r == "1"
            if (inPage) hideButton() else if (moved) flash() // shown once on arrival, so that it is known to be there
            if (inPage && !tab.isPrivate && SiteBarPolicy.isYouTube(url)) tab.evaluate(SiteBarPolicy.LOOK_SCRIPT) { answer -> answer?.let(::learn) }
        }
    }

    /** The page's Mack item was pressed. False for any other console message. */
    fun heard(tab: EngineTab, message: String): Boolean {
        if (message != signal) return false
        if (tab === current()) toggle()
        return true
    }

    /** A finger moving on the page, [dy] pixels, downward positive: that scrolls up. */
    fun onDrag(dy: Float) {
        pulled = if (dy > 0) pulled + dy else 0f
        if (pulled > 32 * density) flash()
    }

    fun onTap() { if (current()?.url?.let(SiteBarPolicy::showsButtonOnTap) == true) flash() }

    private fun flash() {
        if (!available || inPage || bar.isVisible) return
        button.removeCallbacks(leave)
        button.animate().cancel()
        button.alpha = 1f
        button.isVisible = true
        button.postDelayed(leave, BUTTON_MS)
    }

    private fun hideButton() { button.removeCallbacks(leave); button.animate().cancel(); button.isVisible = false }

    private fun describe() {
        button.contentDescription = context.getString(if (barsHidden) R.string.show_bars else R.string.hide_bars)
        button.rotation = if (barsHidden) 180f else 0f // the chevron points where the bars will go
    }

    private fun learn(answer: String) {
        if (answer == read) return
        val now = SiteLook.of(answer) ?: return
        read = answer
        look = now
        picture = now.picture?.let(::round)
        saveLook(SiteLook.withoutPicture(answer))
        builtLeft = null // drawn again the next time it shows
    }

    private fun round(source: Bitmap): Bitmap {
        val out = Bitmap.createBitmap(source.width, source.height, Bitmap.Config.ARGB_8888)
        val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply { shader = BitmapShader(source, Shader.TileMode.CLAMP, Shader.TileMode.CLAMP) }
        Canvas(out).drawCircle(source.width / 2f, source.height / 2f, minOf(source.width, source.height) / 2f, paint)
        return out
    }

    /** Laid out to the measures of the site's own bar: 24 dp icons 10 dp down, 11 dp words right under them. */
    private fun build(left: Boolean) {
        builtLeft = left
        bar.removeAllViews()
        fun cell(label: String, icon: Drawable, size: Int, text: Float, press: () -> Unit) = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL; gravity = Gravity.CENTER_HORIZONTAL; isClickable = true; isFocusable = true
            contentDescription = label
            setPadding(0, dp(10), 0, 0)
            val space = dp(24 - size) / 2
            addView(ImageView(context).apply { setImageDrawable(icon); scaleType = ImageView.ScaleType.FIT_XY },
                LinearLayout.LayoutParams(dp(size), dp(size)).apply { topMargin = space; bottomMargin = space })
            addView(TextView(context).apply {
                this.text = label; setTextSize(TypedValue.COMPLEX_UNIT_DIP, text); setTextColor(Color.WHITE); includeFontPadding = false
                gravity = Gravity.CENTER; maxLines = 1
            })
            setOnClickListener { press() }
        }
        val cells = SiteBarPolicy.Item.entries.map { item ->
            val on = item == SiteBarPolicy.Item.SHORTS
            // The site's own words and shapes; our own stand in only until its bar has been seen once.
            val (name, stand) = when (item) {
                SiteBarPolicy.Item.HOME -> R.string.site_home to "home"
                SiteBarPolicy.Item.SHORTS -> R.string.site_shorts to "play"
                SiteBarPolicy.Item.SUBSCRIPTIONS -> R.string.site_subscriptions to "star"
                SiteBarPolicy.Item.YOU -> R.string.site_you to "user"
            }
            val seen = look?.items?.get(item.ordinal)
            val shapes = seen?.let { if (on) it.filled else it.outline }.orEmpty()
            val face = picture.takeIf { item == SiteBarPolicy.Item.YOU }
            val icon = when {
                face != null -> BitmapDrawable(context.resources, face)
                shapes.isNotEmpty() -> SiteIcon(shapes)
                else -> Icons.get(stand, Color.WHITE)
            }
            cell(seen?.label?.takeIf { it.isNotBlank() } ?: context.getString(name), icon, 24, 11f) { current()?.let { it.loadUrl(SiteBarPolicy.address(it.url, item)) } }
        }.toMutableList()
        cells.add(if (left) 0 else cells.size, cell("Mack", RingDrawable(5 * density), 22, 10f) { toggle() })
        cells.forEach { bar.addView(it, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.MATCH_PARENT, 1f)) }
    }

    private companion object { const val BUTTON_MS = 3_000L }
}
