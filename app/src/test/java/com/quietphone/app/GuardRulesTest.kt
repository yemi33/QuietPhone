package com.quietphone.app

import org.junit.Assert.*
import org.junit.Test

/** Settings watch, text limits, block list and PIN edge cases. */
class GuardRulesTest {
    private val added = { p: String -> !p.startsWith("sys") && p != "trusted.app" }

    @Test fun newPowerFromAddedAppsIsUndone() {
        val known = setOf("sys.talkback/S")
        assertEquals(listOf("new.app/S"), Watch.unwanted(listOf("sys.talkback/S", "new.app/S"), known, added) { false })
    }

    @Test fun appsThatCameWithThePhoneAreLeftAlone() {
        assertEquals(emptyList<String>(), Watch.unwanted(listOf("sys.new/S"), emptySet(), added) { true })
    }

    @Test fun trustedAppsAreLeftAlone() {
        assertEquals(emptyList<String>(), Watch.unwanted(listOf("trusted.app/S"), emptySet(), added) { true })
    }

    @Test fun knownGoodPowerIsKeptButKnownBadIsStillRemoved() {
        val now = listOf("ok.app/S", "bad.app/S")
        assertEquals(listOf("bad.app/S"), Watch.unwanted(now, now.toSet(), added) { it == "bad.app" })
    }

    @Test fun nothingChangedNothingUndone() {
        val now = listOf("sys.a/S", "ok.app/S")
        assertEquals(emptyList<String>(), Watch.unwanted(now, now.toSet(), added) { false })
    }

    @Test fun eachKindHasItsOwnQuietTime() {
        val m = 60_000L
        assertFalse(Alerts.shouldSend(0, 9 * m, Alerts.Kind.INSTALL, 0))
        assertTrue(Alerts.shouldSend(0, 10 * m, Alerts.Kind.INSTALL, 0))
        assertFalse(Alerts.shouldSend(0, 119 * m, Alerts.Kind.AD, 0))
        assertTrue(Alerts.shouldSend(0, 120 * m, Alerts.Kind.PAYMENT, 0))
        // The daily cap stops everything except the family's own test text.
        assertFalse(Alerts.shouldSend(0, 999 * m, Alerts.Kind.PAYMENT, Alerts.MAX_PER_DAY))
        assertTrue(Alerts.shouldSend(0, 0, Alerts.Kind.TEST, Alerts.MAX_PER_DAY))
    }

    @Test fun textsSplitWithoutLosingAnything() {
        val en = "A new app was installed on Grandpa's phone: Super Cleaner. Open QuietPhone to remove it. ".repeat(5)
        val parts = Alerts.split(en)
        assertTrue(parts.all { it.length <= 150 })
        assertEquals(en.split(' ').filter { it.isNotEmpty() }, parts.flatMap { it.split(' ') }.filter { it.isNotEmpty() })
        val emoji = "🙂".repeat(80) // never cut an emoji in half
        assertEquals(emoji, Alerts.split(emoji).joinToString(""))
        assertTrue(Alerts.split(emoji).all { !it.last().isHighSurrogate() })
    }

    @Test fun blockListMatchesParentsAndAllowWins() {
        val b = BlockList(setOf("doubleclick.net", "ads.example.com"), setOf("safe.doubleclick.net"))
        assertTrue(b.isBlocked("doubleclick.net"))
        assertTrue(b.isBlocked("stats.g.doubleclick.net"))
        assertTrue(b.isBlocked("ADS.example.com."))
        assertFalse(b.isBlocked("example.com"))
        assertFalse(b.isBlocked("notdoubleclick.net"))
        assertFalse(b.isBlocked("safe.doubleclick.net"))
        assertFalse(b.isBlocked("x.safe.doubleclick.net"))
        assertFalse(b.isBlocked("localhost"))
        assertFalse(b.isBlocked(""))
    }

    @Test fun damagedPinNeverCrashes() {
        assertFalse(Pin.matches("1234", ""))
        assertFalse(Pin.matches("1234", "nonsense"))
        assertFalse(Pin.matches("1234", "zz:zz"))
        val s = Pin.create("0000")
        assertTrue(Pin.matches("0000", s))
        assertFalse(Pin.matches("", s))
        assertNotEquals(s, Pin.create("0000")) // salted
    }
}
