package io.github.mackweb.browser.ui

import io.github.mackweb.browser.engine.*
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test
import java.io.File
import java.time.ZoneOffset

class ShieldsRoutesAndParityTest {
    private class Mem : HistoryStorage { var t = ""; override fun read() = t; override fun write(text: String) { t = text } }
    private val my = File("src/main/assets/material-you/scripts/my-mackdex.js").readText()
    private val home = File("src/main/res/raw/home.html").readText()
    private val bridge = File("src/main/java/io/github/mackweb/browser/ui/MaterialYouBridge.kt").readText()

    private fun history(): ShieldsHistory = ShieldsHistory(Mem(), { 1_766_620_800_000L }, ZoneOffset.UTC).also { it.seedOnce(102, 8091); repeat(3) { _ -> it.record("https://ads.example.com/x?y=1") } }

    // ---- one snapshot feeds both Start Pages
    @Test fun classicAndMaterialYouGetTheSameNumbers() {
        val h = history()
        val payload = PrivacyPayload.json(PrivacyStatsSnapshot.of(h, showNumbers = true), meetings = true, protectedNow = true)
        val classic = JSONObject().put("privacy", payload).put("shortcuts", org.json.JSONArray()).put("icons", JSONObject()).put("mode", "SYSTEM").put("palette", JSONObject().put("id", "default"))
        val mine = MyState.build(classic, SearchEngines.BUILT_IN, "google", { null }, "missing").getJSONObject("privacy")
        for (k in listOf("today", "last7", "all", "bytesToday", "bytesAll", "msToday", "msAll", "dataToday", "dataAll", "timeToday", "timeAll", "visible", "gpc"))
            assertEquals(k, payload.get(k).toString(), mine.get(k).toString())
        assertEquals(105L, mine.getLong("today")); assertEquals(8094L, mine.getLong("all"))
        assertEquals(PrivacyEstimates.formatBytes(105 * PrivacyEstimates.BYTES_PER_BLOCK), mine.getString("dataToday"))
        assertEquals(PrivacyEstimates.formatMillis(8094 * PrivacyEstimates.MILLIS_PER_BLOCK), mine.getString("timeAll"))
    }
    @Test fun hiddenNumbersFlagTravelsInTheSamePayload() {
        val p = PrivacyPayload.json(PrivacyStatsSnapshot.of(history(), showNumbers = false), true, true)
        assertFalse(p.getBoolean("visible"))
    }
    @Test fun bothPagesReadTheSameKeysAndLabelTheScope() {
        for (src in listOf(my, home)) assertTrue(src.contains("p.today"))
        assertTrue(my.contains("dataToday") && my.contains("timeToday")) // Material You card: today's savings
        assertTrue(home.contains("p.dataAll") && home.contains("p.timeAll")) // Classic hero: all-time savings next to the all-time count
        assertTrue(my.contains("p.all") && home.contains("p.all")); assertTrue(my.contains("All-time") && home.contains("All-time"))
        assertTrue(my.contains("blocked today") && home.contains("blocked today"))
        assertFalse("old cumulative key", my.contains("p.blocked") || home.contains("p.blocked"))
    }

    // ---- the routes
    @Test fun aWebViewRefusesMackAddressesSoOpenMackCouldNeverWork() {
        assertFalse(UrlPolicy.isNavigable("mack://settings#privacy"))
        assertFalse("the page no longer asks through open:mack://", my.contains("open:mack://") || home.contains("open:mack://"))
    }
    @Test fun pageMessagesRouteToTheRightScreens() {
        assertEquals(InternalPage.SHIELDS to null, PageRoutes.parse("page:shields"))
        assertEquals(InternalPage.SETTINGS to "privacy", PageRoutes.parse("page:settings:privacy"))
        assertEquals(InternalPage.BOOKMARKS to null, PageRoutes.parse("page:bookmarks"))
        assertEquals(InternalPage.SETTINGS to null, PageRoutes.parse("page:settings:../../etc"))
        assertNull(PageRoutes.parse("page:nope")); assertNull(PageRoutes.parse("open:mack://shields")); assertNull(PageRoutes.parse("tab:mack://shields"))
        assertEquals(InternalPage.SHIELDS, InternalPage.parse("mack://shields")); assertEquals(InternalPage.SHIELDS, InternalPage.parse("mackdex://shields"))
        assertEquals("privacy", InternalPage.section("mack://settings#privacy"))
    }
    @Test fun theButtonsAndTheBridgeUseThoseMessages() {
        assertTrue(my.contains("send(\"page:shields\")")); assertTrue(my.contains("send(\"page:settings:privacy\")"))
        assertTrue(home.contains("page:shields"))
        assertTrue(bridge.contains("PageRoutes.parse(message)"))
    }
}
