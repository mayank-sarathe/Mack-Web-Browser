package io.github.mackweb.browser.shields

import io.github.mackweb.browser.engine.FilterLists
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

class CookieEngineWiringTest {
    private fun src(name: String) = File("src/main/java/io/github/mackweb/browser/shields/$name").readText()

    @Test fun theCookieEngineIsSeparateSweptAsItsOwnSlotAndRunsNoScriptlets() {
        val e = src("AdblockEngine.kt")
        assertTrue(e.contains("compiled(cache, \"cookies\"") && e.contains("\"maximum\", \"cookies\""))
        assertTrue("scriptlets come from the ad engines only", e.contains("handlesFor(state, mode).map { NativeShields.nativeScriptlets"))
        assertTrue(FilterLists.COOKIES.size == 2 && src("FilterManager.kt").contains("FilterLists.COOKIES"))
    }

    @Test fun forgettingASiteAlsoDropsItsCookieBannerSwitch() {
        val forget = src("SiteShields.kt").substringAfter("fun forget(gone").substringBefore("fun setMode")
        assertTrue(forget.contains("cookieSites.remove(it)") && forget.contains("putString(\"cookie_sites\""))
    }
}
