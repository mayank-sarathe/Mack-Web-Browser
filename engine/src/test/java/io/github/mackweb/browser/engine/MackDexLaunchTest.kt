package io.github.mackweb.browser.engine

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class MackDexLaunchTest {
    @Test fun onlyMackDexItselfWhileItIsSignedLikeMack() {
        assertTrue(MackDexLaunch.matches(true, "android-app://io.github.mackdex"))
        assertFalse("no MackDex, or one signed by someone else", MackDexLaunch.matches(false, "android-app://io.github.mackdex"))
        for (other in listOf(null, "", "android-app://com.evil.app", "android-app://io.github.mackdex.evil", "https://io.github.mackdex",
            "android-app://io.github.mackdex/x", "android-app://com.android.shell"))
            assertFalse(other.toString(), MackDexLaunch.matches(true, other))
    }
}
