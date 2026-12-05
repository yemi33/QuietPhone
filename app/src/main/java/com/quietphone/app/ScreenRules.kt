package com.quietphone.app

/**
 * What the guard does when a new screen opens. Pure, so every branch is tested in ScreenRulesTest.
 * The order matters: protecting settings comes first, then phone calls and system parts, then installs, then ads.
 */
object ScreenRules {
    enum class Act {
        /** A screen that could give an app power over the phone. Cover it and go back. */
        BLOCK_SETTINGS,
        /** Phone calls, Settings and system parts. Never touched. */
        SYSTEM,
        /** An app store or installer while installs are locked. */
        BLOCK_INSTALL,
        /** Covering ads is off. Payment alerts still run. */
        NO_COVER,
        /** A full-screen ad. Cover it with a "Close ad" button. */
        CLOSE_AD,
        /** He opened this app himself: keep its content and only cover the ads inside. */
        KEEP,
        /** It put itself on screen: block it if it is rated BAD. */
        CHECK_APP,
    }

    data class Seen(
        val pkg: String, val cls: String, val title: String? = null,
        val settingsLocked: Boolean = true, val removing: Boolean = false, val system: Boolean = false,
        val installsLocked: Boolean = true, val coverAds: Boolean = true, val trusted: Boolean = false,
        val homeActivity: String? = null, val invited: Boolean = false, val welcomed: Boolean = false,
        val askingVpn: Boolean = false,
    )

    /**
     * The narrow exceptions to settings protection. Removing an app may need its device admin switched off first,
     * and turning protection on needs Android's own VPN question. Neither opens the rest of the power screens.
     */
    private fun expected(s: Seen) = s.removing && s.cls.contains("DeviceAdmin") || s.askingVpn && s.pkg == "com.android.vpndialogs"

    fun decide(s: Seen): Act = when {
        s.settingsLocked && !expected(s) && (AdRules.isPowerScreen(s.pkg, s.cls) || AdRules.isPowerTitle(s.pkg, s.cls, s.title)) -> Act.BLOCK_SETTINGS
        s.system -> Act.SYSTEM
        s.installsLocked && (AdRules.isStore(s.pkg) || AdRules.isInstaller(s.pkg) && !AdRules.isUninstall(s.cls, s.title) && !s.removing) -> Act.BLOCK_INSTALL
        !s.coverAds -> Act.NO_COVER
        AdRules.isAdScreen(s.cls) && s.homeActivity != s.cls && !s.trusted -> Act.CLOSE_AD
        s.invited || s.welcomed -> Act.KEEP
        else -> Act.CHECK_APP
    }

    /** Opened by a tap on the home screen or inside the same app, in the last 3 seconds. */
    fun invited(sinceTapMs: Long, tapIn: String, home: String?, pkg: String) =
        sinceTapMs in 0 until 3000 && tapIn.isNotEmpty() && (tapIn == home || tapIn == pkg)

    /** On a home screen, cover the smaller ads first and never more than 40% in total. Boxes are (width, height). */
    fun <T> underCap(boxes: List<T>, screenArea: Long, area: (T) -> Long): List<T> {
        var left = screenArea * 4 / 10
        return boxes.sortedBy(area).filter { val a = area(it); if (a <= left) { left -= a; true } else false }
    }
}

/**
 * App ratings, kept for a minute. A null rating means the app came with the phone.
 * An old rating is still used while a fresh one is fetched, so a cover over a bad app never drops out.
 */
class Ratings(private val maxAge: Long = 60_000) {
    private val map = java.util.concurrent.ConcurrentHashMap<String, Pair<Long, Level?>>()

    /** The latest known rating, or null if none yet. Calls [fetch] when it is missing or old, at most once per [maxAge]. */
    fun get(pkg: String, now: Long, fetch: () -> Unit): Level? {
        val known = map[pkg]
        if (known != null && now - known.first < maxAge) return known.second
        map[pkg] = now to known?.second
        fetch()
        return known?.second
    }

    fun put(pkg: String, now: Long, level: Level?) { map[pkg] = now to level }
}
