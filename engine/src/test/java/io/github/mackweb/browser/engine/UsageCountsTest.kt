package io.github.mackweb.browser.engine

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.time.LocalDate
import kotlin.random.Random

class UsageCountsTest {
    private fun day(date: String) = LocalDate.parse(date).toEpochDay()

    private fun ping(today: String, last: String?) =
        UsageCounts.ping("2.0.10", false, 34, 411, day(today), last?.let(::day))

    private fun flags(today: String, last: String?): String {
        val p = ping(today, last)!!
        return listOf("weekly", "monthly", "first").filter { """"$it":true""" in p }.joinToString(",")
    }

    @Test fun thePingIsExactlyTheseFields() = assertEquals(
        """{"q":"ping","version":"2.0.10","channel":"release","android":"13-14","device":"phone",""" +
            """"daily":true,"weekly":true,"monthly":true,"first":true}""",
        ping("2026-12-28", null))

    @Test fun atMostOnePingADay() {
        assertNull(ping("2026-12-28", "2026-12-28"))
        assertNotNull(ping("2026-12-29", "2026-12-28"))
    }

    @Test fun aClockSetBackSendsNothingButAWildFutureDateDoesNotStopCountingForGood() {
        assertNull(ping("2026-12-28", "2026-12-30"))
        assertNotNull(ping("2026-12-28", "2031-01-01"))
    }

    @Test fun weekStartsOnMondayAndMonthOnTheFirst() {
        assertEquals("", flags("2027-01-06", "2027-01-05"))
        assertEquals("", flags("2027-01-10", "2027-01-04")) // Monday to Sunday
        assertEquals("weekly", flags("2027-01-11", "2027-01-10"))
        assertEquals("monthly", flags("2027-01-01", "2026-12-31")) // same week, new year
        assertEquals("weekly,monthly", flags("2027-02-01", "2027-01-31"))
    }

    @Test fun buckets() {
        assertEquals(listOf("11-12", "11-12", "13-14", "13-14", "15+", "15+"), listOf(30, 32, 33, 34, 35, 40).map(UsageCounts::androidBucket))
        assertEquals("phone", UsageCounts.deviceClass(599))
        assertEquals("tablet", UsageCounts.deviceClass(600))
    }

    @Test fun anOddVersionNameIsNeverPassedThrough() {
        val p = UsageCounts.ping("""2.0" ,"x""", true, 30, 800, 100, null)!!
        assertTrue(""""version":"other","channel":"debug"""" in p)
    }

    @Test fun epochDayTurnsAtUtcMidnight() {
        assertEquals(0L, UsageCounts.epochDay(86_399_999))
        assertEquals(1L, UsageCounts.epochDay(86_400_000))
    }

    @Test fun eachAnswerStandsAlone() = assertEquals(
        listOf(
            """{"q":"layout","a":"centered"}""", """{"q":"shields","a":"strict"}""", """{"q":"private_lock","a":"on"}""",
            """{"q":"drive_sync","a":"off"}""", """{"q":"sponsorblock","a":"off"}""",
        ),
        UsageCounts.answers(UsageState(UsageLayout.WIN11, UsageShields.STRICT, privateLock = true, driveSync = false, sponsorBlock = false)))

    @Test fun delaysStayWithinSixHours() {
        val random = Random(1)
        repeat(1000) { assertTrue(UsageCounts.delayMillis(random) in 0..UsageCounts.MAX_DELAY_MS) }
    }

    /** The server's tests post every line of this file, so the two sides cannot drift apart. */
    @Test fun everyPossibleAnswerAndTheSamplePingsAreWhatTheServerIsTestedWith() {
        val pings = listOf(
            UsageCounts.ping("2.0.10", false, 30, 411, day("2026-12-28"), null)!!,
            UsageCounts.ping("2.0.10", false, 34, 800, day("2026-12-29"), day("2026-12-28"))!!,
            UsageCounts.ping("dev", true, 35, 411, day("2027-01-01"), day("2026-12-31"))!!,
        )
        val answers = (0 until maxOf(UsageLayout.entries.size, UsageShields.entries.size)).flatMap { i ->
            val on = i % 2 == 0
            UsageCounts.answers(UsageState(UsageLayout.entries[i % UsageLayout.entries.size], UsageShields.entries[i % UsageShields.entries.size], on, on, on))
        }.distinct()
        val sample = File("../server/sample-payloads.jsonl").readLines()
        assertEquals((pings + answers).sorted(), sample.sorted())
    }
}
