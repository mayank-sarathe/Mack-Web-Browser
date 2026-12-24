package io.github.mackweb.browser.engine

import org.junit.Assert.*
import org.junit.Test

class GoogleServicesTest {
    private val want = listOf("Account", "Search", "YouTube", "Maps", "Play", "News", "Gmail", "Meet", "Chat", "Drive", "Gemini", "Calendar", "Photos", "Translate")

    @Test fun catalogHasTheFourteenServicesInOrder() = assertEquals(want, GoogleServices.all.map { it.label })

    @Test fun everyLinkIsHttpsWithAHostAndNoneRepeats() {
        GoogleServices.all.forEach { assertTrue(it.url, it.url.startsWith("https://") && it.url.removePrefix("https://").substringBefore('/').contains('.')) }
        assertEquals(GoogleServices.all.size, GoogleServices.all.map { it.url }.toSet().size)
        assertEquals(GoogleServices.all.size, GoogleServices.all.map { it.id }.toSet().size)
        assertEquals(GoogleServices.all.size, GoogleServices.all.map { it.label }.toSet().size)
    }

    @Test fun fourColumnsGiveFourRows() = assertEquals(4, GoogleServices.all.chunked(GoogleServices.COLUMNS).size)

    // fit-content: a tall tablet shows everything, a short phone window clamps and scrolls.
    private val content = 1150   // px of card content at 2x density (about 575 dp)

    @Test fun tallTabletFitsContentWithoutScrolling() {
        val max = ProfileCardSizing.maxHeight(visTop = 0, visBottom = 1600, anchorTop = 150, anchorBottom = 210, anchorOnTop = true, touch = false, aboveMarginPx = 24, belowReservePx = 112, floorPx = 440)
        assertEquals(1278, max)
        assertEquals(content, ProfileCardSizing.height(content, max)); assertFalse(ProfileCardSizing.scrolls(content, max))
    }

    @Test fun compactPhoneClampsToTheRoomAboveTheBottomBar() {
        // 360 dp wide phone, 640 dp tall (1280 px): the avatar sits in the bottom bar, the card opens upwards.
        val max = ProfileCardSizing.maxHeight(visTop = 60, visBottom = 1280, anchorTop = 1160, anchorBottom = 1240, anchorOnTop = false, touch = true, aboveMarginPx = 24, belowReservePx = 112, floorPx = 440)
        assertEquals(1076, max)
        assertEquals(1076, ProfileCardSizing.height(1300, max)); assertTrue(ProfileCardSizing.scrolls(1300, max))
    }

    @Test fun aVeryShortWindowKeepsTheFloor() {
        assertEquals(440, ProfileCardSizing.maxHeight(0, 500, 300, 360, true, false, 24, 112, 440))
    }

    @Test fun widthKeepsAMarginOnNarrowPhones() {
        assertEquals(800, ProfileCardSizing.width(2000, 800))      // wide window: the card's own maximum
        assertEquals(676, ProfileCardSizing.width(720, 800))       // 360 dp phone at 2x: 94 %
    }
}
