package io.github.mackdex.browser.shields

import io.github.mackdex.browser.engine.SafeHosts
import org.junit.Assert.*
import org.junit.Test
import java.io.File

class ShieldModesTest {
    @Test fun threeProtectionLevelsPlusOffInOrder() {
        assertEquals(listOf("STANDARD", "STRICT", "MAXIMUM", "OFF"), ShieldsMode.entries.map { it.name })
        assertEquals(listOf("Standard", "Strict", "Maximum", "Off"), ShieldsMode.entries.map { it.label })
    }
    @Test fun standardIsTheDefaultWhateverIsStored() {
        assertEquals(ShieldsMode.STANDARD, ShieldsMode.parse(null)); assertEquals(ShieldsMode.STANDARD, ShieldsMode.parse("nonsense"))
        for (m in ShieldsMode.entries) assertEquals(m, ShieldsMode.parse(m.name))
    }
    @Test fun strictAndMaximumShareStrictBehaviours() {
        assertTrue(ShieldsMode.STRICT.strictLike); assertTrue(ShieldsMode.MAXIMUM.strictLike)
        assertFalse(ShieldsMode.STANDARD.strictLike); assertFalse(ShieldsMode.OFF.strictLike)
    }
}

/** Indian SSO / UPI / net-banking safety: these must keep working in Standard, Strict and Maximum. */
class SsoUpiSafetyTest {
    private val page = "https://shop.example.in/checkout"

    @Test fun paymentAndSignInRequestsAreNeverBlockedWhileProtectionIsOn() {
        for (u in listOf("https://checkout.razorpay.com/v1/checkout.js", "https://api.razorpay.com/v1/payments", "https://securegw.paytm.in/theia/api",
            "https://mercury.phonepe.com/transact/pg", "https://www.npci.org.in/x.js", "https://accounts.google.com/gsi/client", "https://login.microsoftonline.com/common/oauth2/v2.0/authorize",
            "https://pay.google.com/gp/p/js/pay.js", "https://js.stripe.com/v3/", "https://www.paypal.com/sdk/js"))
            assertTrue(u, SsoAllowlist.covers(u, page))
    }
    @Test fun lookalikeHostsAreNotCovered() {
        for (u in listOf("https://razorpay.com.evil.example/x.js", "https://notpaytm.com/x.js", "https://tracker.example/razorpay.com/x.js", "https://phonepe.com.cn.example/a.js"))
            assertFalse(u, SsoAllowlist.covers(u, page))
    }
    @Test fun adsOnAPaymentPageAreStillCoveredByTheNormalRules() {
        assertFalse(SsoAllowlist.covers("https://securepubads.g.doubleclick.net/tag/js/gpt.js", "https://checkout.razorpay.com/"))
        assertFalse(SsoAllowlist.covers("https://www.googletagmanager.com/gtm.js", "https://secure.paytm.com/"))
    }
    @Test fun scriptletsAndCosmeticsStayOffOnSignInPaymentAndBankHostsInEveryMode() {
        for (h in listOf("accounts.google.com", "login.microsoftonline.com", "checkout.razorpay.com", "paytm.com", "phonepe.com", "www.npci.org.in", "netbanking.hdfcbank.com", "retail.onlinesbi.sbi"))
            assertTrue(h, SafeHosts.noPageEdits(h))
    }
    @Test fun theBundledStrictListWouldBlockSomeSignInScriptsWhichTheAllowlistThenPasses() {
        fun lines(n: String) = File("src/main/assets/filters/$n").readLines().map { it.trim() }.filter { it.isNotEmpty() && !it.startsWith("#") && !it.startsWith("!") }
        val e = HostListEngine(lines("standard.txt"), lines("strict.txt"))
        val u = "https://accounts.google.com/gsi/client"
        assertTrue(e.matches(u, "accounts.google.com", "shop.example.in", true, true))
        assertTrue(SsoAllowlist.covers(u, page))
    }
}
