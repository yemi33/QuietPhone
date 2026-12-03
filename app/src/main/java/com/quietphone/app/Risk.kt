package com.quietphone.app

data class AppFacts(
    val pkg: String, val name: String,
    val fromStore: Boolean, val hasIcon: Boolean, val drawsOverApps: Boolean,
    val accessibilityOn: Boolean, val deviceAdmin: Boolean, val isHomeScreen: Boolean,
    val isLauncher: Boolean,
    val canInstallApps: Boolean, val fullScreenAlerts: Boolean, val daysInstalled: Int,
)
enum class Level { BAD, CHECK, OK }
data class Verdict(val level: Level, val reasons: List<Int>)

object Risk {
    private val JUNK = Regex("clean(er)?\\b|booster|\\bboost\\b|battery saver|flashlight|\\bqr\\b|junk|speed up|phone master|antivirus|virus|wallpaper|launcher|file recovery|pdf reader|weather|클리너|청소|정리|부스터|최적화|배터리|손전등|백신|바이러스|배경화면|런처|QR|날씨|속도|가속|운세|복권|돈버는|돈 버는|캐시워크|만보기", RegexOption.IGNORE_CASE)
    private val WELL_KNOWN = listOf("com.google.", "com.whatsapp", "com.facebook.", "com.instagram.", "com.microsoft.",
        "org.mozilla.", "com.samsung.", "com.sec.", "us.zoom.", "com.skype.", "org.telegram.", "org.thoughtcrime.securesms",
        "com.kakao.", "com.kakaobank.", "com.nhn.android.", "com.naver.", "viva.republica.toss", "com.kbstar.", "com.shinhan.", "com.wooribank.", "com.kebhana.", "nh.smart.", "com.coupang.", "com.sktelecom.", "com.skt.", "com.kt.", "com.lguplus.", "kr.go.", "kr.or.", "jp.naver.line", "com.viber", "com.netflix.", "com.spotify.", "com.amazon.")

    /** Scores clues. These are warning signs, not proof, so a person always decides what to remove. */
    fun judge(a: AppFacts): Verdict {
        if (a.fromStore && WELL_KNOWN.any { a.pkg.startsWith(it) }) return Verdict(Level.OK, emptyList())
        var score = 0
        val why = mutableListOf<Int>()
        fun clue(hit: Boolean, points: Int, text: Int) { if (hit) { score += points; why += text } }
        clue(!a.fromStore, 3, R.string.r_store)
        clue(!a.hasIcon, 3, R.string.r_icon)
        clue(a.accessibilityOn, 3, R.string.r_access)
        clue(a.deviceAdmin, 3, R.string.r_admin)
        clue(a.isHomeScreen, 3, R.string.r_home)
        clue(a.isLauncher && !a.isHomeScreen, 3, R.string.r_launcher)
        clue(a.drawsOverApps, 2, R.string.r_over)
        clue(JUNK.containsMatchIn(a.name), 2, R.string.r_junk)
        clue(a.canInstallApps, 1, R.string.r_inst)
        clue(a.fullScreenAlerts, 1, R.string.r_full)
        clue(a.daysInstalled < 14, 1, R.string.r_new)
        return Verdict(if (score >= 6) Level.BAD else if (score >= 3) Level.CHECK else Level.OK, why)
    }
}
