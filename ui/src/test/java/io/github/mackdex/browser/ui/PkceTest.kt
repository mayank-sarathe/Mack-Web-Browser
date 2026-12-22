package io.github.mackdex.browser.ui

import org.junit.Assert.*
import org.junit.Test

class PkceTest {
    @Test fun rfc7636Example() = assertEquals("E9Melhoa2OwvFrEMTJguCHaoeK1t8URWbuGJSstw-cM", Pkce.challenge("dBjftJeZ4CVP-mB92K27uhbUJU1p1r_wW1gFWFOEjXk"))
    @Test fun verifierIsUrlSafeAndLongEnough() {
        val v = Pkce.verifier()
        assertTrue(v.length in 43..128); assertTrue(Regex("^[A-Za-z0-9_-]+$").matches(v)); assertNotEquals(v, Pkce.verifier())
    }
    @Test fun stateIsRandom() = assertNotEquals(Pkce.state(), Pkce.state())
}
