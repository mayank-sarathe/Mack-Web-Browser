package io.github.mackweb.browser.engine

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ClearDataTest {
    @Test fun theStartingChoiceIsWhatClearingDidBefore() {
        val s = ClearSelection()
        assertTrue(s.history); assertTrue(s.siteData); assertFalse(s.downloads); assertEquals(ClearRange.ALL, s.range)
    }

    @Test fun theSummaryNamesTheRangeAndSaysCookiesAreAllTime() {
        val text = ClearDataText.summary(ClearSelection(ClearRange.HOUR, downloads = true))
        assertTrue(text.contains("history and recently closed tabs from the last hour"))
        assertTrue(text.contains("cookies, site data and cache from all time"))
        assertTrue(text.contains("download list from the last hour"))
        assertTrue(text.contains("signed out"))
        assertFalse(text.contains("Shields"))
    }

    @Test fun onlyWhatIsTickedIsNamed() {
        val text = ClearDataText.summary(ClearSelection(history = false, siteData = false, downloads = true))
        assertFalse(text.contains("cookies")); assertFalse(text.contains("history")); assertFalse(text.contains("signed out"))
        assertEquals("Choose what to delete.", ClearDataText.summary(ClearSelection(history = false, siteData = false)))
    }

    @Test fun theShieldsRecordGoesOnlyWithAllOfHistory() {
        assertTrue(ClearSelection().shieldsRecord)
        assertFalse(ClearSelection(ClearRange.DAY).shieldsRecord)
        assertFalse(ClearSelection(history = false).shieldsRecord)
    }

    @Test fun theScreenSaysWhoseDataGoes() {
        assertTrue(ClearDataText.scope("Work", guest = false, sharedSiteData = false).contains("Only the current profile, \u201CWork\u201D"))
        assertTrue(ClearDataText.scope("Guest", guest = true, sharedSiteData = false).startsWith("Only this Guest session"))
        assertTrue(ClearDataText.scope("Work", guest = false, sharedSiteData = true).contains("cleared for all of them"))
    }
}
