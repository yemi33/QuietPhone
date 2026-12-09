package com.quietphone.app

import org.junit.Assert.*
import org.junit.Test

/** Which parts of a page count as ads, and which never do. */
class AdRulesTest {
    @Test fun adViewIds() {
        listOf("com.x:id/ad_view", "com.x:id/adview", "com.x:id/adView", "com.x:id/adContainer", "com.x:id/ad_container",
            "com.x:id/banner_ad", "com.x:id/nativeAdView", "com.x:id/native_ad", "com.x:id/bannerAdContainer", "com.x:id/headerAd",
            "com.x:id/ads", "com.x:id/admob_banner", "com.x:id/advert_slot", "com.x:id/ad-frame", "google_ads_iframe_0", "aswift_1",
            "com.fake.news:id/ad_view")
            .forEach { assertTrue(it, AdRules.isAdId(it)) }
    }

    @Test fun everydayIdsAreNotAds() {
        listOf("com.x:id/add_button", "com.x:id/address", "com.x:id/download", "com.x:id/header", "com.x:id/read_more",
            "com.x:id/adapter_list", "com.x:id/roadMap", "com.x:id/loadAddress", "com.x:id/btnAdd", "com.x:id/lastAdded",
            "com.x:id/headerAdapter", "com.x:id/adminPanel", "com.x:id/AdminPanel", "com.x:id/shadow", "com.x:id/badge",
            "com.x:id/gradient", "com.x:id/thread", "com.ad.app:id/list", "com.x:id/real_button", "com.x:id/upload")
            .forEach { assertFalse(it, AdRules.isAdId(it)) }
        assertFalse(AdRules.isAdId(null))
    }

    @Test fun adLabels() {
        listOf("Ad", "AD", "Ads", "Sponsored", "Promoted", "Advertisement", "Ad · 0:15", "Sponsored · Shop now", " Ad ", "Test Ad",
            "Ads by Google", "광고", "협찬", "스폰서", "파워링크", "유료 광고", "광고 · 더보기")
            .forEach { assertTrue(it, AdRules.isAdLabel(it)) }
    }

    @Test fun everydayTextIsNotAnAdLabel() {
        listOf("Add", "Adam", "Admin", "Read", "Ad hoc meeting", "Add to cart", "Sponsored content policy for advertisers and readers alike",
            "광고 설정", "신문광고학과", "REAL BUTTON", "", "Address")
            .forEach { assertFalse(it, AdRules.isAdLabel(it)) }
        assertFalse(AdRules.isAdLabel(null))
        assertFalse(AdRules.isAdLabel("Ad " + "x".repeat(80)))
    }

    @Test fun settingsPackagesRequireTheExactCaseSensitiveSuffix() {
        listOf("com.android.settings", "com.vendor.settings", ".settings").forEach { pkg ->
            assertTrue(pkg, AdRules.isPowerScreen(pkg, "$pkg.AccessibilitySettings"))
            assertTrue(pkg, AdRules.isPowerTitle(pkg, "$pkg.SubSettings", "Accessibility"))
        }
        listOf("", "settings", "com.android.Settings", "com.android.settingsx", "com.android.settings.extra").forEach { pkg ->
            assertFalse(pkg, AdRules.isPowerScreen(pkg, "$pkg.AccessibilitySettings"))
            assertFalse(pkg, AdRules.isPowerTitle(pkg, "$pkg.SubSettings", "Accessibility"))
        }
    }

    @Test fun storesInstallersAndUninstall() {
        assertTrue(AdRules.isStore("com.android.vending"))
        assertTrue(AdRules.isStore("com.skt.skaf.A000Z00040")) // ONE store
        assertFalse(AdRules.isStore("com.android.chrome"))
        assertTrue(AdRules.isInstaller("com.google.android.packageinstaller"))
        assertTrue(AdRules.isInstaller("com.android.packageinstaller"))
        assertFalse(AdRules.isInstaller("com.fake.packageinstallerx"))
        assertTrue(AdRules.isUninstall("com.android.packageinstaller.UninstallerActivity"))
        assertTrue(AdRules.isUninstall("com.android.packageinstaller.v2.ui.UninstallLaunch"))
        assertFalse(AdRules.isUninstall("com.android.packageinstaller.PackageInstallerActivity"))
    }

    @Test fun paymentScreens() {
        assertTrue(AdRules.isBilling("com.android.billingclient.api.ProxyBillingActivity"))
        assertTrue(AdRules.isBilling("com.google.android.finsky.billing.acquire.LockToPortraitUiBuilderHostActivity"))
        assertFalse(AdRules.isBilling("com.some.game.ShopActivity"))
        listOf("viva.republica.toss", "com.kakaopay.app", "com.samsung.android.spay", "com.paypal.android.p2pmobile")
            .forEach { assertTrue(it, AdRules.isPayApp(it)) }
        assertFalse(AdRules.isPayApp("com.kakao.talk"))
    }

    @Test fun cardFormsNeedTwoDifferentCardFields() {
        assertTrue(AdRules.isCardForm(listOf("Card number", "CVV")))
        assertTrue(AdRules.isCardForm(listOf("cardnumber", "MM / YY")))
        assertTrue(AdRules.isCardForm(listOf("Name", "Credit card number", "Expiration")))
        assertTrue(AdRules.isCardForm(listOf("com.x:id/cc_number", "Security code")))
        assertTrue(AdRules.isCardForm(listOf("카드 번호", "유효 기간")))
        assertTrue(AdRules.isCardForm(listOf("카드번호", "비밀번호 앞 2자리")))
        assertFalse(AdRules.isCardForm(listOf("Card number")))
        assertFalse(AdRules.isCardForm(listOf("We accept card payments", "Expiry date")))
        assertFalse(AdRules.isCardForm(listOf("Search", "Email")))
        assertFalse(AdRules.isCardForm(emptyList()))
    }
}
