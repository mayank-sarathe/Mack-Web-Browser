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

    @Test fun onlyTheClickEngineIsBuiltWithPermissionAndGivenTheClickScript() {
        val e = src("AdblockEngine.kt")
        assertTrue(Regex("nativeNewTrusted").findAll(e).count() == 1 && e.contains("compiled(cache, \"cookie-clicks\", clickIn, NativeShields::nativeNewTrusted)"))
        assertTrue(Regex("CookieClicks.resourcesJson").findAll(e).count() == 1 && e.contains("nativeUseResources(clickHandle, CookieClicks.resourcesJson(script))"))
        assertTrue(e.contains("filter(CookieClicks::isClickRule)") && e.contains("\"cookies\", \"cookie-clicks\""))
        assertTrue(src("FilterFiles.kt").contains("it.id == CookieClicks.TRUSTED_LIST"))
        assertTrue(File("src/main/assets/filters/trusted-click-element.js").readText().startsWith("function mdxTrustedClick("))
        assertTrue("the ad lists must not gain the scriptlet", !File("src/main/assets/filters/resources.json").readText().contains("trusted-click-element"))
    }

    @Test fun forgettingASiteAlsoDropsItsCookieBannerSwitch() {
        val forget = src("SiteShields.kt").substringAfter("fun forget(gone").substringBefore("fun setMode")
        assertTrue(forget.contains("cookieSites.remove(it)") && forget.contains("putString(\"cookie_sites\""))
    }
}
