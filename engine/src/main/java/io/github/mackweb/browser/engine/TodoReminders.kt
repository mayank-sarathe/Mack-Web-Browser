package io.github.mackweb.browser.engine

import java.time.LocalDate
import java.time.LocalDateTime
import java.time.LocalTime
import java.time.ZoneId

/**
 * Deadline reminders: what to post, what to take down and when to wake up next, with no Android in it.
 *
 * One wake-up serves every task of every profile: each run looks at all of them again, so there is no alarm per task to keep in step
 * with edits, undo, reorder or a deleted profile, and no request code that two tasks could share.
 *
 * A reminder is identified by (profile, task, deadline) and is never posted twice. The difference between a deadline that was **missed**
 * (the device was off) and one the user **typed in the past** is [State.armed]: only a deadline that was once waiting is posted late.
 */
object TodoReminders {
    /** A date-only deadline is announced at this local time of its day. */
    val DAY_TIME: LocalTime = LocalTime.of(9, 0)
    /** Later than this counts as missed; several missed ones share one summary. */
    const val LATE_MS = 60 * 60_000L
    /** Closer than this, the wake-up is asked for at the deadline itself. */
    const val NEAR_MS = 15 * 60_000L
    /** How long after the deadline the second, inexact alarm backs up the exact one; also the wait before a failed posting is tried again. */
    const val SAFETY_MS = 5 * 60_000L

    data class Task(val profile: String, val id: String, val due: String?, val done: Boolean = false)

    /** Kept between runs. All three hold [key]s. */
    data class State(val armed: Set<String> = emptySet(), val posted: Set<String> = emptySet(), val summary: Set<String> = emptySet())

    /**
     * [post] one notification each; [missed] one notification for all of them; [dismiss] keys whose notification no longer applies (done
     * before [post]); [dismissSummary] the summary has no open task left; [wakeAt] epoch milliseconds of the next inexact wake-up, or null;
     * [nextAt] the next deadline itself, for an exact alarm, or null.
     */
    data class Plan(val post: List<Task>, val missed: List<Task>, val dismiss: Set<String>, val dismissSummary: Boolean, val wakeAt: Long?, val state: State, val nextAt: Long? = null)

    fun key(t: Task): String = t.profile + "|" + t.id + "|" + t.due

    /** When [due] is announced. A time skipped by a clock change moves forward by the gap; a repeated one is the first of the two. */
    fun triggerAt(due: String, zone: ZoneId): Long? {
        if (!TodoList.validDue(due)) return null
        val local = if (due.length == 10) LocalDate.parse(due).atTime(DAY_TIME) else LocalDateTime.parse(due)
        return local.atZone(zone).toInstant().toEpochMilli()
    }

    /**
     * Android's inexact alarms may be delivered late by up to three quarters of the time they were set ahead. So a far deadline is
     * approached in steps, each placed so that even its latest delivery is not past the deadline: at 4/7 of the way, 4/7 + 3/4 × 4/7 = 1.
     * The last step is at most [NEAR_MS] ahead.
     */
    fun wake(trigger: Long, now: Long): Long = if (trigger - now <= NEAR_MS) trigger else now + (trigger - now) / 7 * 4

    fun plan(tasks: List<Task>, state: State, now: Long, zone: ZoneId, enabled: Boolean): Plan {
        val dated = tasks.filter { it.due != null }.associateBy(::key)
        val live = if (enabled) dated.filterValues { !it.done } else emptyMap()
        val armed = LinkedHashSet<String>(); val posted = LinkedHashSet(state.posted.filter { it in dated })
        val fire = ArrayList<Pair<Task, Long>>(); var wakeAt: Long? = null; var nextAt: Long? = null
        for ((k, t) in live) {
            if (k in posted) continue
            val at = triggerAt(t.due!!, zone) ?: continue
            when {
                at > now -> { armed += k; val w = wake(at, now); if (wakeAt == null || w < wakeAt) wakeAt = w; if (nextAt == null || at < nextAt) nextAt = at }
                k in state.armed -> { posted += k; fire += t to now - at }
                else -> posted += k   // already past when it was first seen: the user set it that way
            }
        }
        val late = fire.filter { it.second > LATE_MS }.map { it.first }
        val missed = if (late.size > 1) late else emptyList()
        val post = fire.map { it.first }.filter { it !in missed }
        val summary = if (missed.isNotEmpty()) missed.map(::key).toSet() else state.summary.filter { it in live }.toSet()
        val dismiss = state.posted.filter { it !in live }.toSet()
        return Plan(post, missed, dismiss, state.summary.isNotEmpty() && summary.isEmpty(), wakeAt, State(armed, posted, summary), nextAt)
    }

    data class Alarm(val at: Long, val exact: Boolean)
    /** The two alarms to hold: [main], and the inexact [safety] one behind it. Null means: none, cancel it. */
    data class Schedule(val main: Alarm?, val safety: Long?)

    /**
     * With exact alarms allowed, [main] is exact and at the deadline itself. [safety] then walks the same steps as an inexact alarm
     * ([wake]) towards [SAFETY_MS] past that deadline, so an exact alarm that was lost or cancelled (permission withdrawn, a cleaner)
     * is still followed by a run, and each step on the way sets the exact one again. Without permission [main] is the inexact step and
     * there is nothing to back it up with. [retryAt] is a failed posting's next try; it shares the safety alarm.
     */
    fun schedule(wakeAt: Long?, nextAt: Long?, retryAt: Long?, now: Long, exactAllowed: Boolean): Schedule {
        val exact = exactAllowed && nextAt != null
        val main = if (exact) Alarm(nextAt!!, true) else wakeAt?.let { Alarm(it, false) }
        val net = if (exact) wake(nextAt!! + SAFETY_MS, now) else null
        return Schedule(main, listOfNotNull(net, retryAt).minOrNull())
    }

    /**
     * The record after posting. [failed] keys were due but not shown, so they are not "notified once" yet: they stay armed and the next
     * run says them. Everything else in [plan] stands.
     */
    fun settle(plan: Plan, failed: Set<String>): State =
        State(plan.state.armed + failed, plan.state.posted - failed, plan.state.summary - failed)

    /** When to try a posting that threw again: soon, and only within [LATE_MS] of its deadline, so it can never wake the device for ever. */
    fun retryAt(thrown: List<Task>, now: Long, zone: ZoneId): Long? =
        if (thrown.any { t -> t.due?.let { triggerAt(it, zone) }?.let { now - it < LATE_MS } == true }) now + SAFETY_MS else null

    /** Xiaomi's system (MIUI, HyperOS) stops an app swiped away unless Autostart is on for it, and its alarms go with it. */
    fun needsAutostartHint(manufacturer: String?, brand: String?): Boolean =
        listOf(manufacturer, brand).any { it?.trim()?.lowercase() in setOf("xiaomi", "redmi", "poco") }

    /** Android is asked for the notification permission once, when a deadline is set, and never again. */
    fun shouldAsk(enabled: Boolean, sdk: Int, granted: Boolean, askedBefore: Boolean): Boolean = enabled && sdk >= 33 && !granted && !askedBefore
}
