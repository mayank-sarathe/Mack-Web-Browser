package io.github.mackweb.browser.ui

import java.io.File
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** Every change to an existing private-tab lock goes through the one fingerprint-or-passcode check. A source check: the prompts need a device. */
class PrivateLockChangeGateTest {
    private val source = File("src/main/java/io/github/mackweb/browser/ui/PrivateTabLock.kt").readText()

    private fun body(name: String) = source.substringAfter("fun $name(").substringBefore("\n    fun ").substringBefore("\n    private fun ").substringBefore("\n    /**")

    @Test fun `each change asks before it writes`() {
        listOf("turnOff", "changePasscode", "setBiometric", "setLockWhen", "setOnClose").forEach { name ->
            assertTrue("$name must ask first", body(name).contains("confirm(context.getString(R.string."))
        }
    }

    @Test fun `fingerprint off is asked for, fingerprint on takes the passcode`() {
        val b = body("setBiometric")
        assertTrue(b.contains("confirm(context.getString(R.string.turn_off_biometric)"))
        assertTrue(b.contains("askPasscode(context.getString(R.string.passcode_for_biometric)"))
        assertFalse("off must not be written without asking", b.contains("if (!on) { prefs.edit()"))
    }

    @Test fun `a dismissed prompt changes nothing and a face needs a tap`() {
        val gate = body("confirm")
        assertTrue(gate.contains("deliberate = true"))
        assertTrue(gate.contains("cancelled = done"))
        assertTrue(gate.contains("!away && on && asked == departures"))
    }

    @Test fun `forgot passcode asks the fingerprint and has no way round it`() {
        assertTrue(body("reset").contains("removeForgotten(done)"))
        assertFalse("the warning alone must not remove the lock", body("reset").contains("clear()"))
        val b = body("removeForgotten")
        assertTrue(b.contains("if (!biometric || !biometricAvailable) { remove(); return }"))
        assertTrue(b.contains("negative = context.getString(R.string.cancel), passcode = refused"))
        assertTrue(b.contains("cancelled = done"))
        assertTrue(b.contains("!away && on && asked == departures"))
        assertFalse(b.substringAfter("val refused").substringBefore("val shown").contains("remove()"))
    }

    @Test fun `no question of the lock outlives leaving or locking`() {
        assertTrue(source.substringAfter("private fun gone()").substringBefore("fun onStop").contains("dismissAsks()"))
        assertTrue(body("lock").contains("dismissAsks()"))
        val shown = Regex("StyledDialog\\.show\\(").findAll(source).count()
        val kept = Regex("tracked\\(StyledDialog\\.show\\(").findAll(source).count()
        assertTrue("every dialog must be tracked", shown == kept && kept >= 4)
        assertTrue(source.contains("if (dialog?.isShowing != true || away) return@post"))
    }
}
