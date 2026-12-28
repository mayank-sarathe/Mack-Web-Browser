package io.github.mackweb.browser.engine

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class SentFormTest {
    private var now = 0L
    private val form = SentForm { now }
    private val on = "https://pay.example/next"

    @Test fun anUnknownAddressWhileAFormIsOnItsWayIsItsRedirect() {
        form.mainRequest("POST")
        assertTrue(form.isItsRedirect(on))
        assertFalse("one warning for one form", form.isItsRedirect(on))
    }
    @Test fun aPictureOrScriptIsNeverTakenForIt() {
        form.otherRequest("https://ads.example/a.png")
        form.mainRequest("POST")
        form.otherRequest("https://cdn.example/x.js#v1")
        assertFalse(form.isItsRedirect("https://ads.example/a.png"))
        assertFalse(form.isItsRedirect("https://cdn.example/x.js"))
        assertTrue(form.isItsRedirect(on))
    }
    @Test fun withoutASentFormThereIsNoWarning() {
        assertFalse(form.isItsRedirect(on))
        form.mainRequest("GET"); assertFalse(form.isItsRedirect(on))
        form.mainRequest("POST"); form.mainRequest("GET"); assertFalse("another page was asked for", form.isItsRedirect(on))
        form.mainRequest("POST"); form.ended(); assertFalse("the page arrived, failed or was stopped", form.isItsRedirect(on))
        form.mainRequest("POST"); now += SentForm.WAIT_MS + 1; assertFalse("too long ago", form.isItsRedirect(on))
    }
    @Test fun onlyTheLatestRequestsAreKept() {
        for (i in 0..SentForm.KEPT) form.otherRequest("https://a.example/$i")
        form.mainRequest("post")
        assertTrue(form.isItsRedirect("https://a.example/0"))
        form.mainRequest("POST")
        assertFalse(form.isItsRedirect("https://a.example/${SentForm.KEPT}"))
    }
}
