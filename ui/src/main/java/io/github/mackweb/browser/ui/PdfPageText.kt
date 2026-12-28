package io.github.mackweb.browser.ui

import android.annotation.SuppressLint
import android.graphics.Point
import android.graphics.RectF
import android.graphics.pdf.PdfRenderer
import android.graphics.pdf.PdfRendererPreV
import android.graphics.pdf.content.PdfPageGotoLinkContent
import android.graphics.pdf.content.PdfPageLinkContent
import android.graphics.pdf.content.PdfPageTextContent
import android.graphics.pdf.models.selection.PageSelection
import android.graphics.pdf.models.selection.SelectionBoundary
import android.os.Build
import android.os.ParcelFileDescriptor
import android.os.ext.SdkExtensions
import androidx.annotation.RequiresApi
import androidx.annotation.RequiresExtension
import io.github.mackweb.browser.engine.PdfRect
import io.github.mackweb.browser.engine.PdfText

/**
 * The text of a PDF's pages through Android's own PDF calls, used only inside [PdfRenderService]. From API 35 [PdfRenderer] has
 * them; on API 31 to 34 with S extension 13 or newer they are in [PdfRendererPreV]; [pdfTextUnavailable] says where neither is.
 */
internal interface PdfPageText {
    fun search(page: Int, query: String): List<List<PdfRect>>
    fun select(page: Int, from: PdfEdge, to: PdfEdge): PdfSelection?
    fun hasText(page: Int): Boolean
    fun links(page: Int): List<PdfLink>
}

/** Why this device cannot search or select text in a PDF, or null when it can. */
internal fun pdfTextUnavailable(): String? = PdfText.unavailable(
    Build.VERSION.SDK_INT, if (Build.VERSION.SDK_INT >= 31) SdkExtensions.getExtensionVersion(Build.VERSION_CODES.S) else 0,
)

@RequiresApi(35)
internal class PlatformPageText(private val pdf: PdfRenderer) : PdfPageText {
    override fun search(page: Int, query: String) = pdf.openPage(page).use { p -> p.searchText(query).map { rects(it.bounds) } }
    @SuppressLint("NewApi") // Android 15 includes S extension 13, which the helpers below ask for
    override fun select(page: Int, from: PdfEdge, to: PdfEdge) = pdf.openPage(page).use { selection(it.selectContent(boundary(from), boundary(to))) }
    override fun hasText(page: Int) = pdf.openPage(page).use { anyText(it.textContents) }
    override fun links(page: Int) = pdf.openPage(page).use { links(it.linkContents, it.gotoLinks) }
}

/** Takes ownership of [file], a second descriptor of the document that is being rendered. */
@RequiresExtension(extension = Build.VERSION_CODES.S, version = 13)
internal class PreVPageText(file: ParcelFileDescriptor) : PdfPageText {
    private val pdf = PdfRendererPreV(file)
    override fun search(page: Int, query: String) = pdf.openPage(page).use { p -> p.searchText(query).map { rects(it.bounds) } }
    override fun select(page: Int, from: PdfEdge, to: PdfEdge) = pdf.openPage(page).use { selection(it.selectContent(boundary(from), boundary(to))) }
    override fun hasText(page: Int) = pdf.openPage(page).use { anyText(it.textContents) }
    override fun links(page: Int) = pdf.openPage(page).use { links(it.linkContents, it.gotoLinks) }
}

private fun rects(from: List<RectF>) = from.map { PdfRect(it.left, it.top, it.right, it.bottom) }

@RequiresExtension(extension = Build.VERSION_CODES.S, version = 13)
private fun boundary(edge: PdfEdge) = when (edge) {
    is PdfEdge.Index -> SelectionBoundary(edge.index.coerceAtLeast(0))
    is PdfEdge.At -> SelectionBoundary(Point(edge.x, edge.y))
}

@RequiresExtension(extension = Build.VERSION_CODES.S, version = 13)
private fun selection(found: PageSelection?): PdfSelection? {
    if (found == null) return null
    val contents = found.selectedTextContents
    val text = contents.joinToString("\n") { it.text }
    val lines = contents.flatMap { rects(it.bounds) }
    if (text.isEmpty() || lines.isEmpty()) return null
    val start = found.start
    val stop = found.stop
    return PdfSelection(
        text.take(PdfText.MAX_SELECTION),
        start.index, start.point?.x?.toFloat() ?: lines.first().left, start.point?.y?.toFloat() ?: lines.first().bottom,
        stop.index, stop.point?.x?.toFloat() ?: lines.last().right, stop.point?.y?.toFloat() ?: lines.last().bottom,
        lines,
    )
}

@RequiresExtension(extension = Build.VERSION_CODES.S, version = 13)
private fun anyText(contents: List<PdfPageTextContent>) = contents.any { it.text.isNotBlank() }

@RequiresExtension(extension = Build.VERSION_CODES.S, version = 13)
private fun links(web: List<PdfPageLinkContent>, jumps: List<PdfPageGotoLinkContent>): List<PdfLink> =
    web.flatMap { link -> rects(link.bounds).map { PdfLink(it, link.uri.toString(), -1) } } +
        jumps.flatMap { link -> rects(link.bounds).map { PdfLink(it, null, link.destination.pageNumber) } }
