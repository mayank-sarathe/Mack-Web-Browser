package io.github.mackweb.browser.ui

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/** The rules of the PDF viewer that live in Android classes, checked in their source. */
class PdfViewerWiringTest {
    private fun source(path: String) = generateSequence(File("").absoluteFile) { it.parentFile }.first { File(it, "settings.gradle").exists() }.resolve(path).readText()
    private fun ui(name: String) = source("ui/src/main/java/io/github/mackweb/browser/ui/$name.kt")

    @Test fun theRendererRunsInAnIsolatedProcessThatNoOtherAppCanReach() {
        val service = Regex("<service[^>]*PdfRenderService[^>]*/>").find(source("app/src/main/AndroidManifest.xml"))!!.value
        assertTrue("android:isolatedProcess=\"true\"" in service)
        assertTrue("android:exported=\"false\"" in service)
        assertTrue("bindIsolatedService" in ui("PdfDocumentClient"))
        assertFalse("PdfRenderer(" in ui("PdfViewerHost") + ui("PdfTab") + ui("PdfDocumentClient"))
    }

    @Test fun aPrivatePdfIsKeptInMemoryAndALockedTabOpensNone() {
        val host = ui("PdfViewerHost")
        val private = host.substringAfter("if (private) {").substringBefore("dir.mkdirs()")
        assertTrue("memfd_create" in private)
        assertFalse("File(" in private.replace("FileOutputStream(memory)", ""))
        assertTrue("!there(tab)" in host.substringAfter("fun offer(").substringBefore("pending.add"))
        assertTrue("fetch.canceled || tabs.disposed || !there(tab)" in host)
        assertTrue("!heldByLock(tab) && pdf?.offer(" in ui("BrowserTabListener"))
        assertTrue("it.hidden = privateLock::hides" in ui("BrowserComponent"))
    }

    @Test fun theViewerNeverAddsHistoryOrADownloadAndErrorsReachThePrompt() {
        val host = ui("PdfViewerHost")
        assertFalse("addHistory" in host + ui("PdfTab"))
        assertFalse("putDownload" in host)
        assertTrue("document.close(); prompt()" in host)
        assertTrue("file.delete()" in host)
    }
}
