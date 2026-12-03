package com.quietphone.app

/** Pure rules for spotting ads and install screens. No Android types, so they are easy to test. */
object AdRules {
    private val AD_SCREENS = listOf(
        "com.google.android.gms.ads.", "com.google.android.libraries.ads.", "com.applovin.", "com.unity3d.ads.",
        "com.unity3d.services.ads.", "com.ironsource.", "com.vungle.", "com.facebook.ads.", "com.mbridge.", "com.mintegral.",
        "com.inmobi.ads.", "com.chartboost.", "com.startapp.", "com.bytedance.sdk.openadsdk.", "com.adcolony.",
        "com.tapjoy.", "com.fyber.", "com.smaato.", "io.bidmachine.", "com.moloco.", "com.my.target.", "com.yandex.mobile.ads.")
    private val AD_ID = Regex("(^|[_\\-/:.])(ad|ads|adview|adbanner|banner_?ad|native_?ad|google_ads_iframe|aswift|admob|advert|advertisement)([_\\-/:.0-9]|$)", RegexOption.IGNORE_CASE)
    private val LABEL = Regex("(ad|ads|advertisement|sponsored|promoted|test ad|광고|협찬|스폰서|파워링크|유료 ?광고|ad ?광고)([ ]?[·•:].*)?", RegexOption.IGNORE_CASE)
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
    fun isAdId(id: String?) = id != null && AD_ID.containsMatchIn(id.substringAfter(":id/"))
    fun isAdLabel(t: String?) = t != null && t.length <= 60 && LABEL.matches(t.trim())
    fun isStore(pkg: String) = pkg in STORES
    fun isInstaller(pkg: String) = pkg.endsWith(".packageinstaller")
    fun isUninstall(cls: String) = cls.contains("uninstall", ignoreCase = true)
}
