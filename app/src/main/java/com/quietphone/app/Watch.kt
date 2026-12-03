package com.quietphone.app

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.provider.Settings
import androidx.core.content.edit

/**
 * Notices when an added app gains power over the phone, and undoes it where Android allows.
 * Undoing needs the one-time computer permission in README. Without it, family is only told.
 * Changes made while family has settings unlocked are accepted. Apps that came with the phone are left alone.
 */
object Watch {
    private const val SERVICES = Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES
    private const val LISTENERS = "enabled_notification_listeners"
    private const val KEYBOARD = Settings.Secure.DEFAULT_INPUT_METHOD

    fun canUndo(c: Context) = c.checkSelfPermission(Manifest.permission.WRITE_SECURE_SETTINGS) == PackageManager.PERMISSION_GRANTED

    /** Pure rule. [known] is what was there at the last accepted check. */
    fun unwanted(now: List<String>, known: Set<String>, added: (String) -> Boolean, bad: (String) -> Boolean) =
        now.filter { val p = it.substringBefore('/'); added(p) && (it !in known || bad(p)) }

    private fun list(c: Context, key: String) =
        runCatching { Settings.Secure.getString(c.contentResolver, key) }.getOrNull().orEmpty().split(':').filter { it.isNotBlank() }

    /** Returns the new home screen app when an added app has just taken over, or null. */
    @Synchronized fun check(c: Context, store: Store): String? {
        val p = c.getSharedPreferences("watch", Context.MODE_PRIVATE)
        val first = !p.getBoolean("ready", false)
        val open = first || !store.settingsLocked()
        val cache = HashMap<String, PhoneApp?>()
        fun app(pkg: String) = cache.getOrPut(pkg) { Phone.app(c, pkg, store) }
        val added = { pkg: String -> pkg !in store.trusted && app(pkg) != null }
        val bad = { pkg: String -> app(pkg)?.verdict?.level == Level.BAD }

        for (key in listOf(SERVICES, LISTENERS)) {
            val now = list(c, key)
            val known = if (open) now.toSet() else p.getStringSet(key, emptySet())!!
            val drop = if (open && !first) emptyList() else unwanted(now, known, added, bad)
            var kept = now
            if (drop.isNotEmpty()) {
                val undone = canUndo(c) && runCatching {
                    kept = now - drop.toSet()
                    Settings.Secure.putString(c.contentResolver, key, kept.joinToString(":"))
                }.getOrDefault(false)
                if (!undone) kept = now
                drop.map { it.substringBefore('/') }.distinct().forEach { tell(c, it, undone) }
            }
            p.edit { putStringSet(key, kept.toSet()) }
        }

        val keyboard = list(c, KEYBOARD).firstOrNull().orEmpty()
        val oldKeyboard = p.getString(KEYBOARD, keyboard)!!
        if (!open && keyboard != oldKeyboard && added(keyboard.substringBefore('/'))) {
            val undone = canUndo(c) && oldKeyboard.isNotBlank() &&
                runCatching { Settings.Secure.putString(c.contentResolver, KEYBOARD, oldKeyboard) }.getOrDefault(false)
            tell(c, keyboard.substringBefore('/'), undone)
            if (!undone) p.edit { putString(KEYBOARD, keyboard) }
        } else p.edit { putString(KEYBOARD, keyboard) }

        val admins = c.getSystemService(android.app.admin.DevicePolicyManager::class.java).activeAdmins.orEmpty().map { it.packageName }.toSet()
        if (!open) (admins - p.getStringSet("admins", emptySet())!!).filter(added).forEach { tell(c, it, false) }
        p.edit { putStringSet("admins", admins) }

        // A null home means Android is still asking which one to use.
        val home = Phone.home(c)?.first
        val oldHome = p.getString("home", null)
        if (home != null) p.edit { putString("home", home) }
        p.edit { putBoolean("ready", true) }
        if (home == null || oldHome == null || home == oldHome) return null
        Alerts.send(c, Alerts.Kind.HOME, home, c.tr(R.string.m_home, Phone.label(c, home)))
        return home.takeIf { !open && added(it) }
    }

    private fun tell(c: Context, pkg: String, undone: Boolean) = Alerts.send(c, Alerts.Kind.SETTINGS, "$pkg:$undone",
        c.tr(if (undone) R.string.m_undone else R.string.m_power, Phone.label(c, pkg)))
}
