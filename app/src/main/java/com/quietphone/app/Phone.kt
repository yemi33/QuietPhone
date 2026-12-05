package com.quietphone.app

import android.accessibilityservice.AccessibilityServiceInfo
import android.app.AppOpsManager
import android.app.admin.DeviceAdminReceiver
import android.app.admin.DevicePolicyManager
import android.app.usage.UsageEvents
import android.app.usage.UsageStatsManager
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.pm.ApplicationInfo
import android.content.pm.PackageInfo
import android.content.pm.PackageManager
import android.net.ConnectivityManager
import android.net.Uri
import android.os.Build
import android.os.Process
import android.os.UserManager
import android.view.accessibility.AccessibilityManager

data class PhoneApp(val pkg: String, val name: String, val verdict: Verdict, val lastShown: Long = 0)

class AdminReceiver : DeviceAdminReceiver()

/** Text in the app's own language. Services don't pick up a per-app language by themselves, so apply it here. */
fun Context.tr(id: Int, vararg args: Any): String {
    var c = this
    if (Build.VERSION.SDK_INT >= 33) {
        val langs = getSystemService(android.app.LocaleManager::class.java).applicationLocales
        if (!langs.isEmpty) c = createConfigurationContext(android.content.res.Configuration(resources.configuration).apply { setLocales(langs) })
    }
    return if (args.isEmpty()) c.resources.getString(id) else c.resources.getString(id, *args)
}

object Phone {
    private val STORES = setOf("com.android.vending", "com.sec.android.app.samsungapps", "com.amazon.venezia")

    /** Set while the person is removing an app here, so the install lock does not get in the way. */
    @Volatile var removingUntil = 0L
    /** Set when "Turn on" asks Android for the VPN, so only that question gets through settings protection. */
    @Volatile var askingVpnUntil = 0L
    fun guardOn(c: Context) = android.provider.Settings.Secure.getString(c.contentResolver,
        android.provider.Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES).orEmpty().contains(c.packageName + "/")

    fun uninstall(pkg: String) = Intent(Intent.ACTION_DELETE, Uri.parse("package:$pkg")).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)

    /** The current home screen as (package, screen name), or null if none is chosen. */
    fun home(c: Context): Pair<String, String>? = c.packageManager
        .resolveActivity(Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_HOME), PackageManager.MATCH_DEFAULT_ONLY)
        ?.activityInfo?.takeIf { it.packageName != "android" && !it.name.contains("Resolver") }?.let { it.packageName to it.name }
    fun launchers(c: Context): Set<String> = c.packageManager
        .queryIntentActivities(Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_HOME), PackageManager.MATCH_ALL)
        .map { it.activityInfo.packageName }.toSet()

    fun label(c: Context, pkg: String): String = runCatching {
        clean(c.packageManager.getApplicationInfo(pkg, 0).loadLabel(c.packageManager).toString())
    }.getOrDefault(pkg)

    private val HIDDEN = Regex("[\\p{Cc}\\p{Cf}\\u2028\\u2029]+")
    /**
     * App names are chosen by whoever made the app, and they go into texts and screens.
     * Drops line breaks and invisible direction marks, and keeps names short so one alert stays one text.
     */
    fun clean(name: String, max: Int = 40): String {
        val s = name.replace(HIDDEN, " ").replace(Regex("\\s+"), " ").trim()
        if (s.length <= max) return s
        val cut = if (s[max - 2].isHighSurrogate()) max - 2 else max - 1
        return s.take(cut).trimEnd() + "…"
    }

    /** Runs when any app is installed: warns on this phone and texts the caretaker. */
    fun installed(c: Context, pkg: String) {
        val app = app(c, pkg, Store(c)) ?: return
        val risky = app.verdict.level != Level.OK
        val remove = android.app.PendingIntent.getActivity(c, pkg.hashCode(), uninstall(pkg),
            android.app.PendingIntent.FLAG_IMMUTABLE or android.app.PendingIntent.FLAG_UPDATE_CURRENT)
        AdBlockService.post(c, pkg.hashCode(), androidx.core.app.NotificationCompat.Builder(c, "alerts").setSmallIcon(R.drawable.ic_shield)
            .setContentTitle(if (risky) c.tr(R.string.n_careful, app.name) else c.tr(R.string.n_new, app.name))
            .setContentText(c.tr(R.string.n_remove_q))
            .setPriority(androidx.core.app.NotificationCompat.PRIORITY_HIGH).setAutoCancel(true)
            .setContentIntent(AdBlockService.open(c)).addAction(0, c.tr(R.string.remove), remove))
        Alerts.send(c, Alerts.Kind.INSTALL, pkg, c.tr(R.string.m_new, app.name) + " " +
            if (risky) c.tr(R.string.m_signs, app.verdict.reasons.joinToString { c.tr(it) }) else c.tr(R.string.m_no_signs))
    }

    /**
     * Reports an app the install listener just heard about, even one removed and installed again,
     * and remembers it so the hourly check does not report it a second time.
     */
    @Synchronized fun justInstalled(c: Context, pkg: String) {
        val p = c.getSharedPreferences("watch", Context.MODE_PRIVATE)
        p.getStringSet("apps", null)?.let { p.edit().putStringSet("apps", it + pkg).commit() }
        installed(c, pkg)
    }

    /** Reports each app installed since the last look, once: the hourly check, for installs the listener missed. */
    @Synchronized fun catchUp(c: Context) {
        val p = c.getSharedPreferences("watch", Context.MODE_PRIVATE)
        val now = c.packageManager.getInstalledPackages(0).filterNot { skip(c, it) }.map { it.packageName }.toSet()
        val known = p.getStringSet("apps", null)
        p.edit().putStringSet("apps", now).commit()
        newApps(now, known).forEach { installed(c, it) }
    }

    /** Pure rule. The very first look only learns what is there. */
    fun newApps(now: Set<String>, known: Set<String>?): Set<String> = if (known == null) emptySet() else now - known

    fun installReceiver(bg: java.util.concurrent.Executor) = object : android.content.BroadcastReceiver() {
        override fun onReceive(c: Context, i: Intent) {
            if (i.getBooleanExtra(Intent.EXTRA_REPLACING, false)) return
            val app = c.applicationContext
            i.data?.schemeSpecificPart?.let { pkg -> bg.execute { runCatching { justInstalled(app, pkg) }.onFailure { android.util.Log.w("QuietPhone", "Install alert failed", it) } } }
        }
    }
    val installFilter get() = android.content.IntentFilter(Intent.ACTION_PACKAGE_ADDED).apply { addDataScheme("package") }

    fun app(c: Context, pkg: String, store: Store): PhoneApp? = runCatching {
        val info = c.packageManager.getPackageInfo(pkg, PackageManager.GET_PERMISSIONS)
        if (skip(c, info)) null else describe(c, info, store)
    }.getOrNull()

    /** Every app the person installed, riskiest first. Apps that came with the phone are left out. */
    fun scan(c: Context, store: Store): List<PhoneApp> =
        c.packageManager.getInstalledPackages(PackageManager.GET_PERMISSIONS)
            .filterNot { skip(c, it) }.map { describe(c, it, store) }
            .sortedWith(compareBy({ it.verdict.level }, { it.name.lowercase() }))

    private fun skip(c: Context, i: PackageInfo): Boolean {
        val flags = i.applicationInfo?.flags ?: return true
        return i.packageName == c.packageName || flags and ApplicationInfo.FLAG_SYSTEM != 0
    }

    private fun describe(c: Context, i: PackageInfo, store: Store): PhoneApp {
        val pm = c.packageManager
        val pkg = i.packageName
        val asks = i.requestedPermissions?.toSet().orEmpty()
        val name = i.applicationInfo?.loadLabel(pm)?.toString()?.let { clean(it) }?.ifEmpty { pkg } ?: pkg
        if (pkg in store.trusted) return PhoneApp(pkg, name, Verdict(Level.OK, listOf(R.string.r_trusted)))
        @Suppress("DEPRECATION")
        val installer = runCatching {
            if (Build.VERSION.SDK_INT >= 30) pm.getInstallSourceInfo(pkg).installingPackageName else pm.getInstallerPackageName(pkg)
        }.getOrNull()
        val access = c.getSystemService(AccessibilityManager::class.java)
            .getEnabledAccessibilityServiceList(AccessibilityServiceInfo.FEEDBACK_ALL_MASK)
            .any { it.resolveInfo?.serviceInfo?.packageName == pkg }
        val admin = c.getSystemService(DevicePolicyManager::class.java).activeAdmins.orEmpty().any { it.packageName == pkg }
        return PhoneApp(pkg, name, Risk.judge(AppFacts(
            pkg, name, installer in STORES, pm.getLaunchIntentForPackage(pkg) != null,
            "android.permission.SYSTEM_ALERT_WINDOW" in asks, access, admin,
            home(c)?.first == pkg, pkg in launchers(c),
            "android.permission.REQUEST_INSTALL_PACKAGES" in asks,
            "android.permission.USE_FULL_SCREEN_INTENT" in asks,
            ((System.currentTimeMillis() - i.firstInstallTime) / 86_400_000L).toInt(),
        )))
    }

    fun canSeeUsage(c: Context): Boolean {
        val ops = c.getSystemService(AppOpsManager::class.java)
        @Suppress("DEPRECATION")
        return ops.checkOpNoThrow(AppOpsManager.OPSTR_GET_USAGE_STATS, Process.myUid(), c.packageName) == AppOpsManager.MODE_ALLOWED
    }

    /** Apps that filled the screen in the last 15 minutes, newest first: the one behind a pop-up is usually near the top. */
    fun recentlyShown(c: Context, store: Store): List<PhoneApp> {
        val now = System.currentTimeMillis()
        val ev = c.getSystemService(UsageStatsManager::class.java).queryEvents(now - 15 * 60_000, now)
        val last = HashMap<String, Long>()
        val e = UsageEvents.Event()
        while (ev.hasNextEvent()) {
            ev.getNextEvent(e)
            @Suppress("DEPRECATION")
            if (e.eventType == UsageEvents.Event.MOVE_TO_FOREGROUND) last[e.packageName] = e.timeStamp
        }
        return last.entries.sortedByDescending { it.value }.mapNotNull { (p, t) -> app(c, p, store)?.copy(lastShown = t) }
    }

    /** A fixed Private DNS server in Android settings would skip our blocking. */
    fun privateDnsConflict(c: Context): Boolean {
        if (Build.VERSION.SDK_INT < 28) return false
        val cm = c.getSystemService(ConnectivityManager::class.java)
        @Suppress("DEPRECATION")
        return cm.allNetworks.any { cm.getLinkProperties(it)?.privateDnsServerName != null }
    }

    // ---- Optional strong lock. Only works after the one-time computer setup in README. ----
    private val RULES = listOf(UserManager.DISALLOW_INSTALL_APPS, UserManager.DISALLOW_INSTALL_UNKNOWN_SOURCES)
    private fun dpm(c: Context) = c.getSystemService(DevicePolicyManager::class.java)
    private fun admin(c: Context) = ComponentName(c, AdminReceiver::class.java)
    fun canLock(c: Context) = dpm(c).isDeviceOwnerApp(c.packageName)
    fun isLocked(c: Context) = canLock(c) && c.getSystemService(UserManager::class.java).hasUserRestriction(UserManager.DISALLOW_INSTALL_APPS)
    fun setLocked(c: Context, on: Boolean) {
        RULES.forEach { if (on) dpm(c).addUserRestriction(admin(c), it) else dpm(c).clearUserRestriction(admin(c), it) }
        runCatching { dpm(c).setAlwaysOnVpnPackage(admin(c), if (on) c.packageName else null, false) }
    }
    @Suppress("DEPRECATION")
    fun giveUpLock(c: Context) { setLocked(c, false); dpm(c).clearDeviceOwnerApp(c.packageName) }
}
