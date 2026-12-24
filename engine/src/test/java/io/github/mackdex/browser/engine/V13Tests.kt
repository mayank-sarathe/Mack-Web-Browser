package io.github.mackdex.browser.engine

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class MackSchemeTest {
    @Test fun bothSchemesOpenTheSamePages() {
        for (p in InternalPage.entries) {
            assertEquals(p, InternalPage.parse("mack://${p.host}"))
            assertEquals(p, InternalPage.parse("mackdex://${p.host}"))
            assertEquals(p, InternalPage.parse("MACK://${p.host}/x?y#z"))
        }
        assertNull(InternalPage.parse("mack://nothing"))
        assertNull(InternalPage.parse("https://mack.example/about"))
    }
    @Test fun pagesAreShownUnderTheNewScheme() {
        assertEquals("mack://about", InternalPage.ABOUT.url)
        assertEquals("mack://downloads", InternalPage.DOWNLOADS.url)
        assertEquals("mack://settings/appearance", InternalPage.canonical("mackdex://settings/appearance"))
        assertEquals("https://a.com/mackdex://", InternalPage.canonical("https://a.com/mackdex://"))
    }
    @Test fun sectionsWorkInBothSchemes() {
        assertEquals("profiles", InternalPage.section("mack://settings#profiles"))
        assertEquals("profiles", InternalPage.section("mackdex://settings/profiles"))
    }
    @Test fun omniboxTextWithEitherSchemeIsKeptForTheUiToOpen() {
        assertEquals("mack://history", UrlPolicy.resolveInput("mack://history"))
        assertEquals("mackdex://history", UrlPolicy.resolveInput("mackdex://history"))
    }
    @Test fun internalSchemeHelperIsNotFooledByLookalikes() {
        assertTrue(InternalPage.hasInternalScheme("  mack://x")); assertTrue(InternalPage.hasInternalScheme("mackdex://x"))
        assertFalse(InternalPage.hasInternalScheme("mackdexx://x")); assertFalse(InternalPage.hasInternalScheme("https://mack://")); assertFalse(InternalPage.hasInternalScheme(null))
    }
}

class DesktopBannerPolicyTest {
    private val R = DesktopBannerPolicy.Reason.entries
    @Test fun shownWhenNeededAndOff() {
        assertTrue(DesktopBannerPolicy.shouldShow(DesktopBannerPolicy.reasonFor(sharing = false, fromMackDex = true, desktopChrome = true), desktopOn = false, dismissed = false))
        assertTrue(DesktopBannerPolicy.shouldShow(DesktopBannerPolicy.reasonFor(true, false, false), false, false))
    }
    @Test fun hiddenWhenAlreadyOnDismissedOrNotNeeded() {
        val r = DesktopBannerPolicy.reasonFor(false, true, true)
        assertFalse(DesktopBannerPolicy.shouldShow(r, desktopOn = true, dismissed = false))
        assertFalse(DesktopBannerPolicy.shouldShow(r, desktopOn = false, dismissed = true))
        assertFalse(DesktopBannerPolicy.shouldShow(DesktopBannerPolicy.reasonFor(false, false, false), false, false))
    }
    @Test fun shareWordingWinsWhenSharing() {
        assertEquals(DesktopBannerPolicy.Reason.SHARE, DesktopBannerPolicy.reasonFor(true, true, true))
        assertEquals("Desktop site recommended for screen sharing", DesktopBannerPolicy.Reason.SHARE.text)
        assertEquals("Desktop sites requested by default", DesktopBannerPolicy.Reason.WORK_MODE.text)
        assertTrue(R.size == 3)
    }
}

class DownloadBannerTest {
    @Test fun subtitleFollowsNotificationPermission() {
        assertEquals("See notification for download status", DownloadBannerText.subtitle(true))
        assertEquals("See Downloads for status", DownloadBannerText.subtitle(false))
    }
    @Test fun titleShowsTheNameOnceKnownAndDetailsGoToDownloads() {
        assertEquals("Downloading file\u2026", DownloadBannerText.title(null))
        assertEquals("Downloading a.zip", DownloadBannerText.title("a.zip"))
        assertEquals("mack://downloads", DownloadBannerText.detailsUrl)
        assertEquals(InternalPage.DOWNLOADS, InternalPage.parse(DownloadBannerText.detailsUrl))
    }
    @Test fun bannersStackWithoutOverlap() {
        assertTrue(BannerStack.offsetDp(1) >= BannerStack.offsetDp(0) + 56)
    }
}

class FileNamesTest {
    @Test fun sanitiseRemovesSeparatorsDotDotAndNul() {
        assertEquals("passwd", FileNames.sanitize("../../etc/passwd").substringAfterLast('_'))
        assertFalse(FileNames.sanitize("a/b\\c").any { it == '/' || it == '\\' })
        assertFalse(FileNames.sanitize("x..y.txt").contains(".."))
        assertFalse(FileNames.sanitize("bad\u0000name.txt").contains('\u0000'))
        assertEquals("download", FileNames.sanitize(".."))
        assertEquals("download", FileNames.sanitize("   "))
        assertEquals("fallback", FileNames.sanitize("///", "x").let { if (it == "___") "fallback" else it })
        assertTrue(FileNames.sanitize("a".repeat(300)).length <= 120)
    }
    @Test fun collisionsGetNumbers() {
        assertEquals("file.dat", FileNames.unique("file.dat", listOf("other.dat")))
        assertEquals("file (1).dat", FileNames.unique("file.dat", listOf("file.dat")))
        assertEquals("file (2).dat", FileNames.unique("file.dat", listOf("FILE.dat", "file (1).dat")))
        assertEquals("noext (1)", FileNames.unique("noext", listOf("noext")))
        assertEquals(".hidden (1)", FileNames.unique(".hidden", listOf(".hidden")))
    }
    @Test fun riskAndExtensionWarnings() {
        assertTrue(FileNames.isRisky("setup.EXE")); assertTrue(FileNames.isRisky("app.apk")); assertFalse(FileNames.isRisky("photo.png"))
        assertTrue(FileNames.extensionChanged("a.pdf", "a.exe")); assertTrue(FileNames.extensionChanged("a.pdf", "a")); assertFalse(FileNames.extensionChanged("a.pdf", "b.PDF"))
    }
}

class SavePathsTest {
    @Test fun targetsRoundTrip() {
        for (t in listOf(SaveTarget.Downloads(""), SaveTarget.Downloads("Mack"), SaveTarget.Downloads("a/b"), SaveTarget.Tree("content://x/tree/y")))
            assertEquals(t, SaveTarget.decode(t.encode()))
        assertEquals(SaveTarget.DEFAULT, SaveTarget.decode(null)); assertEquals(SaveTarget.DEFAULT, SaveTarget.decode("garbage")); assertEquals(SaveTarget.DEFAULT, SaveTarget.decode("tree:"))
    }
    @Test fun subfoldersCannotEscapeDownloads() {
        assertEquals("a/b", SavePaths.cleanSubfolder("/a/../b/./"))
        assertEquals("", SavePaths.cleanSubfolder("../.."))
        assertEquals("Mack", SavePaths.cleanSubfolder("Mack\\"))
        assertEquals("Download/Mack", SavePaths.relativePath(SaveTarget.Downloads("Mack"))); assertEquals("Download", SavePaths.relativePath(SaveTarget.Downloads()))
        assertEquals(SaveTarget.Downloads("x"), SaveTarget.decode("dl:../x"))
    }
    @Test fun revokedOrDeletedFolderFallsBackToDownloads() {
        val tree = SaveTarget.Tree("content://t")
        assertTrue(SavePaths.resolve(tree, treeUsable = false).fellBack); assertEquals(SaveTarget.DEFAULT, SavePaths.resolve(tree, false).target)
        assertFalse(SavePaths.resolve(tree, true).fellBack); assertEquals(tree, SavePaths.resolve(tree, true).target)
        assertFalse(SavePaths.resolve(SaveTarget.Downloads("Mack"), false).fellBack)
        assertEquals("Downloads/Mack", SavePaths.label(SaveTarget.Downloads("Mack"))); assertEquals("Docs", SavePaths.label(tree, "Docs"))
    }
}

class AskWhereTest {
    @Test fun dontShowAgainTurnsTheSettingOffAndNothingTurnsItOn() {
        assertFalse(AskWhere.afterDialog(true, dontShowAgain = true))
        assertTrue(AskWhere.afterDialog(true, dontShowAgain = false))
        assertFalse(AskWhere.afterDialog(false, dontShowAgain = false))
    }
    @Test fun sizeIsDecimalOrUnknown() {
        assertEquals("104.86 MB", AskWhere.sizeLabel(104_857_600)); assertEquals("1.05 MB", AskWhere.sizeLabel(1_048_576)); assertEquals("512 B", AskWhere.sizeLabel(512)); assertEquals("1.50 GB", AskWhere.sizeLabel(1_500_000_000))
        assertEquals("Size unknown", AskWhere.sizeLabel(-1)); assertEquals("Size unknown", AskWhere.sizeLabel(0))
    }
}

class SecurityIconResolverTest {
    private fun g(u: String, err: Boolean = false, issue: SecurityIssue? = null) = ConnectionSecurity.classify(u, err, issue).glyph
    private val bad = SslPolicy.certIssue("https://expired.badssl.com/", 4)
    @Test fun fiveCases() {
        assertEquals(SecurityGlyph.INFO, g("http://neverssl.com/"))                  // 1 http: circled (i), never a lock
        assertEquals(ConnectionSecurity.NOT_SECURE, ConnectionSecurity.classify("http://neverssl.com/", false))
        assertEquals(SecurityGlyph.LOCK_OPEN, g("https://expired.badssl.com/", true, bad))   // 2 bad certificate
        assertEquals(SecurityGlyph.LOCK_OPEN, g("https://expired.badssl.com/", false, bad.copy(bypassed = true)))
        assertEquals(SecurityGlyph.INFO, g("about:blank")); assertEquals(SecurityGlyph.INFO, g("mack://about")); assertEquals(SecurityGlyph.INFO, g("mackdex://settings")); assertEquals(SecurityGlyph.INFO, g("file:///sdcard/a.html"))  // 3
        assertEquals(SecurityGlyph.LOCK, g("https://example.com/"))                  // 4 valid https
        assertEquals(SecurityGlyph.INFO, g("http://localhost:8099/"))                // 5 local http is not a warning
    }
    @Test fun nothingForAnEmptyAddress() { assertEquals(SecurityGlyph.NONE, g("")) }
}
