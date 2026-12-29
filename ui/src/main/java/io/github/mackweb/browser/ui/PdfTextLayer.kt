package io.github.mackweb.browser.ui

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Rect
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.view.ActionMode
import android.view.HapticFeedbackConstants
import android.view.Menu
import android.view.MenuItem
import android.view.View
import io.github.mackweb.browser.engine.PdfPlacement
import io.github.mackweb.browser.engine.PdfRect
import io.github.mackweb.browser.engine.PdfSearch
import io.github.mackweb.browser.engine.PdfText

/**
 * What [PdfPagesView] adds on top of the page pictures where Android can read a PDF's text ([pdfTextUnavailable]): find in page,
 * selecting with two handles and Android's Copy toolbar, and links. Everything is asked of the renderer on the view's own thread,
 * one page at a time, so pages go on being drawn during a long search. Main thread only.
 */
internal class PdfTextLayer(
    private val view: PdfPagesView, private val document: PdfDocumentClient, private val pageCount: Int,
    private val accent: () -> Int,
    /** The current match (from 1) and how many there are; a total below zero while still searching with none found yet. */
    private val report: (Int, Int) -> Unit,
    private val toast: (String) -> Unit, private val openLink: (String) -> Unit,
) {
    private val context: Context = view.context
    private val main = Handler(Looper.getMainLooper())
    private val fill = Paint(Paint.ANTI_ALIAS_FLAG)
    val unavailable: String? = pdfTextUnavailable()

    // ---- find in page ----

    private var search: PdfSearch? = null
    /** Typed and waiting for the typing to stop. */
    private var typed: String? = null
    /** Some page of this document is known to have text. */
    private var sawText = false
    /** A page of the running search could not be read, so nothing may be said about the whole document. */
    private var unread = false
    private val begin = Runnable {
        val query = typed ?: return@Runnable
        typed = null; unread = false
        PdfSearch(query, pageCount, view.firstPage).also { search = it; step(it) }
    }

    fun find(query: String) {
        clearFind()
        val wanted = query.take(PdfText.MAX_QUERY)
        if (unavailable != null || wanted.isEmpty()) return
        typed = wanted
        report(0, -1)
        main.postDelayed(begin, TYPING_PAUSE_MS)
    }

    fun findNext(forward: Boolean) {
        if (typed != null) { main.removeCallbacks(begin); begin.run(); return }
        val s = search ?: return
        if (!s.move(forward)) return
        showActive(s); report(s.activeNumber, s.total); view.invalidate()
    }

    fun clearFind() {
        main.removeCallbacks(begin)
        typed = null
        if (search != null) { search = null; view.invalidate() }
    }

    private fun step(s: PdfSearch) {
        val page = s.nextPage ?: return
        val wantText = !sawText
        view.submit {
            val found = document.search(page, s.query, wantText)
            main.post {
                if (s !== search) return@post // another search has begun
                if (found == null) unread = true else if (found.matches.isNotEmpty() || found.hasText) sawText = true
                val first = s.activePage < 0
                s.add(found?.matches.orEmpty())
                if (first && s.activePage >= 0) showActive(s)
                if (s.total > 0) report(s.activeNumber, s.total) else if (s.done) report(0, 0)
                view.invalidate()
                if (!s.done) step(s)
                else if (s.capped) toast(context.getString(R.string.pdf_first_matches, PdfText.MAX_MATCHES))
                else if (s.total == 0 && !sawText && !unread) toast(context.getString(R.string.pdf_no_search))
            }
        }
    }

    private fun showActive(s: PdfSearch) {
        val lines = s.active
        if (lines.isNotEmpty()) view.reveal(s.activePage, lines.first())
    }

    // ---- selection ----

    private class Selected(val page: Int, val on: PdfSelection)
    /** The handle under the finger: the other end, which stays, and from the finger to the line it points at. */
    private class Drag(val fixed: Int, val dx: Float, val dy: Float)

    private var selected: Selected? = null
    private var drag: Drag? = null
    private var mode: ActionMode? = null
    /** Answers to questions asked before the selection was last cleared are dropped. */
    private var generation = 0
    private var asking = false
    private var queued: (() -> Unit)? = null

    val hasSelection get() = selected != null

    fun longPress(x: Float, y: Float) {
        unavailable?.let { toast(context.said(it)); return }
        val placed = view.placement()
        val page = placed.pageAt(x, y) ?: return
        val (px, py) = placed.pointOn(page, x, y)
        val at = PdfEdge.At(px.toInt(), py.toInt())
        clearSelection()
        ask(page, at, at) { answer ->
            val found = answer.selection
            if (found != null) { view.performHapticFeedback(HapticFeedbackConstants.LONG_PRESS); select(Selected(page, found)) }
            else if (!answer.hasText) toast(context.getString(R.string.pdf_no_select))
        }
    }

    fun selectAll(page: Int = selected?.page ?: view.firstPage) {
        if (unavailable != null) return
        ask(page, PdfEdge.Index(0), PdfEdge.Index(Int.MAX_VALUE)) { answer -> answer.selection?.let { select(Selected(page, it)) } }
    }

    /** One question at a time: while a handle is moving, only the newest place is asked for next. */
    private fun ask(page: Int, from: PdfEdge, to: PdfEdge, done: (PdfSelected) -> Unit) {
        if (asking) { queued = { ask(page, from, to, done) }; return }
        asking = true
        val at = generation
        view.submit {
            val answer = document.select(page, from, to)
            main.post {
                asking = false
                if (at == generation && answer != null) done(answer)
                queued?.also { queued = null; it() }
            }
        }
    }

    private fun select(now: Selected) {
        selected = now
        view.invalidate()
        val open = mode
        if (open == null) { if (drag == null) mode = view.startActionMode(toolbar, ActionMode.TYPE_FLOATING) }
        else open.invalidateContentRect()
    }

    fun clearSelection() {
        generation++
        queued = null; drag = null
        if (selected == null && mode == null) return
        selected = null
        mode?.also { mode = null; it.finish() }
        view.invalidate()
    }

    fun copy() {
        val text = selected?.on?.text ?: return
        context.getSystemService(ClipboardManager::class.java)?.setPrimaryClip(ClipData.newPlainText(context.getString(R.string.pdf_text), text))
        if (Build.VERSION.SDK_INT < 33) toast(context.getString(R.string.copied)) // newer Android says so itself
        clearSelection()
    }

    private val toolbar = object : ActionMode.Callback2() {
        override fun onCreateActionMode(mode: ActionMode, menu: Menu): Boolean {
            menu.add(Menu.NONE, COPY, 0, android.R.string.copy).setShowAsAction(MenuItem.SHOW_AS_ACTION_ALWAYS)
            menu.add(Menu.NONE, ALL, 1, android.R.string.selectAll).setShowAsAction(MenuItem.SHOW_AS_ACTION_ALWAYS)
            return true
        }
        override fun onPrepareActionMode(mode: ActionMode, menu: Menu) = false
        override fun onActionItemClicked(mode: ActionMode, item: MenuItem): Boolean {
            when (item.itemId) { COPY -> copy(); ALL -> selectAll(); else -> return false }
            return true
        }
        /** Closed by the user (Back): [clearSelection] takes [mode] away before it finishes it. */
        override fun onDestroyActionMode(closed: ActionMode) { if (mode === closed) { mode = null; clearSelection() } }
        override fun onGetContentRect(mode: ActionMode, source: View, outRect: Rect) {
            val now = selected ?: return super.onGetContentRect(mode, source, outRect)
            val placed = view.placement()
            val lines = now.on.rects.map { placed.toView(now.page, it) }
            fun across(v: Float) = v.toInt().coerceIn(0, view.width)
            fun down(v: Float) = v.toInt().coerceIn(0, view.height)
            outRect.set(
                across(lines.minOf { it.left }), down(lines.minOf { it.top }),
                across(lines.maxOf { it.right }), down(lines.maxOf { it.bottom } + radius * 2),
            )
        }
    }

    // ---- the two handles ----

    private val radius = context.dpPx(10).toFloat()
    private val reach = context.dpPx(24).toFloat()

    /** Where the start and the end handle touch their lines, in view pixels. */
    private fun handles(now: Selected, placed: PdfPlacement) =
        (placed.viewX(now.page, now.on.startX) to placed.viewY(now.page, now.on.rects.first().bottom)) to
            (placed.viewX(now.page, now.on.stopX) to placed.viewY(now.page, now.on.rects.last().bottom))

    /** True when a finger put down at ([x], [y]) takes hold of a handle. */
    fun grab(x: Float, y: Float): Boolean {
        val now = selected ?: return false
        val placed = view.placement()
        val (start, stop) = handles(now, placed)
        fun away(at: Pair<Float, Float>, side: Int) = kotlin.math.hypot(x - (at.first + side * radius), y - (at.second + radius))
        val toStart = away(start, -1)
        val toStop = away(stop, 1)
        if (minOf(toStart, toStop) > reach) return false
        val first = toStart < toStop
        val line: PdfRect = if (first) now.on.rects.first() else now.on.rects.last()
        val at = if (first) start else stop
        drag = Drag(
            if (first) now.on.stopIndex else now.on.startIndex,
            at.first - x, placed.viewY(now.page, (line.top + line.bottom) / 2) - y,
        )
        mode?.hide(ActionMode.DEFAULT_HIDE_DURATION.toLong())
        return true
    }

    fun dragTo(x: Float, y: Float) {
        val held = drag ?: return
        val page = selected?.page ?: return
        val (px, py) = view.placement().pointOn(page, x + held.dx, y + held.dy)
        ask(page, PdfEdge.Index(held.fixed), PdfEdge.At(px.toInt(), py.toInt())) { answer -> answer.selection?.let { select(Selected(page, it)) } }
        mode?.hide(ActionMode.DEFAULT_HIDE_DURATION.toLong())
    }

    fun release() {
        if (drag == null) return
        drag = null
        mode?.apply { invalidateContentRect(); hide(0) }
            ?: run { if (selected != null) mode = view.startActionMode(toolbar, ActionMode.TYPE_FLOATING) }
    }

    // ---- links ----

    private val links = HashMap<Int, List<PdfLink>>()

    /** A tap: ends the selection if there is one, else follows the link under it. */
    fun tap(x: Float, y: Float) {
        if (selected != null) { clearSelection(); return }
        if (unavailable != null) return
        val placed = view.placement()
        val page = placed.pageAt(x, y) ?: return
        val (px, py) = placed.pointOn(page, x, y)
        links[page]?.let { follow(it, px, py); return }
        view.submit {
            val found = document.links(page) ?: return@submit
            main.post { links[page] = found; follow(found, px, py) }
        }
    }

    private fun follow(found: List<PdfLink>, x: Float, y: Float) {
        val link = found.firstOrNull { it.rect.contains(x, y) } ?: return
        val url = link.url
        when {
            url == null -> if (link.page in 0 until pageCount) view.goToPage(link.page)
            PdfText.isWebLink(url) -> openLink(url)
            else -> toast(context.getString(R.string.pdf_web_links))
        }
    }

    // ---- drawing ----

    /** The view scrolled or zoomed. */
    fun moved() { mode?.invalidateContentRect() }

    fun draw(canvas: Canvas, pages: IntRange, placed: PdfPlacement) {
        fun paint(page: Int, rect: PdfRect, color: Int) {
            fill.color = color
            val r = placed.toView(page, rect)
            canvas.drawRect(r.left, r.top, r.right, r.bottom, fill)
        }
        search?.let { s ->
            for (page in pages) s.matchesOn(page).forEachIndexed { i, lines -> lines.forEach { paint(page, it, if (s.isActive(page, i)) CURRENT else MATCH) } }
        }
        val now = selected ?: return
        if (now.page !in pages) return
        val color = accent()
        now.on.rects.forEach { paint(now.page, it, (color and 0x00FFFFFF) or 0x55000000) }
        // Two drops under the ends, their points on the ends of the text.
        fill.color = color
        val (start, stop) = handles(now, placed)
        canvas.drawCircle(start.first - radius, start.second + radius, radius, fill)
        canvas.drawRect(start.first - radius, start.second, start.first, start.second + radius, fill)
        canvas.drawCircle(stop.first + radius, stop.second + radius, radius, fill)
        canvas.drawRect(stop.first, stop.second, stop.first + radius, stop.second + radius, fill)
    }

    fun dispose() { main.removeCallbacksAndMessages(null); clearSelection() }

    private companion object {
        const val TYPING_PAUSE_MS = 250L
        const val COPY = 1
        const val ALL = 2
        /** Yellow for a match and orange for the current one, as on web pages; both let the text show through. */
        const val MATCH = 0x66FFD600
        const val CURRENT = 0x88FF8F00.toInt()
    }
}
