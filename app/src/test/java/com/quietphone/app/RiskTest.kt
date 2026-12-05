package com.quietphone.app

import org.junit.Assert.*
import org.junit.Test

/** Bad app detection: every clue, its points, and the BAD / CHECK thresholds. */
class RiskTest {
    /** A plain store app with an icon, installed long ago: zero points. */
    private val clean = AppFacts("org.example.chess", "Chess", fromStore = true, hasIcon = true, drawsOverApps = false,
        accessibilityOn = false, deviceAdmin = false, isHomeScreen = false, isLauncher = false,
        canInstallApps = false, fullScreenAlerts = false, daysInstalled = 100)

    private fun score(a: AppFacts) = Risk.judge(a)
    private fun level(a: AppFacts) = score(a).level

    @Test fun cleanAppIsOkWithNoReasons() {
        val v = score(clean)
        assertEquals(Level.OK, v.level); assertTrue(v.reasons.isEmpty())
    }

    @Test fun eachClueAddsItsReason() {
        val cases = mapOf(
            clean.copy(fromStore = false) to R.string.r_store,
            clean.copy(hasIcon = false) to R.string.r_icon,
            clean.copy(accessibilityOn = true) to R.string.r_access,
            clean.copy(deviceAdmin = true) to R.string.r_admin,
            clean.copy(isHomeScreen = true) to R.string.r_home,
            clean.copy(isLauncher = true) to R.string.r_launcher,
            clean.copy(drawsOverApps = true) to R.string.r_over,
            clean.copy(name = "Super Cleaner") to R.string.r_junk,
            clean.copy(canInstallApps = true) to R.string.r_inst,
            clean.copy(fullScreenAlerts = true) to R.string.r_full,
            clean.copy(daysInstalled = 2) to R.string.r_new,
        )
        cases.forEach { (facts, reason) -> assertEquals(facts.toString(), listOf(reason), score(facts).reasons) }
    }

    @Test fun threeStrongCluesEachMakeCheckOnTheirOwn() {
        listOf(clean.copy(fromStore = false), clean.copy(hasIcon = false), clean.copy(accessibilityOn = true),
            clean.copy(deviceAdmin = true), clean.copy(isHomeScreen = true), clean.copy(isLauncher = true))
            .forEach { assertEquals(it.toString(), Level.CHECK, level(it)) }
    }

    @Test fun weakCluesAloneStayOk() {
        assertEquals(Level.OK, level(clean.copy(drawsOverApps = true)))             // 2
        assertEquals(Level.OK, level(clean.copy(name = "Flashlight")))             // 2
        assertEquals(Level.OK, level(clean.copy(canInstallApps = true, daysInstalled = 0))) // 2
    }

    @Test fun thresholdsAreExact() {
        // 5 points: CHECK. 6 points: BAD.
        assertEquals(Level.CHECK, level(clean.copy(fromStore = false, drawsOverApps = true)))
        assertEquals(Level.BAD, level(clean.copy(fromStore = false, drawsOverApps = true, daysInstalled = 1)))
        // 3 points: CHECK. 2 points: OK.
        assertEquals(Level.CHECK, level(clean.copy(drawsOverApps = true, daysInstalled = 1)))
        assertEquals(Level.OK, level(clean.copy(drawsOverApps = true)))
    }

    @Test fun typicalJunkAppsAreBad() {
        // Sideloaded "cleaner" that draws over apps: the fake app the end-to-end test uses.
        assertEquals(Level.BAD, level(clean.copy(pkg = "com.fake.cleaner", name = "Super Cleaner", fromStore = false, drawsOverApps = true, daysInstalled = 0)))
        // Hidden icon plus accessibility: classic adware.
        assertEquals(Level.BAD, level(clean.copy(hasIcon = false, accessibilityOn = true)))
        // A store "booster" with overlay, install and full-screen alert powers, installed yesterday.
        assertEquals(Level.BAD, level(clean.copy(name = "Battery Saver Pro", drawsOverApps = true, canInstallApps = true, fullScreenAlerts = true, daysInstalled = 1)))
        // Korean junk name from a store, with overlay, new.
        assertEquals(Level.BAD, level(clean.copy(name = "폰 청소 부스터", drawsOverApps = true, canInstallApps = true, fullScreenAlerts = true)))
    }

    @Test fun launchers() {
        // A launcher that is not the home screen is suspicious: it may be waiting to take over.
        assertEquals(Level.CHECK, level(clean.copy(isLauncher = true)))
        // As the home screen the launcher clue is not counted twice.
        assertEquals(listOf(R.string.r_home), score(clean.copy(isLauncher = true, isHomeScreen = true)).reasons)
        // Sideloaded launcher, the "Pretty Home" fake app: BAD whether or not it is the home screen.
        assertEquals(Level.BAD, level(clean.copy(name = "Pretty Home", isLauncher = true, fromStore = false)))
        assertEquals(Level.BAD, level(clean.copy(name = "Pretty Home", isLauncher = true, isHomeScreen = true, fromStore = false)))
    }

    @Test fun wellKnownAppsFromAStoreAreTrusted() {
        listOf("com.whatsapp", "com.kakao.talk", "com.nhn.android.search", "viva.republica.toss", "com.google.android.youtube")
            .forEach { assertEquals(it, Level.OK, level(clean.copy(pkg = it, drawsOverApps = true, accessibilityOn = true, daysInstalled = 0))) }
    }

    @Test fun wellKnownNamesOutsideAStoreAreNotTrusted() {
        // Anyone can sideload an app called com.kakao.something.
        assertEquals(Level.BAD, level(clean.copy(pkg = "com.kakao.talk.plus", fromStore = false, accessibilityOn = true)))
        // A look-alike prefix does not count as well known.
        assertEquals(Level.CHECK, level(clean.copy(pkg = "com.kakaotalk.fake", accessibilityOn = true)))
    }

    @Test fun junkNames() {
        listOf("Super Cleaner", "Phone Cleaner", "RAM Booster", "Battery Saver", "Flashlight", "QR Scanner", "Junk Remover",
            "Speed Up Phone", "Antivirus Free", "HD Wallpaper", "Cool Launcher", "PDF Reader", "Weather Live",
            "클리너", "폰 청소", "메모리 정리", "부스터", "최적화", "배터리 절약", "손전등", "백신", "배경화면", "런처", "날씨", "운세", "돈버는 앱", "만보기")
            .forEach { assertTrue(it, R.string.r_junk in score(clean.copy(name = it)).reasons) }
        listOf("Chess", "KakaoTalk", "Calendar", "Clean Master Chef Recipes".replace("Clean", "Klean"), "Photos", "카카오톡", "네이버", "사진")
            .forEach { assertFalse(it, R.string.r_junk in score(clean.copy(name = it)).reasons) }
    }

    @Test fun newnessBoundary() {
        assertTrue(R.string.r_new in score(clean.copy(daysInstalled = 13)).reasons)
        assertFalse(R.string.r_new in score(clean.copy(daysInstalled = 14)).reasons)
    }
}
