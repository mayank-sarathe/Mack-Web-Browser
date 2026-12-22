package io.github.mackdex.browser.engine

import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class MapPagesTest {
    @Test fun hiddenOnHomeInternalAndPlainSites() {
        for (u in listOf(UrlPolicy.BLANK, "mackdex://settings", "mackdex://about", "https://example.com/", "https://example.com/page?id=5", "https://www.google.com/search?q=maps", "https://news.example.org/maps-of-the-world", null, ""))
            assertFalse("pin should be hidden on $u", MapPages.showsPin(u))
    }
    @Test fun visibleOnMapServices() {
        for (u in listOf("https://www.google.com/maps", "https://www.google.com/maps/place/Delhi/@28.61,77.22,12z", "https://www.google.co.in/maps/@28.6,77.2,10z", "https://maps.google.com/?q=Delhi",
            "https://maps.app.goo.gl/abc123", "https://www.openstreetmap.org/#map=5/20/78", "https://www.bing.com/maps?cp=28~77", "https://maps.apple.com/?ll=1,2",
            "https://www.waze.com/live-map", "https://wego.here.com/", "https://yandex.com/maps/213/moscow/", "https://yandex.ru/maps/?ll=37.6,55.7"))
            assertTrue("pin should show on $u", MapPages.showsPin(u))
    }
    @Test fun visibleWhenTheAddressCarriesCoordinates() {
        assertTrue(MapPages.showsPin("https://example.com/place?ll=28.6139,77.2090"))
        assertFalse(MapPages.showsPin("https://www.bing.com/search?q=maps"))
        assertFalse(MapPages.showsPin("https://www.google.com/mail/maps"))
    }
    @Test fun googleMapsDetection() {
        assertTrue(MapPages.isGoogleMaps("https://www.google.com/maps/@28.6,77.2,15z")); assertTrue(MapPages.isGoogleMaps("https://maps.google.de/"))
        assertFalse(MapPages.isGoogleMaps("https://www.openstreetmap.org/")); assertFalse(MapPages.isGoogleMaps("https://www.google.com/search"))
    }
}

class FullPrecisionCoordsTest {
    private val exactLat = "28.61312022864921"; private val exactLng = "77.2294379076188"

    @Test fun coordOfKeepsEveryDigit() {
        val c = Coord.of(28.61312022864921, 77.2294379076188, Coord.Source.PIN)
        assertEquals(exactLat, c.lat); assertEquals(exactLng, c.lng); assertEquals("$exactLat, $exactLng", c.decimal)
    }
    @Test fun coordOfStripsOnlyMeaninglessZeros() {
        val c = Coord.of(12.5, -3.0, Coord.Source.GPS)
        assertEquals("12.5", c.lat); assertEquals("-3", c.lng)
        assertEquals("0.00001", Coord.plain(0.00001))   // never scientific notation
    }
    @Test fun pinTokensSurviveVerbatim() {
        val c = MapCoords.parse("https://www.google.com/maps/place/X/@28.6131202,77.2294379,17z/data=!3m1!4b1!4m6!3m5!1s0x0:0x1!8m2!3d$exactLat!4d$exactLng")!!
        assertEquals(Coord.Source.PIN, c.source); assertEquals(exactLat, c.lat); assertEquals(exactLng, c.lng)
    }
    @Test fun domTextSurvivesVerbatim() {
        val c = MapCoords.fromText("28.61312022864921, 77.2294379076188")!!
        assertEquals(exactLat, c.lat); assertEquals(exactLng, c.lng)
    }
    @Test fun mostPreciseCandidateWins() {
        val c = MapCoords.mostPrecise(listOf("Delhi 28.613120, 77.229438", "Copy $exactLat, $exactLng", "random 12.34, 56.78"))!!
        assertEquals(exactLat, c.lat); assertEquals(exactLng, c.lng); assertEquals(13, MapCoords.precision(c))
    }
    @Test fun noPairNoResult() { assertNull(MapCoords.mostPrecise(listOf("Price 12.5, 14.25", "nothing"))) }
}

class FaviconTest {
    @get:Rule val tmp = TemporaryFolder()
    private val png = byteArrayOf(0x89.toByte(), 0x50, 0x4E, 0x47, 0x0D, 0x0A, 0x1A, 0x0A, 1, 2, 3)
    private val pngBig = png + ByteArray(50)
    private val ico = byteArrayOf(0, 0, 1, 0, 1, 0, 16, 16, 0, 0)

    @Test fun parsesLinksBestFirst() {
        val html = """<head><link rel="icon" href="/f16.png" sizes="16x16"><link rel="apple-touch-icon" sizes="180x180" href="/t180.png">
            <link rel="shortcut icon" href="https://cdn.x.com/s.ico"><link rel="mask-icon" href="/m.svg"><link rel="icon" type="image/svg+xml" href="/i.svg"><link rel="icon" href="//cdn.x.com/32.png" sizes="32x32">"""
        val l = IconLinks.parse(html, "https://x.com/")
        assertEquals("https://x.com/t180.png", l.first().url)
        assertEquals(listOf("https://x.com/t180.png", "https://cdn.x.com/32.png", "https://x.com/f16.png", "https://cdn.x.com/s.ico"), l.map { it.url })
    }
    @Test fun planOrderPageLinksThenFaviconThenService() {
        val f = FaviconFetcher { _, _ -> null }
        val p = f.plan("example.com", "<link rel='apple-touch-icon' href='/a.png'><link rel='icon' href='/b.png'>", true).map { it.first }
        assertEquals(listOf("https://example.com/a.png", "https://example.com/b.png", "https://example.com/favicon.ico", "https://icons.duckduckgo.com/ip3/example.com.ico"), p)
        assertEquals(listOf("https://example.com/favicon.ico"), f.plan("example.com", null, false).map { it.first })
    }
    @Test fun localAndPrivateHostsNeverReachTheService() {
        for (h in listOf("localhost", "192.168.1.5", "intranet", "nas.local")) assertTrue(FaviconFetcher { _, _ -> null }.plan(h, null, true).none { "duckduckgo" in it.first })
        assertTrue(IconSources.isPublicHost("github.com"))
    }
    @Test fun fetchFallsThroughInOrder() {
        val asked = ArrayList<String>()
        val http = IconHttp { url, _ -> asked += url; when { url == "https://site.com/" -> "<link rel=icon href=/x.png>".toByteArray(); url.endsWith("favicon.ico") -> ico; else -> null } }
        val r = FaviconFetcher(http).fetch("site.com", true)!!
        assertEquals(IconRank.FAVICON, r.rank); assertEquals(listOf("https://site.com/", "https://site.com/x.png", "https://site.com/favicon.ico"), asked)
        val svc = FaviconFetcher { url, _ -> if ("duckduckgo" in url) png else null }.fetch("site.com", true)!!
        assertEquals(IconRank.SERVICE, svc.rank)
        assertNull(FaviconFetcher { url, _ -> if ("duckduckgo" in url) png else null }.fetch("site.com", false))
    }
    @Test fun diskCacheHitMissAndRanking() {
        val dir = tmp.newFolder("fav")
        val c = FaviconCache(dir)
        assertNull(c.peek("www.Example.com"))
        assertTrue(c.put("example.com", png, IconRank.SERVICE))
        assertArrayEquals(png, c.peek("www.example.com"))
        assertTrue(c.put("example.com", pngBig, IconRank.SERVICE))           // same source, larger picture: replaces
        assertFalse(c.put("example.com", png, IconRank.SERVICE))             // same source, smaller: kept as is
    }
    @Test fun betterRankReplacesWorseNeverTheReverse() {
        val c = FaviconCache(tmp.newFolder("f2"))
        c.put("a.com", png, IconRank.TAB)
        assertTrue(c.put("a.com", pngBig, IconRank.TOUCH)); assertEquals(IconRank.TOUCH, c.rank("a.com"))
        assertFalse(c.put("a.com", png, IconRank.TAB)); assertArrayEquals(pngBig, c.peek("a.com"))
        assertFalse(c.put("a.com", "not an image at all".toByteArray(), IconRank.TOUCH))
    }
    @Test fun survivesRestartAndNegativeCache() {
        val dir = tmp.newFolder("f3"); var now = 1_000L
        val c = FaviconCache(dir, clock = { now })
        c.put("b.com", png, IconRank.LINK)
        assertArrayEquals(png, FaviconCache(dir).peek("b.com"))               // a new instance reads the disk
        assertFalse(c.recentlyMissed("none.com")); c.markMissed("none.com"); assertTrue(c.recentlyMissed("none.com"))
        now += 25 * 3600_000L; assertFalse(c.recentlyMissed("none.com"))
        c.put("none.com", png, IconRank.FAVICON); assertFalse(c.recentlyMissed("none.com"))
    }
    @Test fun lruKeepsMemoryBounded() {
        val c = FaviconCache(tmp.newFolder("f4"), maxMem = 2)
        for (h in listOf("a.com", "b.com", "c.com")) c.put(h, png, IconRank.LINK)
        assertNotNull(c.peek("a.com"))   // evicted from memory but still on disk
    }
}

class BrandMarksTest {
    @Test fun everyBuiltInEngineHasALogo() { for (e in SearchEngines.BUILT_IN) assertTrue("logo for ${e.id}", e.id in BrandMarks.ENGINE_IDS) }
    @Test fun everyMeetingTileHasALogo() {
        for (n in listOf("Google Meet", "Teams", "Zoom", "Discord", "Zoho Meeting", "Webex", "Jitsi Meet", "meet.jit.si", "meeting.zoho.in", "web.webex.com", "teams.microsoft.com"))
            assertTrue(n, BrandMarks.meetingFor(n) in BrandMarks.MEETING_IDS)
        assertEquals(7, BrandMarks.MEETING_IDS.size)
    }
    @Test fun heartIsSolidRed() { assertTrue(BrandMarks.HEART.paths.single().fill == 0xFFE53935.toInt()) }
}

class ContextPolicyTest {
    @Test fun mapsOwnTheirContextMenu() {
        assertTrue(ContextPolicy.passesThrough("https://www.google.com/maps/@28.6,77.2,15z"))
        assertTrue(ContextPolicy.passesThrough("https://www.openstreetmap.org/#map=17/28.6/77.2"))
        assertTrue(ContextPolicy.passesThrough("https://maps.app.goo.gl/abc"))
    }
    @Test fun otherPagesKeepTheBrowserMenu() {
        assertFalse(ContextPolicy.passesThrough("https://example.com/"))
        assertFalse(ContextPolicy.passesThrough("https://www.google.com/search?q=maps"))
        assertFalse(ContextPolicy.passesThrough(null))
    }
}

class NetworkMainDocTest {
    @Test fun navigationEntryIsADocument() = assertEquals(DevLogic.Chip.DOC, DevLogic.kindOf("navigation", "https://example.com/"))
    @Test fun htmlMimeIsADocument() = assertEquals(DevLogic.Chip.DOC, DevLogic.kindOf("other", "https://example.com/x", "text/html; charset=utf-8"))
    @Test fun scriptsStayScripts() = assertEquals(DevLogic.Chip.JS, DevLogic.kindOf("script", "https://example.com/a.js"))
}

class TypedInternalAddressTest {
    @Test fun typedInternalAddressIsKept() = assertEquals("mackdex://settings", UrlPolicy.resolveInput("mackdex://settings"))
    @Test fun fragmentIsKept() = assertEquals("mackdex://settings#profiles", UrlPolicy.resolveInput("  mackdex://settings#profiles "))
    @Test fun unknownInternalPageSearches() = assertTrue(UrlPolicy.resolveInput("mackdex://nope").startsWith("https://duckduckgo.com/"))
}

class BookmarkImportNegativeTest {
    @Test fun binaryGarbageGivesNothing() = assertTrue(BookmarkIO.parse(String(ByteArray(2048) { (it * 31).toByte() }, Charsets.ISO_8859_1)).isEmpty())
    @Test fun emptyFileGivesNothing() = assertTrue(BookmarkIO.parse("").isEmpty())
    @Test fun unclosedAnchorGivesNothing() = assertTrue(BookmarkIO.parse("<DL><DT><A HREF=\"https://a.example\">Never closed").isEmpty())
    @Test fun unsafeSchemesAreDropped() = assertTrue(BookmarkIO.parse("<A HREF=\"javascript:alert(1)\">x</A><A HREF=\"file:///etc/passwd\">y</A><A HREF=\"intent://x\">z</A>").isEmpty())
    @Test fun goodLinksSurviveAmongGarbage() = assertEquals(listOf("https://ok.example/"), BookmarkIO.parse("\u0000\u0001<<<A HREF=\"https://ok.example/\">Ok</A>>>\u0002").map { it.url })
    @Test fun roundTripKeepsSpecialCharacters() {
        val m = listOf(BookmarkIO.Mark("A & B <c> \"q\"", "https://x.example/?a=1&b=2"))
        assertEquals(m, BookmarkIO.parse(BookmarkIO.export(m)))
    }
}
