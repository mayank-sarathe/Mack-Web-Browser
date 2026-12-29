package io.github.mackweb.browser.ui

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/** The bar claims a full translation only when every block was translated. */
class TranslatedStatusTest {
    private val pair = "French → English"
    private val english: (Int, String) -> String = { id, what ->
        StringResources.en(if (id == R.string.partly_translated) "partly_translated" else "translated_on_device").replace("%1\$s", what)
    }

    @Test fun allTranslated() = assertEquals("French → English · Translated on this device", translatedStatus(pair, 40, 40, english))

    @Test fun someFailed() = assertEquals("Partly translated · French → English", translatedStatus(pair, 39, 40, english))

    @Test fun noneTranslated() = assertNull(translatedStatus(pair, 0, 40, english))
}
