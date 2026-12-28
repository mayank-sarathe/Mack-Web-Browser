package io.github.mackweb.browser.engine

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.Base64

class CookieClicksTest {
    @Test fun onlyClickRulesForNamedSitesAndTheirExceptionsAreTaken() {
        listOf(
            "site.example##+js(trusted-click-element, button.reject)",
            "a.example,b.*##+js(trusted-click-element, #no, , 1000)",
            "site.example#@#+js(trusted-click-element, button.reject)",
            "site.example#@#+js()",
            "#@#+js(trusted-click-element)",
        ).forEach { assertTrue(it, CookieClicks.isClickRule(it)) }
        listOf(
            "##+js(trusted-click-element, button)",
            "*##+js(trusted-click-element, button)",
            "site.example##+js(trusted-set-cookie, consent, yes)",
            "site.example##+js(set-constant, adsEnabled, false)",
            "site.example##+js(trusted-click-element-x, button)",
            "site.example##.banner",
            "site.example#@#+js(set-constant, a, b)",
            "||ads.example^",
            "! site.example##+js(trusted-click-element, button)",
        ).forEach { assertFalse(it, CookieClicks.isClickRule(it)) }
    }

    @Test fun onlyUblocksCookieListIsTrusted() {
        assertTrue(FilterLists.COOKIES.any { it.id == CookieClicks.TRUSTED_LIST && "uAssets/filters/" in it.url })
        assertFalse(FilterLists.ALL.any { it.id == CookieClicks.TRUSTED_LIST })
    }

    @Test fun theResourceCarriesTheScriptAndAsksForPermission() {
        val json = CookieClicks.resourcesJson("function f(){}")
        assertTrue(json.contains("\"permission\":1") && json.contains("\"name\":\"trusted-click-element.js\""))
        assertTrue(json.contains(Base64.getEncoder().encodeToString("function f(){}".toByteArray())))
    }
}
