package io.github.mackweb.browser.engine

import org.junit.Assert.assertEquals
import org.junit.Test
import java.io.File

/** This module compiles against the desktop JDK, so nothing stops a call that Android 11 (minSdk 30) does not have. */
class AndroidApiLevelTest {
    // LocalDate/LocalTime.ofInstant arrived in Android 14 and crashed the app at launch on Android 11 to 13.
    private val tooNew = Regex("""Local(Date|Time)\.ofInstant""")

    @Test fun noCallThatOnlyNewerAndroidHas() {
        val hits = File("src/main/java").walk().filter { it.extension == "kt" && tooNew.containsMatchIn(it.readText()) }.map { it.name }.toList()
        assertEquals(emptyList<String>(), hits)
    }
}
