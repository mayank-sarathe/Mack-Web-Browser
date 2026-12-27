package io.github.mackweb.browser.engine

import io.github.mackweb.browser.engine.TodoReminders.State
import io.github.mackweb.browser.engine.TodoReminders.Task
import java.time.LocalDateTime
import java.time.ZoneId
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class TodoRemindersTest {
    private val utc = ZoneId.of("UTC")
    private val berlin = ZoneId.of("Europe/Berlin")
    private fun at(s: String, z: ZoneId = utc) = LocalDateTime.parse(s).atZone(z).toInstant().toEpochMilli()
    private fun task(due: String? = "2026-12-28T17:00", id: String = "t1", profile: String = "default", done: Boolean = false) = Task(profile, id, due, done)
    private fun run(tasks: List<Task>, state: State = State(), now: String = "2026-12-28T12:00", on: Boolean = true, zone: ZoneId = utc) = TodoReminders.plan(tasks, state, at(now, zone), zone, on)

    @Test fun aTimedDeadlineIsAnnouncedAtItsTime() {
        val first = run(listOf(task()), now = "2026-12-28T16:50")
        assertEquals(at("2026-12-28T17:00"), first.wakeAt)
        assertTrue(first.post.isEmpty())
        val then = run(listOf(task()), first.state, "2026-12-28T17:03")
        assertEquals(listOf(task()), then.post)
        assertNull(then.wakeAt)
    }

    @Test fun aDateOnlyDeadlineIsAnnouncedAtNine() {
        assertEquals(at("2026-12-29T09:00"), TodoReminders.triggerAt("2026-12-29", utc))
        assertNull(TodoReminders.triggerAt("2026-02-30", utc))
    }

    @Test fun aFarDeadlineIsApproachedInStepsThatCannotOvershoot() {
        val due = at("2027-12-28T17:00"); var now = at("2026-12-28T12:00"); var steps = 0
        while (true) {
            val w = TodoReminders.wake(due, now)
            assertTrue(w > now && w <= due)
            if (w == due) break
            assertTrue("latest delivery is past the deadline", w + (w - now) * 3 / 4 <= due)
            now = w; steps++   // the earliest delivery is the slowest way there
            assertTrue(steps < 40)
        }
        assertTrue(due - now <= TodoReminders.NEAR_MS)
    }

    @Test fun neverTwiceForTheSameTaskAndDeadline() {
        val armed = run(listOf(task()), now = "2026-12-28T16:59").state
        val posted = run(listOf(task()), armed, "2026-12-28T17:00")
        assertEquals(1, posted.post.size)
        assertTrue(run(listOf(task()), posted.state, "2026-12-28T17:30").post.isEmpty())
        // the clock set back: the deadline is ahead again, but it was already announced
        val back = run(listOf(task()), posted.state, "2026-12-28T16:00")
        assertNull(back.wakeAt); assertTrue(back.post.isEmpty())
        // done, then not done again
        val done = run(listOf(task(done = true)), posted.state, "2026-12-28T17:40")
        assertEquals(setOf("default|t1|2026-12-28T17:00"), done.dismiss)
        val reopened = run(listOf(task()), done.state, "2026-12-28T17:41")
        assertTrue(reopened.post.isEmpty()); assertTrue(reopened.dismiss.isEmpty())
    }

    @Test fun aDeadlineTypedInThePastSaysNothing() {
        for (due in listOf("2026-12-28T11:00", "2026-12-28", "2026-12-01")) {
            val p = run(listOf(task(due)))
            assertTrue(due, p.post.isEmpty() && p.missed.isEmpty()); assertNull(due, p.wakeAt)
        }
    }

    @Test fun doneDeletedAndClearedTasksCancel() {
        val armed = run(listOf(task(), task(id = "t2", due = "2026-12-28T12:10"))).state
        for (left in listOf(emptyList(), listOf(task(done = true)))) {
            val p = run(left, armed, "2026-12-28T12:01")
            assertNull(p.wakeAt); assertTrue(p.post.isEmpty()); assertTrue(p.state.armed.isEmpty())
        }
    }

    @Test fun aChangedDeadlineReplacesTheOldOne() {
        val first = run(listOf(task("2026-12-28T12:10")))
        val posted = run(listOf(task("2026-12-28T12:10")), first.state, "2026-12-28T12:10").state
        val moved = run(listOf(task("2026-12-28T12:30")), posted, "2026-12-28T12:20")
        assertEquals(setOf("default|t1|2026-12-28T12:10"), moved.dismiss)
        assertEquals(at("2026-12-28T12:30"), moved.wakeAt)
        assertTrue(run(listOf(task("2026-12-28T12:30")), moved.state, "2026-12-28T12:30").post.isNotEmpty())
    }

    @Test fun reorderChangesNothingAndTheSameIdInTwoProfilesIsTwoReminders() {
        val a = task("2026-12-28T12:05"); val b = task("2026-12-28T12:05", profile = "work"); val c = task("2026-12-28T12:10", id = "t9")
        val one = run(listOf(a, b, c))
        assertEquals(one.state, run(listOf(c, b, a), one.state).state)
        assertEquals(setOf(a, b), run(listOf(a, b, c), one.state, "2026-12-28T12:05").post.toSet())
        // the other profile deleted: only its notification goes
        val posted = run(listOf(a, b, c), one.state, "2026-12-28T12:05").state
        assertEquals(setOf(TodoReminders.key(b)), run(listOf(a, c), posted, "2026-12-28T12:06").dismiss)
    }

    @Test fun severalMissedOnesAreOneSummaryOnce() {
        val tasks = listOf(task("2026-12-28T13:00"), task("2026-12-28T14:00", id = "t2"), task("2026-12-29", id = "t3"))
        val armed = run(tasks).state
        val boot = run(tasks, armed, "2026-12-30T08:00")
        assertEquals(3, boot.missed.size); assertTrue(boot.post.isEmpty()); assertFalse(boot.dismissSummary)
        val again = run(tasks, boot.state, "2026-12-30T08:01")
        assertTrue(again.missed.isEmpty() && again.post.isEmpty()); assertFalse(again.dismissSummary)
        assertTrue(run(tasks.map { it.copy(done = true) }, again.state, "2026-12-30T08:02").dismissSummary)
        // a single missed one keeps its own notification, with its Done button
        assertEquals(1, run(tasks.take(1), armed, "2026-12-30T08:00").post.size)
    }

    @Test fun offCancelsEverythingAndOnAgainDoesNotReplayThePast() {
        val armed = run(listOf(task("2026-12-28T12:10"), task(id = "t2", due = "2026-12-28T18:00"))).state
        val off = run(listOf(task("2026-12-28T12:10"), task(id = "t2", due = "2026-12-28T18:00")), armed, "2026-12-28T12:01", on = false)
        assertNull(off.wakeAt); assertTrue(off.state.armed.isEmpty())
        val on = run(listOf(task("2026-12-28T12:10"), task(id = "t2", due = "2026-12-28T18:00")), off.state, "2026-12-28T13:00")
        assertTrue(on.post.isEmpty()); assertTrue(on.wakeAt != null)
    }

    @Test fun daylightSavingAndTimeZones() {
        // 02:30 does not exist on 28 March 2027 in Berlin: an hour later. It happens twice on 31 October: the first.
        assertEquals(at("2027-03-28T01:30"), TodoReminders.triggerAt("2027-03-28T02:30", berlin))
        assertEquals(at("2027-10-31T00:30"), TodoReminders.triggerAt("2027-10-31T02:30", berlin))
        assertEquals(at("2027-03-28T07:00"), TodoReminders.triggerAt("2027-03-28", berlin))
        // flying east past the wall-clock time: announced, because it was waiting
        val armed = run(listOf(task())).state
        assertEquals(1, run(listOf(task()), armed, "2026-12-28T17:30", zone = berlin).post.size)
    }

    @Test fun thePermissionIsAskedForOnlyOnce() {
        assertTrue(TodoReminders.shouldAsk(enabled = true, sdk = 33, granted = false, askedBefore = false))
        assertFalse(TodoReminders.shouldAsk(true, 33, false, true))
        assertFalse(TodoReminders.shouldAsk(false, 33, false, false))
        assertFalse(TodoReminders.shouldAsk(true, 32, false, false))
        assertFalse(TodoReminders.shouldAsk(true, 34, true, false))
    }
}
