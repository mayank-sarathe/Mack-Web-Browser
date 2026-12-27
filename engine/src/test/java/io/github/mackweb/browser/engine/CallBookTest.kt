package io.github.mackweb.browser.engine

import org.junit.Assert.*
import org.junit.Test

class CallBookTest {
    private val book = CallBook<String>()

    @Test fun theTopPagesReportStartsAndEndsACall() {
        assertTrue(book.report("t", "live:0:1"))
        assertTrue("t" in book); assertTrue(book.mic); assertFalse(book.camera)
        book.report("t", "live:1:0")
        assertTrue("kinds stay while anything is captured", book.mic && book.camera)
        book.report("t", "live:0:0")
        assertTrue(book.isEmpty)
    }

    @Test fun anotherSitesFrameCountsOnlyForWhatTheTabWasGiven() {
        book.report("t", "live:1:1:fab12")
        assertFalse("nothing was granted", "t" in book)
        book.granted("t", camera = false, mic = true)
        book.report("t", "live:1:1:fab12")
        assertTrue("t" in book); assertTrue(book.mic); assertFalse(book.camera)
    }

    @Test fun oneFrameEndingDoesNotEndAnothersCall() {
        book.granted("t", camera = true, mic = true)
        book.report("t", "live:1:1:fone"); book.report("t", "live:0:1:ftwo")
        book.report("t", "live:0:0:fone")
        assertTrue("t" in book)
        book.report("t", "live:0:0")
        assertTrue("the top page captures nothing, but the frame still does", "t" in book)
        book.report("t", "live:0:0:ftwo")
        assertFalse("t" in book)
    }

    @Test fun aNewPageForgetsTheCallAndTheGrant() {
        book.granted("t", camera = true, mic = true); book.report("t", "live:1:1:fx")
        assertTrue(book.forget("t"))
        book.report("t", "live:1:1:fx")
        assertFalse("t" in book)
        assertFalse(book.forget("t"))
    }

    @Test fun onlyAFrameReportMayComeFromAFrame() {
        assertTrue(CallBook.isFrameReport("live:1:0:f9z"))
        for (m in listOf("live:1:0", "request", "stop", "keyframe", "live:1:0:f9z\nrequest", "live:2:0:fa", "live:1:0:x", "log:live:1:0:fa"))
            assertFalse(m, CallBook.isFrameReport(m))
        assertFalse(book.report("t", "live:yes"))
    }

    @Test fun onlyTheBrowsersOwnTaskEndsAShare() {
        assertTrue(TaskRemoval.endsBrowser("io.github.mackweb.browser.MainActivity"))
        assertTrue(TaskRemoval.endsBrowser("io.github.mackweb.browser.TodoEntry"))
        assertTrue(TaskRemoval.endsBrowser(null))
        assertFalse(TaskRemoval.endsBrowser("io.github.mackweb.browser.screenshare.CaptureRequestActivity"))
        assertFalse(TaskRemoval.endsBrowser("io.github.mackweb.browser.EntryActivity"))
    }
}
