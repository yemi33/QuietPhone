package com.quietphone.app

import org.junit.Assert.*
import org.junit.Test
import java.nio.ByteBuffer

class CoreTest {
    private fun query(host: String): ByteArray {
        val name = host.split('.').flatMap { listOf(it.length.toByte()) + it.toByteArray().toList() }.toByteArray()
        val dns = byteArrayOf(0x12, 0x34, 1, 0, 0, 1, 0, 0, 0, 0, 0, 0) + name + byteArrayOf(0, 0, 1, 0, 1)
        val b = ByteBuffer.allocate(28 + dns.size)
        b.put(0x45).put(0).putShort((28 + dns.size).toShort()).putInt(0).put(64).put(17).putShort(0)
        b.put(byteArrayOf(10, 1, 1, 1)).put(byteArrayOf(10, 1, 1, 2))
        b.putShort(40000.toShort()).putShort(53).putShort((8 + dns.size).toShort()).putShort(0).put(dns)
        return b.array()
    }
    private fun facts() = AppFacts("a.b", "Chess", true, true, false, false, false, false, false, false, false, 100)

    @Test fun parsesQuery() {
        val p = query("Ads.Example.com")
        val q = DnsPacket.parse(p, p.size)!!
        assertEquals("ads.example.com", q.host); assertEquals(40000, q.srcPort)
    }
    @Test fun rejectsEveryTruncationAndGarbageWithoutCrashing() {
        val p = query("ads.example.com")
        for (n in 0 until p.size) assertNull(DnsPacket.parse(p, n))
        val r = java.util.Random(1)
        repeat(20000) { val c = p.clone(); repeat(4) { c[r.nextInt(c.size)] = r.nextInt().toByte() }; DnsPacket.parse(c, c.size) }
    }
    @Test fun refusalIsValidReply() {
        val p = query("ads.example.com"); val q = DnsPacket.parse(p, p.size)!!
        val r = DnsPacket.refusal(q)
        assertEquals(0x12, r[0].toInt()); assertEquals(3, r[3].toInt() and 0xF); assertTrue(r[2].toInt() and 0x80 != 0)
        val w = DnsPacket.wrap(q, r)
        assertArrayEquals(q.src, w.copyOfRange(16, 20)); assertArrayEquals(q.dst, w.copyOfRange(12, 16))
        var s = 0
        for (i in 0 until 20 step 2) s += ((w[i].toInt() and 255) shl 8) or (w[i + 1].toInt() and 255)
        while (s shr 16 != 0) s = (s and 0xFFFF) + (s shr 16)
        assertEquals(0xFFFF, s)
    }
    @Test fun blockRules() {
        val b = BlockList(setOf("ads.com", "google-ads.com"), setOf("ok.ads.com"))
        assertTrue(b.isBlocked("ads.com")); assertTrue(b.isBlocked("X.Ads.com."))
        assertFalse(b.isBlocked("notads.com")); assertFalse(b.isBlocked("ok.ads.com")); assertFalse(b.isBlocked("a.ok.ads.com"))
    }
    @Test fun parsesHostsFile() {
        val s = BlockList.parse(sequenceOf("# c", "0.0.0.0 0.0.0.0", "127.0.0.1 localhost", "0.0.0.0 a.com # x", "b.com", "<html>", "::1 ip6-localhost"))
        assertEquals(setOf("a.com", "b.com"), s)
    }
    @Test fun risk() {
        assertEquals(Level.OK, Risk.judge(facts()).level)
        assertEquals(Level.BAD, Risk.judge(facts().copy(name = "Super Cleaner", drawsOverApps = true, hasIcon = false)).level)
        assertEquals(Level.CHECK, Risk.judge(facts().copy(fromStore = false)).level)
        assertEquals(Level.OK, Risk.judge(facts().copy(pkg = "com.whatsapp", drawsOverApps = true, daysInstalled = 1, fullScreenAlerts = true)).level)
        assertNotEquals(Level.OK, Risk.judge(facts().copy(pkg = "com.whatsapp", fromStore = false)).level)
    }
    @Test fun pin() { val s = Pin.create("4821"); assertTrue(Pin.matches("4821", s)); assertFalse(Pin.matches("4822", s)) }

    @Test fun adRules() {
        assertTrue(AdRules.isAdScreen("com.google.android.gms.ads.AdActivity"))
        assertFalse(AdRules.isAdScreen("com.whatsapp.HomeActivity"))
        listOf("x:id/ad_view", "x:id/adView".lowercase(), "x:id/banner_ad", "google_ads_iframe_1", "aswift_0").forEach { assertTrue(it, AdRules.isAdId(it)) }
        listOf("x:id/add_button", "x:id/header", "x:id/address", "x:id/download", "com.ad.app:id/list", "x:id/read_more").forEach { assertFalse(it, AdRules.isAdId(it)) }
        listOf("Ad", "Sponsored", "Ad · 0:15", " Advertisement ").forEach { assertTrue(it, AdRules.isAdLabel(it)) }
        listOf("Add", "Adam", "Admin", "Read", "Ad hoc meeting").forEach { assertFalse(it, AdRules.isAdLabel(it)) }
        assertTrue(AdRules.isInstaller("com.google.android.packageinstaller"))
        assertTrue(AdRules.isUninstall("com.android.packageinstaller.UninstallerActivity"))
    }

    @Test fun payments() {
        assertTrue(AdRules.isCardForm(listOf("Card number", "CVV")))
        assertTrue(AdRules.isCardForm(listOf("cardnumber", "MM / YY")))
        assertFalse(AdRules.isCardForm(listOf("We accept card payments", "Expiry date")))
        assertFalse(AdRules.isCardForm(listOf("Card number")))
        assertTrue(AdRules.isBilling("com.android.billingclient.api.ProxyBillingActivity"))
    }
    @Test fun alertLimits() {
        val k = Alerts.Kind.AD
        assertFalse(Alerts.shouldSend(1000, 1000 + 60_000, k, 0))
        assertTrue(Alerts.shouldSend(0, 121 * 60_000L, k, 0))
        assertFalse(Alerts.shouldSend(0, 121 * 60_000L, k, 20))
    }

    @Test fun korean() {
        listOf("광고", "협찬", "광고 · 더보기").forEach { assertTrue(it, AdRules.isAdLabel(it)) }
        listOf("광고 설정", "신문광고학과").forEach { assertFalse(it, AdRules.isAdLabel(it)) }
        assertTrue(AdRules.isCardForm(listOf("카드번호", "유효기간")))
        assertEquals(Level.CHECK, Risk.judge(facts().copy(name = "슈퍼 클리너", daysInstalled = 1)).level)
        assertEquals(Level.OK, Risk.judge(facts().copy(pkg = "com.kakao.talk", drawsOverApps = true, daysInstalled = 1)).level)
    }

    @Test fun splitsTexts() {
        val k = "새 앱이 설치됐어요 슈퍼 클리너 ".repeat(10)
        val p = Alerts.split(k)
        assertTrue(p.size > 1 && p.all { it.length <= 70 })
        assertEquals(k.replace(" ", ""), p.joinToString("").replace(" ", ""))
        assertEquals(1, Alerts.split("Short").size)
        assertEquals("가".repeat(200), Alerts.split("가".repeat(200)).joinToString(""))
    }

    @Test fun launchers() {
        assertEquals(Level.CHECK, Risk.judge(facts().copy(isLauncher = true)).level)
        assertEquals(Level.CHECK, Risk.judge(facts().copy(isLauncher = true, isHomeScreen = true)).level)
        assertEquals(Level.BAD, Risk.judge(facts().copy(isLauncher = true, fromStore = false)).level)
    }
    @Test fun powerScreens() {
        assertTrue(AdRules.isPowerScreen("com.android.settings", "com.android.settings.Settings\$AccessibilitySettingsActivity"))
        assertTrue(AdRules.isPowerScreen("com.android.vpndialogs", "com.android.vpndialogs.ConfirmDialog"))
        assertFalse(AdRules.isPowerScreen("com.android.settings", "com.android.settings.Settings"))
        assertFalse(AdRules.isPowerScreen("com.android.settings", "com.android.settings.Settings\$WifiSettingsActivity"))
        assertFalse(AdRules.isPowerScreen("com.evil", "com.evil.AccessibilitySettings"))
    }
    @Test fun unwantedChanges() {
        val now = listOf("sys.talkback/S", "old.ok/S", "old.bad/S", "new.app/S")
        assertEquals(listOf("old.bad/S", "new.app/S"),
            Watch.unwanted(now, setOf("sys.talkback/S", "old.ok/S", "old.bad/S"), { !it.startsWith("sys") }, { it == "old.bad" }))
    }
}
