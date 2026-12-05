package com.quietphone.app

import org.junit.Assert.*
import org.junit.Test

/** What goes into family's texts, and how often. */
class AlertTextsTest {
    // ---------- app names come from whoever made the app ----------

    @Test fun lineBreaksAndInvisibleMarksAreRemovedFromAppNames() {
        assertEquals("Cleaner SENT 123", Phone.clean("Cleaner\nSENT\r\n123"))
        assertEquals("Phone Booster", Phone.clean("Phone\u202E Booster\u200B"))
        assertEquals("Tab name", Phone.clean("\tTab\u2028name  "))
        assertEquals("카카오톡", Phone.clean("카카오톡"))
    }

    @Test fun longAppNamesAreShortenedSoAnAlertStaysOneText() {
        val long = Phone.clean("Super ".repeat(50))
        assertEquals(40, long.length)
        assertTrue(long.endsWith("…"))
        // Never cuts an emoji in half.
        val emoji = Phone.clean("a".repeat(38) + "😀😀😀")
        assertFalse(emoji.dropLast(1).last().isHighSurrogate())
        assertEquals("Short name", Phone.clean("Short name"))
    }

    // ---------- each new app is reported once ----------

    @Test fun firstLookOnlyLearnsTheApps() {
        assertEquals(emptySet<String>(), Phone.newApps(setOf("a", "b"), null))
    }

    @Test fun onlyAppsNotSeenBeforeAreReported() {
        assertEquals(setOf("c"), Phone.newApps(setOf("a", "b", "c"), setOf("a", "b")))
        // Once the install listener has reported "c", the hourly check finds nothing new.
        assertEquals(emptySet<String>(), Phone.newApps(setOf("a", "b", "c"), setOf("a", "b", "c")))
        // Removed and installed again counts as new.
        assertEquals(setOf("b"), Phone.newApps(setOf("a", "b"), setOf("a")))
    }

    // ---------- trying unsent texts again ----------

    private val now = 1_000_000_000_000L
    private fun line(ageMs: Long, status: String = "NOT SENT", text: String = "12/4/26 9:00  hello") = "${now - ageMs}|$status|$text"

    @Test fun unsentTextsFromTheLastDayAreTriedAgain() {
        val log = listOf(line(5 * 60_000), line(60_000), line(25 * 3_600_000L), line(5 * 60_000, "SENT"))
        val again = Alerts.toRetry(log, now) { 0 }
        assertEquals(listOf((now - 5 * 60_000).toString() to "12/4/26 9:00  hello"), again)
    }

    @Test fun eachTextIsTriedAtMostThreeTimes() {
        val log = listOf(line(5 * 60_000))
        assertEquals(1, Alerts.toRetry(log, now) { Alerts.MAX_TRIES - 1 }.size)
        assertEquals(0, Alerts.toRetry(log, now) { Alerts.MAX_TRIES }.size)
    }

    @Test fun atMostThreeTextsAtATime() {
        val log = (1..6).map { line(it * 5 * 60_000L) }
        assertEquals(3, Alerts.toRetry(log, now) { 0 }.size)
    }

    @Test fun aDamagedLogLineDoesNotStopRetries() {
        val log = listOf("garbage|NOT SENT|x", "|NOT SENT|", "no bars at all", line(5 * 60_000))
        assertEquals(1, Alerts.toRetry(log, now) { 0 }.size)
    }
}
