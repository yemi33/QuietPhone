package com.quietphone.app

import com.quietphone.app.ScreenRules.Act
import com.quietphone.app.ScreenRules.Seen
import org.junit.Assert.*
import org.junit.Test

/** What the guard does with each new screen: settings protection, install lock, ad covers, bad apps. */
class ScreenRulesTest {
    private val settings = "com.android.settings"
    private fun act(s: Seen) = ScreenRules.decide(s)

    // ---------- family settings protection ----------

    @Test fun powerScreensAreBlockedWhileSettingsAreLocked() {
        listOf("Settings\$AccessibilitySettingsActivity", "Settings\$AccessibilityDetailsSettingsActivity", "DeviceAdminAdd",
            "Settings\$DeviceAdminSettingsActivity", "Settings\$OverlaySettingsActivity", "Settings\$ManageExternalSourcesActivity",
            "Settings\$NotificationAccessSettingsActivity", "Settings\$WriteSettingsActivity", "Settings\$VpnSettingsActivity",
            "Settings\$AvailableVirtualKeyboardActivity", "Settings\$PrivateDnsSettingsActivity")
            .forEach { assertEquals(it, Act.BLOCK_SETTINGS, act(Seen(settings, "$settings.$it", system = true))) }
        assertEquals(Act.BLOCK_SETTINGS, act(Seen("com.android.vpndialogs", "com.android.vpndialogs.ConfirmDialog")))
        assertEquals(Act.BLOCK_SETTINGS, act(Seen("com.google.android.permissioncontroller", "com.android.permissioncontroller.role.ui.RequestRoleActivity")))
    }

    @Test fun pagesOpenedInsideSubSettingsAreBlockedByTitle() {
        listOf("Accessibility", "Device admin apps", "Display over other apps", "Install unknown apps", "Notification access",
            "Device & app notifications", "Modify system settings", "VPN", "On-screen keyboard", "Private DNS", "Special app access",
            "접근성", "기기 관리자 앱", "다른 앱 위에 표시", "출처를 알 수 없는 앱 설치", "알림 액세스", "특수 앱 액세스")
            .forEach { assertEquals(it, Act.BLOCK_SETTINGS, act(Seen(settings, "$settings.SubSettings", title = it, system = true))) }
    }

    @Test fun everydaySettingsStayOpen() {
        listOf("Settings" to null, "SubSettings" to "Wi‑Fi", "SubSettings" to "Display", "SubSettings" to "Sound & vibration",
            "SubSettings" to "Apps", "SubSettings" to "App info", "SubSettings" to "디스플레이", "Settings\$WifiSettingsActivity" to null,
            "homepage.SettingsHomepageActivity" to "Settings",
            // The home screen's "fix home screen" button opens these, so they must stay open.
            "Settings\$HomeSettingsActivity" to "Default home app", "SubSettings" to "Default apps", "SubSettings" to "기본 앱")
            .forEach { (c, t) -> assertEquals("$c $t", Act.SYSTEM, act(Seen(settings, "$settings.$c", title = t, system = true))) }
        // The main Settings list mentions "Accessibility" as a row, but its own title is "Settings".
        assertEquals(Act.SYSTEM, act(Seen(settings, "$settings.Settings", title = "Accessibility", system = true)))
    }

    @Test fun powerTitlesOnlyCountInsideSettings() {
        // An app naming its own screen "Accessibility" is not Settings.
        assertEquals(Act.CHECK_APP, act(Seen("com.evil", "com.evil.SubSettings", title = "Accessibility")))
        assertEquals(Act.CHECK_APP, act(Seen("com.evil", "com.evil.AccessibilitySettings")))
    }

    @Test fun familyCanOpenPowerScreensWhileUnlocked() {
        assertEquals(Act.SYSTEM, act(Seen(settings, "$settings.Settings\$AccessibilitySettingsActivity", settingsLocked = false, system = true)))
        assertEquals(Act.SYSTEM, act(Seen(settings, "$settings.SubSettings", title = "Accessibility", settingsLocked = false, system = true)))
    }

    @Test fun removingAnAppMaySwitchOffItsDeviceAdminButNothingElse() {
        assertEquals(Act.SYSTEM, act(Seen(settings, "$settings.DeviceAdminAdd", removing = true, system = true)))
        assertEquals(Act.SYSTEM, act(Seen(settings, "$settings.Settings\$DeviceAdminSettingsActivity", removing = true, system = true)))
        assertEquals(Act.BLOCK_SETTINGS, act(Seen(settings, "$settings.Settings\$AccessibilitySettingsActivity", removing = true, system = true)))
        assertEquals(Act.BLOCK_SETTINGS, act(Seen(settings, "$settings.SubSettings", title = "Install unknown apps", removing = true, system = true)))
    }

    @Test fun turningProtectionOnOnlyLetsTheVpnQuestionThrough() {
        assertEquals(Act.CHECK_APP, act(Seen("com.android.vpndialogs", "com.android.vpndialogs.ConfirmDialog", askingVpn = true)))
        assertEquals(Act.BLOCK_SETTINGS, act(Seen("com.android.vpndialogs", "com.android.vpndialogs.ConfirmDialog")))
        assertEquals(Act.BLOCK_SETTINGS, act(Seen(settings, "$settings.Settings\$VpnSettingsActivity", askingVpn = true, system = true)))
        assertEquals(Act.BLOCK_SETTINGS, act(Seen(settings, "$settings.Settings\$AccessibilitySettingsActivity", askingVpn = true, system = true)))
    }

    // ---------- phone calls and system ----------

    @Test fun systemPartsAreNeverTouchedEvenIfTheyLookLikeAds() {
        assertEquals(Act.SYSTEM, act(Seen("com.google.android.dialer", "com.google.android.gms.ads.AdActivity", system = true)))
    }

    // ---------- install lock ----------

    @Test fun storesAndInstallersAreBlockedWhileInstallsAreLocked() {
        listOf("com.android.vending", "com.skt.skaf.A000Z00040", "com.sec.android.app.samsungapps", "com.apkpure.aegon")
            .forEach { assertEquals(it, Act.BLOCK_INSTALL, act(Seen(it, "$it.Main"))) }
        listOf("com.google.android.packageinstaller", "com.android.packageinstaller")
            .forEach { assertEquals(it, Act.BLOCK_INSTALL, act(Seen(it, "com.android.packageinstaller.PackageInstallerActivity"))) }
    }

    @Test fun uninstallScreensStayOpen() {
        assertEquals(Act.CHECK_APP, act(Seen("com.google.android.packageinstaller", "com.android.packageinstaller.UninstallerActivity")))
        // Some installers show a confirm step in a generic activity while the cleanup list is removing apps.
        assertEquals(Act.CHECK_APP, act(Seen("com.google.android.packageinstaller", "com.android.packageinstaller.InstallStart", removing = true)))
    }

    @Test fun newerAndroidAsksAboutUninstallInAPlainDialog() {
        val pi = "com.google.android.packageinstaller"
        assertEquals(Act.CHECK_APP, act(Seen(pi, "androidx.appcompat.app.AlertDialog", title = "Uninstall this app?")))
        assertEquals(Act.CHECK_APP, act(Seen(pi, "androidx.appcompat.app.AlertDialog", title = "Do you want to uninstall this app?")))
        assertEquals(Act.CHECK_APP, act(Seen(pi, "androidx.appcompat.app.AlertDialog", title = "이 앱을 제거하시겠습니까?")))
        assertEquals(Act.CHECK_APP, act(Seen(pi, "androidx.appcompat.app.AlertDialog", title = "앱을 삭제할까요?")))
        // The same plain dialog asking to install is still blocked.
        assertEquals(Act.BLOCK_INSTALL, act(Seen(pi, "androidx.appcompat.app.AlertDialog", title = "Do you want to install this app?")))
        assertEquals(Act.BLOCK_INSTALL, act(Seen(pi, "androidx.appcompat.app.AlertDialog", title = "이 앱을 설치하시겠습니까?")))
        assertEquals(Act.BLOCK_INSTALL, act(Seen(pi, "androidx.appcompat.app.AlertDialog")))
    }

    @Test fun installsOpenWhenFamilyUnlocksThem() {
        assertEquals(Act.CHECK_APP, act(Seen("com.android.vending", "com.android.vending.AssetBrowserActivity", installsLocked = false)))
        assertEquals(Act.CHECK_APP, act(Seen("com.android.packageinstaller", "com.android.packageinstaller.PackageInstallerActivity", installsLocked = false)))
    }

    @Test fun installLockWorksEvenWithAdCoversOff() {
        assertEquals(Act.BLOCK_INSTALL, act(Seen("com.android.vending", "x.Main", coverAds = false)))
    }

    // ---------- ads and bad apps ----------

    @Test fun fullScreenAdsGetCloseCover() {
        listOf("com.google.android.gms.ads.AdActivity", "com.applovin.adview.AppLovinFullscreenActivity", "com.unity3d.ads.adunit.AdUnitActivity",
            "com.facebook.ads.AudienceNetworkActivity", "com.bytedance.sdk.openadsdk.activity.TTFullScreenVideoActivity", "com.mbridge.msdk.activity.MBCommonActivity")
            .forEach { assertEquals(it, Act.CLOSE_AD, act(Seen("com.some.game", it))) }
    }

    @Test fun fullScreenAdsAreCoveredEvenInAnAppHeOpened() {
        assertEquals(Act.CLOSE_AD, act(Seen("com.some.game", "com.google.android.gms.ads.AdActivity", invited = true)))
    }

    @Test fun adScreenRulesRespectFamilyChoices() {
        val ad = "com.google.android.gms.ads.AdActivity"
        assertEquals(Act.NO_COVER, act(Seen("com.some.game", ad, coverAds = false)))
        assertEquals(Act.CHECK_APP, act(Seen("com.some.game", ad, trusted = true)))
        // A home screen whose own activity happens to live in an ad package is never covered whole.
        assertEquals(Act.CHECK_APP, act(Seen("com.launcher", ad, homeActivity = ad)))
    }

    @Test fun appsHeOpenedKeepTheirContent() {
        assertEquals(Act.KEEP, act(Seen("com.fake.cleaner", "com.fake.cleaner.Main", invited = true)))
        assertEquals(Act.KEEP, act(Seen("com.fake.cleaner", "com.fake.cleaner.Other", welcomed = true)))
        assertEquals(Act.CHECK_APP, act(Seen("com.fake.cleaner", "com.fake.cleaner.Main")))
    }

    @Test fun invitedMeansATapOnHomeOrInTheSameAppWithinThreeSeconds() {
        assertTrue(ScreenRules.invited(500, "com.launcher", "com.launcher", "com.app"))
        assertTrue(ScreenRules.invited(2999, "com.app", "com.launcher", "com.app"))
        assertFalse(ScreenRules.invited(3000, "com.launcher", "com.launcher", "com.app"))
        // A tap on a notification (System UI) or in another app does not invite a pop-up.
        assertFalse(ScreenRules.invited(100, "com.android.systemui", "com.launcher", "com.app"))
        assertFalse(ScreenRules.invited(100, "com.other", "com.launcher", "com.app"))
        // No tap yet, or an unknown home screen.
        assertFalse(ScreenRules.invited(100, "", null, "com.app"))
        assertFalse(ScreenRules.invited(-1, "com.launcher", "com.launcher", "com.app"))
    }

    @Test fun homeScreenCoversStayUnderFortyPercent() {
        val area = 1000L * 2000
        val boxes = listOf(1000L * 700, 1000L * 200, 1000L * 100, 1000L * 300) // 70%, 10%, 5%, 15% of the screen
        val kept = ScreenRules.underCap(boxes, area) { it }
        assertTrue(kept.sum() <= area * 4 / 10)
        assertEquals(listOf(100_000L, 200_000L, 300_000L), kept) // the smaller ads, not the huge one
        assertEquals(emptyList<Long>(), ScreenRules.underCap(listOf(area), area) { it })
    }

    // ---------- app ratings ----------

    @Test fun anOldRatingIsStillUsedWhileItIsRefreshed() {
        val r = Ratings(maxAge = 60_000)
        var fetches = 0
        assertNull(r.get("com.bad", 0) { fetches++ })            // not known yet: fetch
        assertNull(r.get("com.bad", 100) { fetches++ })          // fetch already under way
        assertEquals(1, fetches)
        r.put("com.bad", 200, Level.BAD)
        assertEquals(Level.BAD, r.get("com.bad", 30_000) { fetches++ })
        assertEquals(1, fetches)
        // A minute later it is refreshed, but the cover keeps using BAD meanwhile instead of dropping out.
        assertEquals(Level.BAD, r.get("com.bad", 61_000) { fetches++ })
        assertEquals(2, fetches)
        assertEquals(Level.BAD, r.get("com.bad", 61_500) { fetches++ })
        assertEquals(2, fetches)
        r.put("com.bad", 62_000, Level.OK)
        assertEquals(Level.OK, r.get("com.bad", 62_100) { fetches++ })
    }
}
