package io.github.mackweb.browser.engine

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class MiniPlayerTest {
    @Test fun onlyAPageWithOneVideoToWatchMinimises() {
        for (u in listOf("https://m.youtube.com/watch?v=a", "https://www.youtube.com/live/x", "https://www.dailymotion.com/video/x7tgad0"))
            assertTrue(u, MiniPlayerPolicy.canMinimise(u))
        for (u in listOf("https://m.youtube.com/", "https://m.youtube.com/shorts/x", "https://music.youtube.com/watch?v=a", "http://m.youtube.com/watch?v=a",
            "https://notyoutube.com/watch?v=a", "https://youtube.com.evil.example/watch", "https://www.dailymotion.com/in", "not a url"))
            assertFalse(u, MiniPlayerPolicy.canMinimise(u))
    }

    @Test fun homeIsTheSameSite() {
        assertEquals("https://m.youtube.com/", MiniPlayerPolicy.homeOf("https://m.youtube.com/watch?v=a&t=3"))
        assertEquals("https://www.dailymotion.com/", MiniPlayerPolicy.homeOf("https://www.dailymotion.com/video/x7"))
    }

    @Test fun onlyADeliberatePullDownMinimises() {
        assertTrue(MiniPlayerPolicy.isMinimiseDrag(10f, 90f, 72f))
        assertFalse(MiniPlayerPolicy.isMinimiseDrag(0f, 40f, 72f))
        assertFalse(MiniPlayerPolicy.isMinimiseDrag(80f, 90f, 72f))
        assertFalse(MiniPlayerPolicy.isMinimiseDrag(0f, -90f, 72f))
    }

    @Test fun theSmallWindowTakesTheVideosShape() {
        val (wide, low) = MiniPlayerPolicy.size(1080, 2200, 1920, 1080, 2.625f)
        assertTrue(wide > low)
        val (narrow, tall) = MiniPlayerPolicy.size(1080, 2200, 1080, 1920, 2.625f)
        assertTrue(tall > narrow)
        assertTrue(narrow >= (170 * 2.625f).toInt())
        assertTrue(tall <= 2200 / 2)
        assertEquals(MiniPlayerPolicy.size(1080, 2200, 16, 9, 2.625f), MiniPlayerPolicy.size(1080, 2200, 0, 0, 2.625f))
    }

    @Test fun aMutedFrameTellsItsShapeAndCanThenBeReached() {
        val beats = FrameBeats<String>()
        beats.message("player", "shape:720x1280", 10)
        beats.message("preview", "shape:160x90", 11)
        assertEquals(720 to 1280, beats.shape)
        assertEquals(listOf("player", "preview"), beats.frames())
        assertEquals(false, beats.audible(12))
    }

    @Test fun theSmallWindowFloatsAndTucksButStaysOnScreen() {
        assertEquals(592 to 1136, MiniPlayerPolicy.spot(1000, 1600, 400, 400, 1f, 1f, 8, 64))
        assertEquals(8 to 8, MiniPlayerPolicy.spot(1000, 1600, 400, 400, -2f, 0f, 8, 64))
        assertEquals(0.5f, MiniPlayerPolicy.along(300, 8, 592), 0.001f)
        assertEquals(1f, MiniPlayerPolicy.along(900, 8, 592), 0.001f)
        assertEquals(1f, MiniPlayerPolicy.along(5, 8, 4), 0.001f)
        assertEquals(0, MiniPlayerPolicy.tuckSide(-100, 1000, 400))
        assertEquals(-1, MiniPlayerPolicy.tuckSide(-200, 1000, 400))
        assertEquals(0, MiniPlayerPolicy.tuckSide(700, 1000, 400))
        assertEquals(1, MiniPlayerPolicy.tuckSide(800, 1000, 400))
    }

    @Test fun onlyTheBottomLeftCornerIsRememberedWhenItShrinksAgain() {
        assertEquals(0f, MiniPlayerPolicy.startsAt(0f, 1f), 0f)
        for ((x, y) in listOf(1f to 1f, 0f to 0f, 1f to 0f, 0.5f to 1f, 0f to 0.5f, 0.5f to 0.5f))
            assertEquals("$x $y", 1f, MiniPlayerPolicy.startsAt(x, y), 0f)
    }

    @Test fun aLetGoWindowGoesToTheCornerItWasDraggedToward() {
        fun corner(x: Float, y: Float, dx: Float, dy: Float) =
            MiniPlayerPolicy.cornerAt(x, dx, dy, 40f) to MiniPlayerPolicy.cornerAt(y, dy, dx, 40f)
        assertEquals("up from bottom right", 1f to 0f, corner(1f, 0.8f, 0f, -100f))
        assertEquals("down from top right", 1f to 1f, corner(1f, 0.2f, 0f, 100f))
        assertEquals("left from bottom right", 0f to 1f, corner(0.8f, 1f, -100f, 0f))
        assertEquals("up from bottom left", 0f to 0f, corner(0f, 0.8f, 5f, -100f))
        assertEquals("across both ways", 0f to 0f, corner(0.7f, 0.7f, -100f, -120f))
        assertEquals("a mostly upward drag keeps its side", 1f to 0f, corner(0.8f, 0.8f, -45f, -200f))
        assertEquals("barely moved goes back", 1f to 1f, corner(0.97f, 0.97f, -10f, -10f))
    }

    @Test fun theSpringOvershootsTheCornerAndComesToRest() {
        fun way(from: Float, speed: Float) = (0..650).map { MiniPlayerPolicy.spring(it / 1000f, from, speed) }
        val let = way(1000f, 0f)
        assertEquals(1000f, let.first(), 0f)
        assertTrue("goes past the corner", let.min() < -80f && let.min() > -200f)
        assertTrue("and comes back over it", let.drop(let.indexOf(let.min())).max() > 0f)
        assertEquals("at rest", 0f, let.last(), 5f)
        // Carried right to its corner, only the flick's speed is left to bounce it: under, then back.
        val flicked = way(0f, 3000f)
        assertTrue("goes on past", flicked.max() > 60f && flicked.max() < 150f)
        assertEquals(0f, flicked.last(), 1f)
        assertTrue("a harder flick goes further", way(0f, 1000f).max() < flicked.max())
    }
}
