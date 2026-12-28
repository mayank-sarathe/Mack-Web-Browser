package io.github.mackweb.browser.shields

import org.junit.Assert.*
import org.junit.Test

class TrustedRuleTest {
    @Test fun onlyUblocksOwnListsMayCallATrustedScriptlet() {
        val rule = "site.example##+js(trusted-prevent-xhr, /ad/, body)"
        for (own in listOf("dl/ua-unbreak", "bundled/ua-unbreak.lst", "dl/ua-filters", "dl/ua-cookies")) assertTrue(own, FilterFiles.allowedRule(own, rule))
        for (other in listOf("dl/adg-mobile", "dl/hagezi-pro", "bundled/easylist.lst", "dl/easylist-cookie"))
            for (l in listOf(rule, "##+js( trusted-prevent-xhr, x)", "a.example##+js('trusted-prevent-xhr', x)")) assertFalse("$other $l", FilterFiles.allowedRule(other, l))
    }

    @Test fun everyOtherRuleAndExceptionStays() {
        for (l in listOf("||ads.example^", "a.example##+js(prevent-xhr, x)", "a.example##+js(set, trusted-thing, 1)", "a.example#@#+js(trusted-prevent-xhr, x)", "a.example##.trusted-x"))
            assertTrue(l, FilterFiles.allowedRule("dl/adg-mobile", l))
    }
}
