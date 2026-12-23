package io.github.mackdex.browser.screenshare

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ShareFlowTest {
    private fun flow() = ShareFlow().also { assertTrue(it.asked()) }

    @Test fun mackdexReadyUsesIpc() {
        val f = flow()
        assertEquals(SourceKind.MACKDEX, f.consented(mackdexInstalled = true, mackdexTrusted = true))
        f.opened(); assertEquals(ShareFlow.Phase.SHARING, f.phase); assertFalse(f.fellBack)
    }

    @Test fun absentMackdexGoesStandalone() { assertEquals(SourceKind.STANDALONE, flow().consented(false, false)) }
    @Test fun wrongSignatureGoesStandalone() { assertEquals(SourceKind.STANDALONE, flow().consented(true, false)) }

    @Test fun workModeOffFallsBackOnce() {
        val f = flow(); f.consented(true, true)
        assertEquals(ShareFlow.Next.FALLBACK, f.onDenied(FrameClient.DENY_SWITCH_OFF))
        assertEquals(SourceKind.STANDALONE, f.source); assertTrue(f.fellBack)
        // the standalone source refusing is final: no second fallback
        assertEquals(ShareFlow.Next.FAIL, f.onDenied(FrameClient.DENY_SWITCH_OFF)); assertEquals(ShareFlow.Phase.IDLE, f.phase)
    }

    @Test fun callerAndHelperDenialsFallBack() {
        for (r in listOf(FrameClient.DENY_CALLER, FrameClient.DENY_HELPER)) { val f = flow(); f.consented(true, true); assertEquals(ShareFlow.Next.FALLBACK, f.onDenied(r)) }
    }

    @Test fun busyAndBadRequestDoNotFallBack() {
        for (r in listOf(FrameClient.DENY_BUSY, FrameClient.DENY_BAD_REQUEST)) { val f = flow(); f.consented(true, true); assertEquals(ShareFlow.Next.FAIL, f.onDenied(r)); assertEquals(ShareFlow.Phase.IDLE, f.phase) }
    }

    @Test fun mackdexNotAnsweringFallsBack() {
        val f = flow(); f.consented(true, true)
        assertEquals(ShareFlow.Next.FALLBACK, f.onUnavailable())
        assertEquals(ShareFlow.Next.FAIL, f.onUnavailable())
    }

    @Test fun userCancelOfAndroidPromptFailsCleanly() {
        val f = flow(); f.consented(false, false)
        assertEquals(ShareFlow.Next.FAIL, f.onDenied(0)); assertEquals(ShareFlow.Phase.IDLE, f.phase); assertEquals(null, f.source)
        assertTrue("a new request can start after a cancel", f.asked())
    }

    @Test fun secondRequestWhileBusyIsRefused() { val f = flow(); assertFalse(f.asked()); f.consented(true, true); assertFalse(f.asked()) }

    @Test fun declineAndEndReset() {
        val f = flow(); f.declined(); assertEquals(ShareFlow.Phase.IDLE, f.phase)
        assertTrue(f.asked()); f.consented(true, true); f.opened(); f.end()
        assertEquals(ShareFlow.Phase.IDLE, f.phase); assertEquals(null, f.source); assertFalse(f.fellBack)
    }

    @Test fun fallbackShareTearsDownCleanlyAndTheNextShareStartsOverOnMackdex() {
        val f = flow(); f.consented(true, true)
        assertEquals(ShareFlow.Next.FALLBACK, f.onUnavailable()); assertEquals(SourceKind.STANDALONE, f.source); assertTrue(f.fellBack)
        f.opened(); assertEquals(ShareFlow.Phase.SHARING, f.phase)
        assertFalse("no second share while one runs", f.asked())
        f.end()
        assertEquals(ShareFlow.Phase.IDLE, f.phase); assertEquals(null, f.source); assertFalse(f.fellBack)
        assertTrue(f.asked()); assertEquals(SourceKind.MACKDEX, f.consented(true, true))
    }

    @Test fun fitKeepsAspectAndEvenSize() {
        assertEquals(Pair(1280, 800), ProjectionService.fit(2560, 1600, 1280, 800))
        assertEquals(Pair(368, 800), ProjectionService.fit(1080, 2340, 1280, 800))
        assertEquals(Pair(640, 480), ProjectionService.fit(640, 480, 1280, 800)) // never scaled up
    }
}
