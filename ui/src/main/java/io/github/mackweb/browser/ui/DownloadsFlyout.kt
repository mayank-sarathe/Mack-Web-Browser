package io.github.mackweb.browser.ui

import android.animation.ValueAnimator
import android.app.DownloadManager
import android.content.Context
import android.content.Intent
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.drawable.ColorDrawable
import android.os.Handler
import android.os.SystemClock
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.widget.LinearLayout
import android.widget.PopupWindow
import android.widget.TextView
import io.github.mackweb.browser.engine.DownloadFlyoutText
import io.github.mackweb.browser.engine.DownloadStage
import io.github.mackweb.browser.engine.DownloadStages
import io.github.mackweb.browser.engine.FlyoutDismissPolicy

/** Confirmations shared by the flyout and the full Downloads list, drawn with [StyledDialog]. */
object DownloadDialogs {
    fun confirmClear(context: Context, kit: Kit, downloads: DownloadController, all: Boolean, toast: (String) -> Unit, after: () -> Unit) {
        val n = downloads.rows().count { io.github.mackweb.browser.engine.DownloadClear.removes(it.state, all) }
        if (n == 0) { toast(context.getString(R.string.nothing_to_clear)); return }
        val box = StyledDialog.check(context, kit, context.getString(R.string.also_delete_files))
        val msg = context.resources.getQuantityString(if (all) R.plurals.remove_all_downloads else R.plurals.remove_finished_downloads, n, n)
        StyledDialog.show(context, kit, if (all) context.getString(R.string.clear_all_downloads) else context.getString(R.string.clear_finished), msg, box, positive = if (all) context.getString(R.string.clear_all) else context.getString(R.string.clear), danger = all) {
            val c = downloads.clear(all, box.isChecked); toast(context.resources.getQuantityString(R.plurals.cleared_downloads, c, c)); after()
        }
    }

    fun askNewLink(context: Context, kit: Kit, downloads: DownloadController, id: Long, toast: (String) -> Unit, after: () -> Unit) {
        val input = StyledDialog.field(context, kit, context.getString(R.string.paste_new_link)).apply { inputType = android.text.InputType.TYPE_TEXT_VARIATION_URI }
        StyledDialog.show(context, kit, context.getString(R.string.refresh_link), context.getString(R.string.refresh_link_message), input, positive = context.getString(R.string.refresh)) {
            downloads.refreshLink(id, input.text.toString().trim()) { msg -> if (msg != null) toast(msg); after() }
        }
    }
}

/** The thin progress bar of a flyout row: filled, sliding (size unknown or connecting) or pulsing (saving). */
class StageBar(context: Context) : View(context) {
    enum class Mode { FILL, SLIDE, PULSE }
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val rect = RectF()
    private var mode = Mode.FILL
    private var fraction = 0f
    private var color = 0xFF2F6BFF.toInt()
    private var phase = 0f
    private val anim = ValueAnimator.ofFloat(0f, 1f).apply { duration = 1200; repeatCount = ValueAnimator.INFINITE; addUpdateListener { phase = it.animatedValue as Float; invalidate() } }

    fun set(m: Mode, f: Float, c: Int) {
        mode = m; fraction = f.coerceIn(0f, 1f); color = c
        if (m == Mode.FILL) anim.cancel() else if (!anim.isRunning) anim.start()
        invalidate()
    }

    override fun onDetachedFromWindow() { anim.cancel(); super.onDetachedFromWindow() }

    override fun onDraw(c: Canvas) {
        val h = height.toFloat(); val w = width.toFloat(); val r = h / 2
        if (layoutDirection == LAYOUT_DIRECTION_RTL) c.scale(-1f, 1f, w / 2, 0f) // fills from the start edge
        paint.color = (color and 0x00FFFFFF) or 0x2E000000; rect.set(0f, 0f, w, h); c.drawRoundRect(rect, r, r, paint)
        paint.color = color
        when (mode) {
            Mode.FILL -> { val fw = maxOf(h, w * fraction); if (fraction > 0f) { rect.set(0f, 0f, fw, h); c.drawRoundRect(rect, r, r, paint) } }
            Mode.SLIDE -> { val seg = w * .35f; val x = -seg + (w + seg) * phase; rect.set(maxOf(0f, x), 0f, minOf(w, x + seg), h); if (rect.width() > 0) c.drawRoundRect(rect, r, r, paint) }
            Mode.PULSE -> { paint.alpha = (110 + 145 * (0.5f - 0.5f * Math.cos(phase * 2 * Math.PI).toFloat())).toInt(); rect.set(0f, 0f, w, h); c.drawRoundRect(rect, r, r, paint) }
        }
    }
}

/**
 * The Edge-style Downloads flyout: a card under the toolbar Download button (or under the top bar on the phone layout) listing the
 * active and recent downloads, each with its own stage, progress bar and actions. It opens by itself when a download starts and
 * closes again after a few seconds unless the user touched it; the Download button always reopens it.
 */
class DownloadsFlyout(
    private val context: Context, private val theme: ChromeTheme, private val ui: Handler, private val downloads: DownloadController,
    private val root: () -> View?, private val topInset: () -> Int, private val anchor: () -> View?,
    private val openAll: () -> Unit, private val seen: () -> Unit, private val toast: (String) -> Unit,
) {
    private val kit get() = theme.kit
    private val policy = FlyoutDismissPolicy()
    private var popup: PopupWindow? = null
    private var openedAt = 0L
    private var dismissedAt = 0L
    private var query = ""
    private var sig = ""
    private lateinit var list: LinearLayout
    private lateinit var scroll: CappedScroll
    private lateinit var footerClear: TextView
    private class RowViews(val status: TextView, val bar: StageBar, var stage: DownloadStage)
    private val rows = HashMap<Long, RowViews>()
    val isShowing get() = popup?.isShowing == true

    private fun now() = SystemClock.uptimeMillis()

    /** The Download button: closes it when open, otherwise opens it for good (no auto-close). */
    fun toggle() {
        if (isShowing) { dismiss(); return }
        if (now() - dismissedAt < 300) return   // the same tap that closed it by touching outside
        show(byUser = true)
    }

    /** A download just started: open the flyout if it is not open, or give an auto-opened one a fresh few seconds. */
    fun onDownloadStarted() {
        if (isShowing) { if (!policy.pinned && !policy.userOpened) openedAt = now(); refresh(); return }
        show(byUser = false)
    }

    fun dismiss() { popup?.dismiss() }

    private fun show(byUser: Boolean) {
        val host = root() ?: return
        policy.opened(byUser); openedAt = now(); query = ""; sig = ""
        val screenW = context.resources.displayMetrics.widthPixels
        val width = minOf(screenW - kit.dp(16), kit.dp(380))
        val card = object : LinearLayout(context) {
            override fun dispatchTouchEvent(e: MotionEvent): Boolean { if (e.action == MotionEvent.ACTION_DOWN || e.action == MotionEvent.ACTION_MOVE) policy.interacted(); return super.dispatchTouchEvent(e) }
            // Mack was left: a popup would still be there, above the private lock screen, when it comes back.
            override fun onWindowVisibilityChanged(visibility: Int) { super.onWindowVisibilityChanged(visibility); if (visibility != View.VISIBLE && downloads.hasPrivate()) post { this@DownloadsFlyout.dismiss() } }
        }.apply { orientation = LinearLayout.VERTICAL; background = kit.popover(); setPadding(0, 0, 0, kit.dp(4)) }
        card.addView(header(card))
        card.addView(kit.hairline(0))
        val shownA = anchor()?.takeIf { it.isShown && it.width > 0 }
        val topY = shownA?.let { val l = IntArray(2); it.getLocationOnScreen(l); l[1] + it.height + kit.dp(6) } ?: (topInset() + kit.dp(8))
        // Keep the whole card, footer included, above the bottom bar and the floating MackDex dock (about 56 dp) on short windows.
        val room = context.resources.displayMetrics.heightPixels - topY - kit.dp(56 + 124)
        scroll = CappedScroll(context).apply { maxHeightPx = minOf(kit.dp(400), (context.resources.displayMetrics.heightPixels * .55f).toInt(), room).coerceAtLeast(kit.dp(96)) }
        list = LinearLayout(context).apply { orientation = LinearLayout.VERTICAL }
        (list.parent as? ViewGroup)?.removeView(list)
        scroll.addView(list, ViewGroup.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))
        (scroll.parent as? ViewGroup)?.removeView(scroll)
        card.addView(scroll, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT))
        card.addView(kit.hairline(0))
        card.addView(footer())
        refresh()
        val p = PopupWindow(card, width, ViewGroup.LayoutParams.WRAP_CONTENT, false).apply {
            setBackgroundDrawable(ColorDrawable(Color.TRANSPARENT)); isOutsideTouchable = true; isTouchable = true; elevation = kit.dp(14).toFloat()
            setOnDismissListener { dismissedAt = now(); ui.removeCallbacks(tick); if (popup === this) popup = null }
        }
        popup = p
        val a = anchor()?.takeIf { it.isShown && it.width > 0 }
        runCatching {
            if (a != null) p.showAsDropDown(a, 0, kit.dp(6), Gravity.END)
            else p.showAtLocation(host, Gravity.TOP or Gravity.CENTER_HORIZONTAL, 0, topInset() + kit.dp(8))
        }
        seen()
        ui.postDelayed(tick, 350)
    }

    private val tick: Runnable = object : Runnable {
        override fun run() {
            if (!isShowing) return
            refresh()
            if (policy.shouldAutoClose(now() - openedAt)) { dismiss(); return }
            ui.postDelayed(this, 350)
        }
    }

    // ---- layout ----

    private fun header(card: LinearLayout): View {
        val bar = LinearLayout(context).apply { gravity = Gravity.CENTER_VERTICAL; setPaddingRelative(kit.dp(16), kit.dp(6), kit.dp(8), kit.dp(6)) }
        bar.addView(kit.text(context.getString(R.string.downloads), 16f, kit.ink, true).apply { isAccessibilityHeading = true }, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        fun btn(icon: String, desc: String, run: () -> Unit) = kit.icon(icon, kit.ink, 20).apply {
            contentDescription = desc; scaleType = android.widget.ImageView.ScaleType.FIT_CENTER; setPadding(kit.dp(14), kit.dp(14), kit.dp(14), kit.dp(14)); background = pressFeedback(context); setOnClickListener { policy.interacted(); run() }; announceAs()
        }.also { bar.addView(it, LinearLayout.LayoutParams(kit.dp(48), kit.dp(48))) }
        btn("folder", context.getString(R.string.open_downloads_folder)) { openFolder() }
        btn("search", context.getString(R.string.filter_downloads)) { toggleFilter(card) }
        btn("more", context.getString(R.string.open_all_downloads)) { dismiss(); openAll() }
        return bar
    }

    private var filterRow: View? = null
    private fun toggleFilter(card: LinearLayout) {
        val existing = filterRow
        if (existing != null) { card.removeView(existing); filterRow = null; query = ""; sig = ""; refresh(); return }
        val f = kit.searchField(context.getString(R.string.filter_downloads)) { q -> query = q.trim(); sig = ""; refresh() }
        card.addView(f, 2, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { setMargins(kit.dp(12), kit.dp(8), kit.dp(12), kit.dp(4)) })
        filterRow = f
        // The popup does not take keyboard focus by itself.
        popup?.isFocusable = true; popup?.update()
        (f as? ViewGroup)?.let { g -> for (i in 0 until g.childCount) (g.getChildAt(i) as? android.widget.EditText)?.requestFocus() }
    }

    private fun footer(): View {
        val bar = LinearLayout(context).apply { gravity = Gravity.CENTER_VERTICAL; setPadding(kit.dp(8), kit.dp(2), kit.dp(8), kit.dp(2)) }
        bar.addView(link(context.getString(R.string.see_all_downloads), kit.accent) { dismiss(); openAll() }, LinearLayout.LayoutParams(0, kit.dp(48), 1f))
        footerClear = link(context.getString(R.string.clear_finished), kit.mute) { DownloadDialogs.confirmClear(context, kit, downloads, all = false, toast) { sig = ""; refresh() } }
        (footerClear.parent as? ViewGroup)?.removeView(footerClear)
        bar.addView(footerClear, LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, kit.dp(48)))
        return bar
    }

    private fun link(label: String, color: Int, run: () -> Unit) = kit.text(label, 13.5f, color, true, 1).apply {
        gravity = Gravity.CENTER_VERTICAL; setPadding(kit.dp(8), 0, kit.dp(8), 0); minWidth = kit.dp(48); background = pressFeedback(context); setOnClickListener { policy.interacted(); run() }; announceAs()
    }

    // ---- content ----

    private fun refresh() {
        if (!::list.isInitialized) return
        val all = downloads.rows().filter { query.isEmpty() || it.d.name.contains(query, true) }.take(40)
        val signature = all.joinToString("|") { "${it.d.id}:${it.stage}:${it.linkExpired}" }
        footerClear.visibility = if (downloads.rows().any { io.github.mackweb.browser.engine.DownloadClear.removes(it.state, false) }) View.VISIBLE else View.GONE
        if (signature != sig) { sig = signature; rebuild(all); return }
        all.forEach { r -> rows[r.d.id]?.let { v -> paint(r, v) } }
    }

    private fun rebuild(all: List<DownloadController.Row>) {
        val y = scroll.scrollY
        list.removeAllViews(); rows.clear()
        if (all.isEmpty()) {
            val e = LinearLayout(context).apply { orientation = LinearLayout.VERTICAL; gravity = Gravity.CENTER; setPadding(kit.dp(20), kit.dp(28), kit.dp(20), kit.dp(28)) }
            e.addView(kit.icon("download", kit.faint, 28), LinearLayout.LayoutParams(kit.dp(30), kit.dp(30)))
            e.addView(kit.text(if (query.isEmpty()) context.getString(R.string.no_downloads) else context.getString(R.string.no_matches), 14f, kit.mute).apply { setPadding(0, kit.dp(8), 0, 0) })
            list.addView(e); return
        }
        all.forEachIndexed { i, r -> if (i > 0) list.addView(kit.hairline(56)); list.addView(rowView(r)) }
        scroll.post { scroll.scrollTo(0, y) }
    }

    private fun accentFor(stage: DownloadStage) = when (stage) { DownloadStage.PAUSED -> kit.warn; DownloadStage.FAILED -> kit.danger; DownloadStage.COMPLETED -> kit.ok; else -> kit.accent }

    private fun iconName(r: DownloadController.Row) = when (DownloadFlyoutText.kindOf(r.d.name, r.d.mime)) {
        "archive" -> "archive"; "apk" -> "apk"; "video" -> "film"; "audio" -> "music"; "image" -> "image"; "doc" -> "doc"; else -> "file"
    }

    private fun rowView(r: DownloadController.Row): View {
        val d = r.d; val stage = r.stage
        val row = LinearLayout(context).apply { orientation = LinearLayout.HORIZONTAL; setPaddingRelative(kit.dp(14), kit.dp(10), kit.dp(10), kit.dp(8)) }
        val tile = android.widget.FrameLayout(context).apply { background = kit.shape((accentFor(stage) and 0x00FFFFFF) or 0x24000000, kit.dp(10)) }
        tile.addView(kit.icon(iconName(r), accentFor(stage), 20), android.widget.FrameLayout.LayoutParams(kit.dp(22), kit.dp(22), Gravity.CENTER))
        row.addView(tile, LinearLayout.LayoutParams(kit.dp(38), kit.dp(38)).apply { marginEnd = kit.dp(12); topMargin = kit.dp(2) })
        val col = LinearLayout(context).apply { orientation = LinearLayout.VERTICAL }
        col.addView(kit.text(d.name, 14f, kit.ink, true, 1).apply { ellipsize = android.text.TextUtils.TruncateAt.MIDDLE })
        val bar = StageBar(context); col.addView(bar, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, kit.dp(5)).apply { topMargin = kit.dp(7) })
        val status = kit.tnum(kit.text("", 12f, kit.mute, false, 2)).apply { setPadding(0, kit.dp(6), 0, 0) }
        col.addView(status)
        col.addView(actions(r), LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { topMargin = kit.dp(2); marginStart = -kit.dp(8) })
        row.addView(col, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        val v = RowViews(status, bar, stage); rows[d.id] = v; paint(r, v)
        return row
    }

    private fun paint(r: DownloadController.Row, v: RowViews) {
        val stage = r.stage
        v.status.text = context.downloadLine(stage, r.done, r.total, r.bytesPerSecond, r.threads, r.d.error)
        v.status.setTextColor(when (stage) { DownloadStage.FAILED -> kit.danger; DownloadStage.PAUSED -> kit.warn; else -> kit.mute })
        val frac = if (r.total > 0) r.done.toFloat() / r.total else 0f
        val c = accentFor(stage)
        when (stage) {
            DownloadStage.QUEUED, DownloadStage.PROBING -> { v.bar.visibility = View.VISIBLE; v.bar.set(StageBar.Mode.SLIDE, 0f, c) }
            DownloadStage.DOWNLOADING -> { v.bar.visibility = View.VISIBLE; if (r.total > 0) v.bar.set(StageBar.Mode.FILL, frac, c) else v.bar.set(StageBar.Mode.SLIDE, 0f, c) }
            DownloadStage.SAVING -> { v.bar.visibility = View.VISIBLE; v.bar.set(StageBar.Mode.PULSE, 1f, c) }
            DownloadStage.PAUSED -> { v.bar.visibility = View.VISIBLE; v.bar.set(StageBar.Mode.FILL, frac, c) }
            DownloadStage.FAILED -> { v.bar.visibility = View.VISIBLE; v.bar.set(StageBar.Mode.FILL, 1f, c) }
            DownloadStage.COMPLETED, DownloadStage.CANCELED -> v.bar.visibility = View.GONE
        }
    }

    private fun actions(r: DownloadController.Row): View {
        val d = r.d; val http = d.kind == "http"
        val box = LinearLayout(context).apply { gravity = Gravity.CENTER_VERTICAL }
        fun add(label: String, color: Int = kit.accent, run: () -> Unit) = box.addView(link(label, color) { run(); sig = ""; refresh() }, LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, kit.dp(48)))
        when (r.stage) {
            DownloadStage.QUEUED, DownloadStage.PROBING -> add(context.getString(R.string.cancel), kit.danger) { downloads.cancel(d.id) }
            DownloadStage.DOWNLOADING -> { if (http) add(context.getString(R.string.pause)) { downloads.pause(d.id) }; add(context.getString(R.string.cancel), kit.danger) { downloads.cancel(d.id) } }
            DownloadStage.SAVING -> {}
            DownloadStage.PAUSED -> { add(context.getString(R.string.resume)) { downloads.resume(d.id) }; add(context.getString(R.string.cancel), kit.danger) { downloads.cancel(d.id) } }
            DownloadStage.FAILED, DownloadStage.CANCELED -> {
                if (r.linkExpired) add(context.getString(R.string.refresh_link)) { DownloadDialogs.askNewLink(context, kit, downloads, d.id, toast) { sig = ""; refresh() } }
                if (http) add(context.getString(R.string.retry)) { downloads.retry(d.id) }
                add(context.getString(R.string.remove), kit.danger) { downloads.delete(d.id) }
            }
            DownloadStage.COMPLETED -> { add(context.getString(R.string.open_file)) { downloads.open(d.id) }; add(context.getString(R.string.show_in_folder)) { openFolder() } }
        }
        return box
    }

    private fun openFolder() {
        val ok = runCatching { context.startActivity(Intent(DownloadManager.ACTION_VIEW_DOWNLOADS).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }.isSuccess
        if (!ok) toast(context.getString(R.string.no_app_for_folder))
    }
}
