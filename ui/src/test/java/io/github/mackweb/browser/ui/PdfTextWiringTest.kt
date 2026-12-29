package io.github.mackweb.browser.ui

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/** Search, selection and links of the PDF viewer: the rules that live in Android classes, checked in their source. */
class PdfTextWiringTest {
    private fun ui(name: String) = File("src/main/java/io/github/mackweb/browser/ui/$name.kt").readText()

    @Test fun thePageTextIsReadOnlyInTheIsolatedRenderer() {
        for (name in listOf("PdfTab", "PdfViewerHost", "PdfPagesView", "PdfTextLayer", "PdfDocumentClient")) {
            val source = ui(name)
            for (call in listOf("searchText(", "selectContent(", "PdfRendererPreV", "PlatformPageText(", "PreVPageText(")) assertFalse("$name: $call", call in source)
        }
        assertTrue("PreVPageText(" in ui("PdfRenderService"))
    }

    @Test fun oldAndroidIsToldWhyInsteadOfAnEmptyFindBar() {
        assertTrue("(current as? PdfTab)?.textUnavailable?.let { toast(context.said(it)); return }" in ui("FindBar"))
        assertTrue("unavailable?.let { toast(context.said(it)); return }" in ui("PdfTextLayer").substringAfter("fun longPress("))
        assertTrue("pdfTextUnavailable() != null -> null" in ui("PdfRenderService"))
    }

    @Test fun aCrashInTheTextDoesNotStopThePageFromBeingDrawn() {
        val client = ui("PdfDocumentClient")
        assertTrue("ask(page, limit, PdfRenderService.RENDER" in client)
        for (code in listOf("SEARCH", "SELECT", "LINKS")) assertTrue(code, "ask(page, textLimit, PdfRenderService.$code" in client)
    }

    @Test fun countsFromTheRendererAreBounded() {
        val wire = ui("PdfWire")
        assertFalse("List(readInt()" in wire)
        assertTrue("List(readCount(PdfText.MAX_MATCHES))" in wire)
        assertTrue("List(readCount(PdfText.MAX_LINKS))" in wire)
        assertTrue("List(readCount(PdfText.MAX_RECTS))" in wire)
    }

    @Test fun linksOpenOnlyWebAddressesAndKeepAPrivateTabPrivate() {
        assertTrue("PdfText.isWebLink(url) -> openLink(url)" in ui("PdfTextLayer"))
        val open = ui("PdfViewerHost").substringAfter("private fun openLink(").substringBefore("private fun leave(")
        assertTrue("if (!there(from) || from !== model.current) return" in open)
        assertTrue("private = from.isPrivate" in open)
    }

    @Test fun theCopyToolbarDoesNotOutliveTheViewer() {
        val view = ui("PdfPagesView")
        assertTrue("if (!isVisible) text?.clearSelection()" in view)
        assertTrue("override fun onDetachedFromWindow() { text?.clearSelection()" in view)
        assertTrue("override fun onPause() = words.clearSelection()" in ui("PdfTab"))
        assertTrue("if (words.hasSelection) { words.clearSelection(); return }" in ui("PdfTab"))
    }
}
