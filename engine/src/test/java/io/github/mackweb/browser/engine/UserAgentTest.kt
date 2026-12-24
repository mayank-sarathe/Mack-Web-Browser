package io.github.mackweb.browser.engine

import org.junit.Assert.*
import org.junit.Test

class UserAgentTest {
    private val webViewDefault = "Mozilla/5.0 (Linux; Android 16; Redmi Pad Pro Build/BP2A; wv) AppleWebKit/537.36 (KHTML, like Gecko) Version/4.0 Chrome/159.0.8154.107 Safari/537.36"

    @Test fun defaultWebViewUaIsNotClean() = assertFalse(UserAgents.isClean(webViewDefault))
    @Test fun mobileUaHasNoWvAndNoVersion() {
        val ua = UserAgents.mobile(webViewDefault)
        assertTrue(ua, UserAgents.isClean(ua)); assertFalse(ua.contains("; wv")); assertFalse(ua.contains("Version/"))
        assertTrue(ua.contains("Chrome/159.0.0.0 Mobile Safari"))
    }
    @Test fun desktopUaIsCleanAndKeepsMajor() {
        val ua = UserAgents.desktop(webViewDefault)
        assertTrue(UserAgents.isClean(ua)); assertTrue(ua.contains("Chrome/159.")); assertFalse(ua.contains("Mobile"))
    }
    @Test fun unknownDefaultFallsBackCleanly() {
        assertTrue(UserAgents.isClean(UserAgents.mobile(""))); assertTrue(UserAgents.isClean(UserAgents.desktop("garbage")))
    }
}
