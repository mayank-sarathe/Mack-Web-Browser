package io.github.mackweb.browser.engine

import java.util.TreeMap

/** A rectangle on a PDF page, in points (1/72 inch) from the page's top-left corner. */
data class PdfRect(val left: Float, val top: Float, val right: Float, val bottom: Float) {
    fun contains(x: Float, y: Float) = x >= left && x <= right && y >= top && y <= bottom
}

/** Searching and selecting the text of a PDF: what a device needs for it, and the limits on what is asked for. */
object PdfText {
    const val MAX_MATCHES = 1000
    const val MAX_QUERY = 200
    /** Characters of one selection. */
    const val MAX_SELECTION = 100_000
    /** Rectangles of one match or one selection (one for each line). */
    const val MAX_RECTS = 500
    /** Links of one page. */
    const val MAX_LINKS = 200

    /**
     * Why this device cannot search or select text in a PDF, or null when it can. Android's PDF text calls are part of the system from
     * API 35, and reach API 31 to 34 through S extension 13 (a Google Play system update). API 30 has neither.
     * [sExtension] is `SdkExtensions.getExtensionVersion(Build.VERSION_CODES.S)`, or 0 below API 31.
     */
    fun unavailable(sdk: Int, sExtension: Int): String? = when {
        sdk >= 35 || (sdk >= 31 && sExtension >= 13) -> null
        sdk >= 31 -> "To search and select text in a PDF, install the latest Google Play system update"
        else -> "Searching and selecting text in a PDF needs Android 12 or newer"
    }

    /** A link inside a PDF is followed only when it is a web address. */
    fun isWebLink(url: String) = url.startsWith("https://", true) || url.startsWith("http://", true)
}

/**
 * The matches of one search, gathered page by page from [startPage] to the end and then from the beginning, and which of them is
 * the current one. Next and previous go through them in the order of the document and wrap around.
 */
class PdfSearch(val query: String, private val pageCount: Int, startPage: Int) {
    private val start = startPage.coerceIn(0, maxOf(pageCount - 1, 0))
    private val pages = TreeMap<Int, List<List<PdfRect>>>()
    private var searched = 0
    var total = 0
        private set
    /** The search stopped at [PdfText.MAX_MATCHES]: there may be more. */
    var capped = false
        private set
    /** The page of the current match, or -1 before there is one. */
    var activePage = -1
        private set
    private var activeAt = 0

    /** The page to search next; null when the search is over. */
    val nextPage: Int? get() = if (capped || searched >= pageCount) null else (start + searched) % pageCount
    val done get() = nextPage == null

    /** The matches of [nextPage], each as its rectangles. The first match found becomes the current one. */
    fun add(matches: List<List<PdfRect>>) {
        val page = nextPage ?: return
        searched++
        val kept = matches.filter { it.isNotEmpty() }.take(PdfText.MAX_MATCHES - total)
        if (kept.isEmpty()) return
        pages[page] = kept
        total += kept.size
        if (total >= PdfText.MAX_MATCHES) capped = true
        if (activePage < 0) { activePage = page; activeAt = 0 }
    }

    /** The current match, counted from 1 in the order of the document; 0 when there is none. */
    val activeNumber: Int get() = if (activePage < 0) 0 else pages.headMap(activePage).values.sumOf { it.size } + activeAt + 1

    /** The rectangles of the current match; empty when there is none. */
    val active: List<PdfRect> get() = pages[activePage]?.getOrNull(activeAt).orEmpty()

    fun matchesOn(page: Int): List<List<PdfRect>> = pages[page].orEmpty()
    fun isActive(page: Int, index: Int) = page == activePage && index == activeAt

    /** Moves to the next or previous match found so far. False when there is none. */
    fun move(forward: Boolean): Boolean {
        val here = pages[activePage] ?: return false
        if (forward) {
            if (activeAt + 1 < here.size) activeAt++
            else { activePage = pages.higherKey(activePage) ?: pages.firstKey(); activeAt = 0 }
        } else {
            if (activeAt > 0) activeAt--
            else { activePage = pages.lowerKey(activePage) ?: pages.lastKey(); activeAt = pages.getValue(activePage).lastIndex }
        }
        return true
    }
}

/**
 * Where page points are on screen: pages of [sizes] laid out by [layout], shown at [zoom] and scrolled to
 * ([scrollLeft], [scrollTop]) view pixels.
 */
class PdfPlacement(
    private val sizes: List<Pair<Int, Int>>, private val layout: PdfLayout, private val zoom: Float,
    private val scrollLeft: Float, private val scrollTop: Float,
) {
    /** View pixels per point of [page]. */
    fun scale(page: Int) = layout.width * zoom / sizes[page].first.coerceAtLeast(1)

    fun viewX(page: Int, x: Float) = x * scale(page) - scrollLeft
    fun viewY(page: Int, y: Float) = layout.tops[page] * zoom + y * scale(page) - scrollTop

    fun toView(page: Int, r: PdfRect) = PdfRect(viewX(page, r.left), viewY(page, r.top), viewX(page, r.right), viewY(page, r.bottom))

    /** The point of [page] at a view position, kept inside the page. */
    fun pointOn(page: Int, x: Float, y: Float): Pair<Float, Float> {
        val s = scale(page)
        val px = (x + scrollLeft) / s
        val py = (y + scrollTop - layout.tops[page] * zoom) / s
        return px.coerceIn(0f, sizes[page].first.toFloat()) to py.coerceIn(0f, sizes[page].second.toFloat())
    }

    /** The page under a view position, or null in the space between and beside pages. */
    fun pageAt(x: Float, y: Float): Int? {
        if (sizes.isEmpty()) return null
        val at = (y + scrollTop) / zoom
        val page = layout.pageAt(at)
        val across = (x + scrollLeft) / zoom
        return page.takeIf { at >= layout.tops[it] && at <= layout.tops[it] + layout.heights[it] && across >= 0f && across <= layout.width }
    }
}
