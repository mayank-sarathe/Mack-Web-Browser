package io.github.mackweb.browser.ui

import android.os.Parcel
import io.github.mackweb.browser.engine.PdfRect
import io.github.mackweb.browser.engine.PdfText

/**
 * What the browser and [PdfRenderService] say to each other about a page's text, as plain values: each is written by the side
 * that has it and read by the other. The reader bounds every count, as the process that wrote it has parsed a hostile file.
 */

/** One end of a selection: a character already found, or a point of the page. */
internal sealed class PdfEdge {
    data class Index(val index: Int) : PdfEdge()
    data class At(val x: Int, val y: Int) : PdfEdge()
}

/** The matches of one page. [hasText] is only looked up when asked for and there were no matches. */
internal class PdfMatches(val matches: List<List<PdfRect>>, val hasText: Boolean)

/** Selected text of one page: its two ends (character index and point on the line) and a rectangle for each line. */
internal class PdfSelection(
    val text: String, val startIndex: Int, val startX: Float, val startY: Float,
    val stopIndex: Int, val stopX: Float, val stopY: Float, val rects: List<PdfRect>,
)

/** [selection] is null when there was nothing to select; [hasText] then says whether the page has any text at all. */
internal class PdfSelected(val selection: PdfSelection?, val hasText: Boolean)

/** A place on a page that leads to a web address, or to another page of the document. */
internal class PdfLink(val rect: PdfRect, val url: String?, val page: Int)

private const val MAX_URL = 4000

private fun Parcel.writeFlag(on: Boolean) = writeInt(if (on) 1 else 0)
private fun Parcel.readFlag() = readInt() != 0
private fun Parcel.readCount(max: Int) = readInt().coerceIn(0, max)

private fun Parcel.writeRects(rects: List<PdfRect>) {
    val kept = rects.take(PdfText.MAX_RECTS)
    writeInt(kept.size)
    kept.forEach { writeFloat(it.left); writeFloat(it.top); writeFloat(it.right); writeFloat(it.bottom) }
}

private fun Parcel.readRects() = List(readCount(PdfText.MAX_RECTS)) { PdfRect(readFloat(), readFloat(), readFloat(), readFloat()) }

internal fun Parcel.writeEdge(edge: PdfEdge) = when (edge) {
    is PdfEdge.Index -> { writeFlag(true); writeInt(edge.index) }
    is PdfEdge.At -> { writeFlag(false); writeInt(edge.x); writeInt(edge.y) }
}

internal fun Parcel.readEdge(): PdfEdge = if (readFlag()) PdfEdge.Index(readInt()) else PdfEdge.At(readInt(), readInt())

internal fun Parcel.writeMatches(found: PdfMatches) {
    val kept = found.matches.take(PdfText.MAX_MATCHES)
    writeInt(kept.size)
    kept.forEach { writeRects(it) }
    writeFlag(found.hasText)
}

internal fun Parcel.readMatches() = PdfMatches(List(readCount(PdfText.MAX_MATCHES)) { readRects() }, readFlag())

internal fun Parcel.writeSelected(selected: PdfSelected) {
    val s = selected.selection
    writeFlag(s != null)
    writeFlag(selected.hasText)
    if (s == null) return
    writeString(s.text.take(PdfText.MAX_SELECTION))
    writeInt(s.startIndex); writeFloat(s.startX); writeFloat(s.startY)
    writeInt(s.stopIndex); writeFloat(s.stopX); writeFloat(s.stopY)
    writeRects(s.rects)
}

internal fun Parcel.readSelected(): PdfSelected {
    val found = readFlag()
    val hasText = readFlag()
    if (!found) return PdfSelected(null, hasText)
    val text = readString().orEmpty()
    return PdfSelected(PdfSelection(text, readInt(), readFloat(), readFloat(), readInt(), readFloat(), readFloat(), readRects()), hasText)
}

internal fun Parcel.writeLinks(links: List<PdfLink>) {
    val kept = links.take(PdfText.MAX_LINKS)
    writeInt(kept.size)
    kept.forEach { writeRects(listOf(it.rect)); writeString(it.url?.take(MAX_URL)); writeInt(it.page) }
}

internal fun Parcel.readLinks(): List<PdfLink> = List(readCount(PdfText.MAX_LINKS)) {
    val rect = readRects().firstOrNull() ?: PdfRect(0f, 0f, 0f, 0f)
    PdfLink(rect, readString(), readInt())
}
