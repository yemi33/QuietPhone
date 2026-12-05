package com.quietphone.app

/** Pure rules for spotting ads and install screens. No Android types, so they are easy to test. */
object AdRules {
    private val AD_SCREENS = listOf(
        "com.google.android.gms.ads.", "com.google.android.libraries.ads.", "com.applovin.", "com.unity3d.ads.",
        "com.unity3d.services.ads.", "com.ironsource.", "com.vungle.", "com.facebook.ads.", "com.mbridge.", "com.mintegral.",
        "com.inmobi.ads.", "com.chartboost.", "com.startapp.", "com.bytedance.sdk.openadsdk.", "com.adcolony.",
        "com.tapjoy.", "com.fyber.", "com.smaato.", "io.bidmachine.", "com.moloco.", "com.my.target.", "com.yandex.mobile.ads.")
    private val AD_ID = Regex("(^|[_\\-/:.])(ad|ads|adview|adbanner|banner_?ad|native_?ad|google_ads_iframe|aswift|admob|advert|advertisement)([_\\-/:.0-9]|$)", RegexOption.IGNORE_CASE)
    /** camelCase ids such as adContainer or nativeAdView. Case matters here, so "address" and "adapter" do not count. */
    private val AD_ID_CAMEL = Regex("(?:(?:^|[_\\-/:.])ad(?=[A-Z])|(?:^|[_\\-/:.]|(?<=[a-z0-9]))Ads?)(View|Container|Layout|Frame|Banner|Unit|Slot|Holder)?(?=[A-Z_\\-0-9]|$)")
    private val LABEL = Regex("(ad|ads|advertisement|sponsored|promoted|test ad|ads by google|광고|협찬|스폰서|파워링크|광고|협찬|스폰서|파워링크|유료 ?광고|ad ?광고)([ ]?[·•:].*)?", RegexOption.IGNORE_CASE)
    private val STORES = setOf("com.android.vending", "com.skt.skaf.A000Z00040", "com.sec.android.app.samsungapps", "com.amazon.venezia",
        "com.huawei.appmarket", "com.xiaomi.mipicks", "com.oppo.market", "com.heytap.market", "com.vivo.appstore",
        "com.aptoide.partners", "cm.aptoide.pt", "com.uptodown", "com.apkpure.aegon")

    fun isAdScreen(cls: String) = AD_SCREENS.any { cls.startsWith(it) }
    private val POWER = listOf("AccessibilitySettings", "AccessibilityDetails", "DeviceAdminAdd", "DeviceAdminSettings", "OverlaySettings", "ManageExternalSources",
        "NotificationAccess", "WriteSettings", "ManageWriteSettings", "VpnSettings", "InputMethodAndSubtype", "AvailableVirtualKeyboard", "PrivateDns")
    /** Screens where an app can be given power over the phone. The rest of Settings stays open. */
    fun isPowerScreen(pkg: String, cls: String) = pkg == "com.android.vpndialogs" ||
        pkg.endsWith(".permissioncontroller") && cls.contains("RequestRole") ||
        (pkg.endsWith(".settings") || pkg == "com.android.settings") && POWER.any { cls.substringAfterLast('.').contains(it) }

    /** Page titles of the same screens, for when Settings opens them inside one generic activity (SubSettings). */
    private val POWER_TITLES = setOf("accessibility", "device admin apps", "device administrators", "device admin", "display over other apps",
        "appear on top", "install unknown apps", "notification access", "device & app notifications", "notification read, reply & control",
        "modify system settings", "vpn", "on-screen keyboard", "manage on-screen keyboards", "keyboards", "private dns", "special app access",
        "접근성", "기기 관리자 앱", "기기 관리자", "다른 앱 위에 표시", "출처를 알 수 없는 앱 설치", "알 수 없는 앱 설치", "알림 액세스", "기기 및 앱 알림",
        "시스템 설정 수정", "화면 키보드", "화면 키보드 관리", "키보드", "비공개 dns", "특수 앱 액세스", "특별한 앱 액세스")
    fun isPowerTitle(pkg: String, cls: String, title: String?) = title != null && isSettings(pkg) &&
        !cls.substringAfterLast('.').startsWith("Settings") && title.trim().lowercase() in POWER_TITLES
    private fun isSettings(pkg: String) = pkg.endsWith(".settings") || pkg == "com.android.settings"

    private val BILLING = listOf("com.android.billingclient.", "com.google.android.gms.wallet", "com.google.android.finsky.billing", "com.google.android.finsky.purchase")
    private val PAY_APPS = setOf("com.paypal.android.p2pmobile", "com.venmo", "viva.republica.toss", "com.kakaopay.app", "com.naverfin.payapp", "com.samsung.android.spay", "com.nhnent.payapp", "com.squareup.cash", "com.zellepay.zelle",
        "com.westernunion.android.mtapp", "com.moneygram.mgo", "com.google.android.apps.walletnfcrel", "com.google.android.apps.nbu.paisa.user", "com.phonepe.app", "net.one97.paytm")
    private val CARD = Regex("card ?number|credit card number|cardnumber|card-number|cc-?number|cc_number|카드 ?번호", RegexOption.IGNORE_CASE)
    private val CARD_EXTRA = Regex("\\bcvv2?\\b|\\bcvc\\b|security code|expir(y|ation)|expiry date|mm ?/ ?yy|유효 ?기간|보안 ?코드|비밀번호 ?앞", RegexOption.IGNORE_CASE)
    fun isBilling(cls: String) = BILLING.any { cls.startsWith(it) }
    fun isPayApp(pkg: String) = pkg in PAY_APPS
    /** Field labels from a page. Needs two different card fields, so a page that only mentions cards does not count. */
    fun isCardForm(labels: List<String>) = labels.any { CARD.containsMatchIn(it) } && labels.any { CARD_EXTRA.containsMatchIn(it) }

    /** Looks at the view's own id only, not the app's package name. */
    fun isAdId(id: String?) = id != null && id.substringAfter(":id/").let { AD_ID.containsMatchIn(it) || AD_ID_CAMEL.containsMatchIn(it) }
    fun isAdLabel(t: String?) = t != null && t.length <= 60 && LABEL.matches(t.trim())
    fun isStore(pkg: String) = pkg in STORES
    fun isInstaller(pkg: String) = pkg.endsWith(".packageinstaller")
    /** Removing an app. Newer Android asks in a plain dialog, so its title counts too. */
    fun isUninstall(cls: String, title: String? = null) = cls.contains("uninstall", ignoreCase = true) ||
        title != null && UNINSTALL_TITLE.containsMatchIn(title)
    private val UNINSTALL_TITLE = Regex("uninstall|제거|삭제", RegexOption.IGNORE_CASE)
}
