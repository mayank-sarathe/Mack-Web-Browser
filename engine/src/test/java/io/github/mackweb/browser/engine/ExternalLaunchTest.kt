package io.github.mackweb.browser.engine

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ExternalLaunchTest {
    @Test fun theWordsFollowWhatIsLaunched() {
        val q = ExternalLaunch.question("shop.example", "upi://pay?pa=x", "android.intent.action.VIEW", null)
        assertTrue(q, q.startsWith("shop.example wants to open a UPI payment app."))
        assertTrue(q, q.contains("another app on your device") && q.endsWith("upi://pay?pa=x"))
        assertTrue(ExternalLaunch.question("a", "xyz://host", null, null).contains("wants to open another app."))
    }

    @Test fun aNamedAppIsNamedAndAnIntentWithoutDataShowsItsAction() {
        val q = ExternalLaunch.question("a", null, "android.settings.SETTINGS", "com.example.pay")
        assertTrue(q, q.contains("this app on your device: com.example.pay"))
        assertTrue(q, q.endsWith("action: android.settings.SETTINGS"))
    }

    @Test fun hiddenCharactersGoAndLongTextIsCut() {
        assertEquals("abc", ExternalLaunch.clean("a\u202Eb\nc"))
        val long = ExternalLaunch.clean("x".repeat(500))
        assertEquals(141, long.length)
        assertFalse(long.endsWith("x"))
    }
}
