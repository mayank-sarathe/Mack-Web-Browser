package io.github.mackweb.browser.ui

import org.junit.Assert.assertEquals
import org.junit.Test

class ThumbNameTest {
    @Test fun `the name matches the pictures already saved`() {
        val url = "https://example.com/a?b=1"
        val before = java.security.MessageDigest.getInstance("SHA-1").digest(url.toByteArray()).joinToString("") { "%02x".format(it) }.take(20)
        assertEquals("$before.webp", thumbName(url))
    }

    @Test fun `the part after the hash sign does not change the picture`() {
        assertEquals(thumbName("https://example.com/"), thumbName("https://example.com/#top"))
    }
}
