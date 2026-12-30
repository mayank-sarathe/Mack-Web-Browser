package io.github.mackweb.browser.ui

import java.io.File
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** Sound that goes on behind other apps: off by default, ended by the private-tab lock, and never naming a private page. */
class BackgroundPlayWiringTest {
    private fun src(name: String) = File("src/main/java/io/github/mackweb/browser/ui/$name").readText()
    private val view by lazy { src("BrowserView.kt") }
    private val controller by lazy { src("PlaybackController.kt") }

    @Test fun theSwitchIsOffByDefault() {
        assertTrue(src("BrowserComponent.kt").contains("getBoolean(PrefKeys.BACKGROUND_PLAY, false)"))
        assertTrue(src("OverlayHost.kt").contains("getBoolean(PrefKeys.BACKGROUND_PLAY, false)"))
    }

    @Test fun theTabIsHeldBeforeItWouldBePaused() {
        val pause = view.substringAfter("fun onPause(inPip").substringBefore("fun onStop()")
        assertTrue(pause.indexOf("c.playback.onLeaving(") in 0 until pause.indexOf("model.current?.onPause()"))
        // Let go on focus, not on resume: the window is not visible yet then, and the page would pause as hidden.
        assertTrue(view.substringAfter("fun onResume()").take(300).contains("if (hasWindowFocus()) cameBack()"))
        assertTrue(view.substringAfter("fun onWindowFocusChanged(").take(200).contains("cameBack()"))
        assertTrue(view.contains("fun cameBack() { if (!c.media.state.inPip) c.playback.onReturn(model.current) }"))
        assertTrue(view.substringAfter("override fun closing(tab: EngineTab)").take(300).contains("c.playback.drop(tab)"))
        assertTrue(view.contains("c.playback.close()"))
    }

    @Test fun lockingEndsAPrivateTabsSound() {
        val lock = controller.substringAfter("fun onPrivateLock()").substringBefore("fun drop(")
        assertTrue(lock.contains("held?.isPrivate == true"))
        assertTrue(lock.contains("reader.speakingTab?.isPrivate == true"))
    }

    @Test fun theNotificationOnlyShowsTheSafeTitle() {
        assertTrue(controller.contains("BackgroundPlayback.title(false, it.isPrivate, it.title)"))
        assertTrue(controller.contains("BackgroundPlayback.title(true, tab.isPrivate, tab.title)"))
        val service = src("MediaPlaybackService.kt")
        for (word in listOf(".url", "favicon", "thumb", "EngineTab")) assertFalse(word, service.contains(word))
        val manifest = File("../app/src/main/AndroidManifest.xml").readText()
        assertTrue(manifest.contains("android.permission.FOREGROUND_SERVICE_MEDIA_PLAYBACK"))
        assertTrue(manifest.contains("android:foregroundServiceType=\"mediaPlayback\""))
    }

    @Test fun nextAndPreviousInShortsPressTheFeedsOwnButtons() {
        val forward = MediaScript.skip(true); val back = MediaScript.skip(false)
        assertTrue(forward.contains("ytShortsCarouselShortsA11yNavButton')") && forward.contains("s[1].click()"))
        assertTrue(back.contains("s[0].click()"))
        assertTrue(forward.contains("#navigation-button-down button") && back.contains("#navigation-button-up button"))
        // Elsewhere the player is asked as before: the Shorts branch comes first and returns.
        assertTrue(forward.indexOf("s[1].click()") < forward.indexOf("movie_player"))
    }

    @Test fun theDefaultBrowserQuestionIsNotDrawnOverTheFloatingVideo() {
        assertTrue(view.substringAfter("private fun closePopups()").take(400).contains("overlays.dismissDefaultPrompt()"))
    }
}
