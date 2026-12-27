package io.github.mackweb.browser.engine

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class HttpAuthPolicyTest {
    private val load = HttpAuthPolicy.PageLoad()
    private fun ask(page: String?, host: String) = load.challenge(page, host, "Router", false)

    @Test fun onlyThePagesOwnHostMayAsk() {
        assertNotNull(ask("http://192.168.1.1/", "192.168.1.1"))
        assertNotNull(ask("https://Example.com:8443/a", "example.com:8443"))
        assertNotNull(ask("http://[::1]:8080/", "::1"))
        assertNull(ask("https://example.com/", "evil.com"))
        assertNull(ask("https://example.com/", "img.example.com"))
        assertNull(ask("https://example.com/?u=https://evil.com/", "evil.com"))
        assertNull(ask(null, "example.com"))
        assertNull(ask("about:blank", ""))
    }

    @Test fun anHttpPageIsCalledUnencrypted() {
        val http = ask("http://a.test/", "a.test")!!
        assertFalse(http.encrypted)
        assertTrue(HttpAuthPolicy.message(http).contains(HttpAuthPolicy.UNENCRYPTED))
        val https = ask("https://a.test/", "a.test")!!
        assertTrue(https.encrypted)
        assertFalse(HttpAuthPolicy.message(https).contains(HttpAuthPolicy.UNENCRYPTED))
        assertFalse(HttpAuthPolicy.message(https).contains(HttpAuthPolicy.REFUSED))
        assertTrue(HttpAuthPolicy.message(load.challenge("https://a.test/", "a.test", "", true)!!).startsWith(HttpAuthPolicy.REFUSED))
    }

    @Test fun threeAttemptsPerPageLoad() {
        repeat(HttpAuthPolicy.MAX_ATTEMPTS) {
            assertNotNull(ask("http://a.test/", "a.test"))
            assertTrue(load.answered(HttpAuthPolicy.Login("u", "wrong")))
        }
        assertNull(ask("http://a.test/", "a.test"))
        load.started()
        assertNotNull(ask("http://a.test/", "a.test"))
    }

    @Test fun oneEntryForSeveralRequestsCountsOnce() {
        val one = HttpAuthPolicy.Login("u", "p")
        repeat(10) { assertTrue(load.answered(one)) }
        assertNotNull(ask("http://a.test/", "a.test"))
    }

    @Test fun aNoIsKeptUntilTheNextPageLoad() {
        assertFalse(load.answered(null))
        assertNull(ask("http://a.test/", "a.test"))
        load.started()
        assertNotNull(ask("http://a.test/", "a.test"))
    }

    @Test fun theRealmIsQuotedAndCannotDisguiseItself() {
        assertEquals("\"Admin 'x' y\"", HttpAuthPolicy.realmText(" Admin \"x\"\n\u202E y "))
        assertNull(HttpAuthPolicy.realmText(" \u0000 "))
        assertEquals(123, HttpAuthPolicy.realmText("a".repeat(500))!!.length)
    }

    @Test fun aLoginNeverPrintsItsPassword() {
        assertFalse(HttpAuthPolicy.Login("name", "secret").toString().contains("secret"))
    }
}
