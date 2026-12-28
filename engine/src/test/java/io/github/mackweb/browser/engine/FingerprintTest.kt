package io.github.mackweb.browser.engine

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class FingerprintTest {
    private val key = intArrayOf(1, -2, 3, 4)

    @Test fun signInPaymentAndMeetingHostsAreExempt() {
        listOf("accounts.google.com", "accounts.google.co.in", "login.microsoftonline.com", "x.okta.com", "razorpay.com", "api.stripe.com", "netbanking.hdfcbank.com",
            "meet.google.com", "us05web.zoom.us", "meeting.zoho.in", "discord.com", "web.whatsapp.com", "browser.mackdex.invalid", "PAYPAL.com.")
            .forEach { assertTrue(it, Fingerprint.exempt(it)) }
        listOf("example.com", "google.com", "notzoom.us", "zoom.us.evil.com", "evil-stripe.com").forEach { assertFalse(it, Fingerprint.exempt(it)) }
    }

    @Test fun theSiteSwitchBeatsTheGlobalOneAndShieldsOffBeatsBoth() {
        assertFalse(Fingerprint.protects(shieldsOn = true, global = false, site = null, exempt = false))
        assertTrue(Fingerprint.protects(shieldsOn = true, global = false, site = true, exempt = false))
        assertFalse(Fingerprint.protects(shieldsOn = true, global = true, site = false, exempt = false))
        assertFalse(Fingerprint.protects(shieldsOn = false, global = true, site = true, exempt = false))
        assertFalse(Fingerprint.protects(shieldsOn = true, global = true, site = true, exempt = true))
    }

    @Test fun rulesListOnlyTheHostsThatDifferFromTheDefault() {
        val off = Fingerprint.rules(true, false, mapOf("a.com" to false, "b.com" to true), mapOf("c.com" to true, "d.com" to false))
        assertEquals(Fingerprint.Rules(false, listOf("c.com")), off)
        val on = Fingerprint.rules(true, true, mapOf("a.com" to false, "b.com" to true), mapOf("c.com" to true, "d.com" to false))
        assertEquals(Fingerprint.Rules(true, listOf("a.com", "d.com")), on)
        // Shields off by default: only a site with Shields up is protected.
        assertEquals(Fingerprint.Rules(false, listOf("b.com")), Fingerprint.rules(false, true, mapOf("b.com" to true), emptyMap()))
    }

    @Test fun nothingIsAddedToPagesWhileNothingIsProtected() {
        assertEquals("", Fingerprint.script(Fingerprint.rules(true, false, emptyMap(), emptyMap()), key))
        assertEquals("", Fingerprint.script(Fingerprint.rules(true, false, mapOf("a.com" to true), mapOf("b.com" to false)), key))
    }

    @Test fun theScriptCarriesTheRulesAndNoInterface() {
        val js = Fingerprint.script(Fingerprint.Rules(false, listOf("c.com", "bad\"];alert(1)//")), key)
        assertTrue(js.contains("var DEF=false,EXC=[\"c.com\"],"))
        assertTrue(js.contains("KEY=[1,-2,3,4]"))
        assertFalse(js.contains("alert(1)"))
        assertFalse(js.contains("postMessage") || js.contains("__mdx"))
    }
}
