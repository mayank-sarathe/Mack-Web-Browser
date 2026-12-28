package io.github.mackweb.browser.ui

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/** The bar claims a full translation only when every block was translated. */
class TranslatedStatusTest {
    private val pair = "French → English"

    @Test fun allTranslated() = assertEquals("French → English · Translated on this device", translatedStatus(pair, 40, 40))

    @Test fun someFailed() = assertEquals("Partly translated · French → English", translatedStatus(pair, 39, 40))

    @Test fun noneTranslated() = assertNull(translatedStatus(pair, 0, 40))
}
