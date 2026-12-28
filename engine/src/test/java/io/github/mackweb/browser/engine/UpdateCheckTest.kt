package io.github.mackweb.browser.engine

import io.github.mackweb.browser.engine.UpdateCheck.Screen
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.ByteArrayInputStream
import java.net.HttpURLConnection
import java.net.URL

class UpdateCheckTest {
    private val day = UpdateCheck.INTERVAL_MS
    private val free = Screen(inFront = true, privateTab = false, guest = false, setupPending = false, covered = false, otherOnTop = false)

    private fun json(tag: String, draft: Boolean = false, pre: Boolean = false) =
        """{"url":"https://api.github.com/x","html_url":"https://evil.example/","tag_name":"$tag","draft":$draft,"prerelease":$pre,"assets":[{"size":18817516}],"body":"a \"line\"\r\n"}"""

    @Test fun versionsCompareByNumber() {
        assertTrue(UpdateCheck.isNewer("v2.0.12", "2.0.11"))
        assertTrue("not by text", UpdateCheck.isNewer("v2.0.11", "2.0.9"))
        assertTrue(UpdateCheck.isNewer("v2.1.0", "2.0.99"))
        assertTrue(UpdateCheck.isNewer("v3.0", "2.9.9"))
        assertTrue(UpdateCheck.isNewer("v2.0.11.1", "2.0.11"))
    }

    @Test fun anOlderOrEqualOrUnreadableVersionIsNeverNewer() {
        for (tag in listOf("v2.0.11", "2.0.11", "v2.0.11.0", "v2.0.10", "v1.9.99", "v2.0", null, "", "latest", "v3.0.0-beta", "v3", "v99999.0.0", "3.0.0 "))
            assertFalse("$tag", UpdateCheck.isNewer(tag, "2.0.11"))
        assertFalse("unknown installed version", UpdateCheck.isNewer("v9.0.0", ""))
    }

    @Test fun onlyAPublishedReleaseWithAVersionTagIsAccepted() {
        assertEquals("v2.0.12", UpdateCheck.latestTag(json("v2.0.12")))
        assertNull(UpdateCheck.latestTag(json("v2.0.12", draft = true)))
        assertNull(UpdateCheck.latestTag(json("v2.0.12", pre = true)))
        assertNull(UpdateCheck.latestTag(json("v2.0.12/../../../evil")))
        assertNull(UpdateCheck.latestTag(json("nightly")))
        for (odd in listOf("", "null", "[]", "<html>", """{"message":"API rate limit exceeded"}""", """{"tag_name":"v2.0.12"}""",
            """{"tag_name":2,"draft":false,"prerelease":false}""", "[".repeat(10_000), json("v2.0.12").dropLast(5)))
            assertNull(odd.take(40), UpdateCheck.latestTag(odd))
    }

    @Test fun thePageIsAlwaysOurs() {
        assertEquals("https://github.com/mayank-sarathe/Mack-Web-Browser/releases/tag/v2.0.12", UpdateCheck.pageUrl("v2.0.12"))
        assertEquals("https://github.com/mayank-sarathe/Mack-Web-Browser/releases/latest", UpdateCheck.pageUrl("@evil.example"))
    }

    @Test fun atMostOnceADayAndNotWhileOff() {
        val now = 100 * day
        assertTrue(UpdateCheck.checkDue(true, now, null))
        assertFalse(UpdateCheck.checkDue(false, now, null))
        assertFalse(UpdateCheck.checkDue(true, now, now))
        assertFalse(UpdateCheck.checkDue(true, now, now - day + 1))
        assertTrue(UpdateCheck.checkDue(true, now, now - day))
        assertFalse("clock set back a little", UpdateCheck.checkDue(true, now, now + 1000))
        assertTrue("clock was far ahead", UpdateCheck.checkDue(true, now, now + 30 * day))
    }

    @Test fun announcedOncePerNewVersion() {
        fun show(latest: String?, announced: String?, on: Boolean = true) = UpdateCheck.shouldShow(on, latest, "2.0.11", announced, free)
        assertTrue(show("v2.0.12", null))
        assertTrue(show("v2.0.13", "v2.0.12"))
        assertFalse(show("v2.0.12", "v2.0.12"))
        assertFalse("a release that was taken back", show("v2.0.12", "v2.0.13"))
        assertFalse(show("v2.0.11", null))
        assertFalse(show(null, null))
        assertFalse(show("v2.0.12", null, on = false))
    }

    @Test fun neverOverAPrivateTabTheGuideOrADialog() {
        for (s in listOf(free.copy(inFront = false), free.copy(privateTab = true), free.copy(guest = true), free.copy(setupPending = true), free.copy(covered = true), free.copy(otherOnTop = true)))
            assertFalse("$s", UpdateCheck.shouldShow(true, "v2.0.12", "2.0.11", null, s))
        assertFalse("a menu opened later does not take the notice away", free.copy(otherOnTop = true).mustHide)
        assertTrue(free.copy(privateTab = true).mustHide)
    }

    private class Reply(url: URL, private val code: Int, private val body: String) : HttpURLConnection(url) {
        val headers = HashMap<String, String>()
        override fun setRequestProperty(key: String, value: String) { headers[key] = value }
        override fun getResponseCode() = code
        override fun getInputStream() = ByteArrayInputStream(body.toByteArray())
        override fun connect() {}
        override fun disconnect() {}
        override fun usingProxy() = false
    }

    @Test fun theRequestCarriesNothingButAGenericName() {
        var sent: Reply? = null
        assertEquals("v2.0.12", UpdateCheck.fetch { Reply(it, 200, json("v2.0.12")).also { r -> sent = r } })
        assertEquals("https://api.github.com/repos/mayank-sarathe/Mack-Web-Browser/releases/latest", sent!!.getURL().toString())
        assertEquals(mapOf("User-Agent" to "MackWebBrowser-UpdateCheck", "Accept" to "application/vnd.github+json"), sent!!.headers)
        assertFalse(sent!!.getInstanceFollowRedirects())
    }

    @Test fun failuresAreSilent() {
        for (code in listOf(301, 403, 404, 429, 500)) assertNull(UpdateCheck.fetch { Reply(it, code, json("v2.0.12")) })
        assertNull("too long to be read", UpdateCheck.fetch { Reply(it, 200, json("v2.0.12") + " ".repeat(UpdateCheck.MAX_BYTES)) })
        assertNull(UpdateCheck.fetch { throw java.io.IOException("offline") })
    }
}
