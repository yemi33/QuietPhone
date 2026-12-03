package com.quietphone.app

import android.content.Context
import androidx.core.content.edit
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.update
import java.io.File
import java.time.LocalDate

/** Live state shared by the service and the screens. */
object Live {
    /** True only while the screen guard is really connected, not just switched on in settings. */
    val guard = MutableStateFlow(false)
    val running = MutableStateFlow(false)
    val recentBlocked = MutableStateFlow<List<String>>(emptyList())
    val blockedToday = MutableStateFlow(0)
    private var day = LocalDate.now()

    /** Picks up today's count after the app restarts. */
    @Synchronized fun restore(s: Store) { if (s.countDay == LocalDate.now().toString()) blockedToday.value = maxOf(blockedToday.value, s.count) }

    @Synchronized fun blocked(host: String, s: Store) {
        val now = LocalDate.now()
        if (now != day) { day = now; blockedToday.value = 0 }
        blockedToday.update { it + 1 }
        s.countDay = now.toString(); s.count = blockedToday.value
        recentBlocked.update { (listOf(host) + (it - host)).take(40) }
    }
}

class Store(private val c: Context) {
    private val p = c.getSharedPreferences("quiet", Context.MODE_PRIVATE)
    var pin: String? get() = p.getString("pin", null); set(v) = p.edit { putString("pin", v) }
    var phone: String get() = p.getString("phone", "")!!; set(v) = p.edit { putString("phone", v) }
    var enabled: Boolean get() = p.getBoolean("enabled", false); set(v) = p.edit { putBoolean("enabled", v) }
    var pausedUntil: Long get() = p.getLong("paused", 0); set(v) = p.edit { putLong("paused", v) }
    var listUpdated: Long get() = p.getLong("listUpdated", 0); set(v) = p.edit { putLong("listUpdated", v) }
    var listSize: Int get() = p.getInt("listSize", 0); set(v) = p.edit { putInt("listSize", v) }
    var fails: Int get() = p.getInt("fails", 0); set(v) = p.edit { putInt("fails", v) }
    var lockedUntil: Long get() = p.getLong("lockedUntil", 0); set(v) = p.edit { putLong("lockedUntil", v) }
    var allowed: Set<String> get() = p.getStringSet("allowed", emptySet())!!.toSet(); set(v) = p.edit { putStringSet("allowed", v) }
    var trusted: Set<String> get() = p.getStringSet("trusted", emptySet())!!.toSet(); set(v) = p.edit { putStringSet("trusted", v) }

    var alertsOn: Boolean get() = p.getBoolean("alerts", true); set(v) = p.edit { putBoolean("alerts", v) }
    var lockSettings: Boolean get() = p.getBoolean("lockSettings", true); set(v) = p.edit { putBoolean("lockSettings", v) }
    var settingsOpenUntil: Long get() = p.getLong("settingsOpen", 0); set(v) = p.edit { putLong("settingsOpen", v) }
    fun settingsLocked() = lockSettings && System.currentTimeMillis() > settingsOpenUntil
    var countDay: String get() = p.getString("countDay", "")!!; set(v) = p.edit { putString("countDay", v) }
    var count: Int get() = p.getInt("count", 0); set(v) = p.edit { putInt("count", v) }
    var coverAds: Boolean get() = p.getBoolean("cover", true); set(v) = p.edit { putBoolean("cover", v) }
    var lockInstalls: Boolean get() = p.getBoolean("lockInstalls", true); set(v) = p.edit { putBoolean("lockInstalls", v) }
    var installsOpenUntil: Long get() = p.getLong("installsOpen", 0); set(v) = p.edit { putLong("installsOpen", v) }
    fun installsLocked() = lockInstalls && System.currentTimeMillis() > installsOpenUntil

    /** Five wrong tries locks the PIN screen for five minutes. */
    fun checkPin(entry: String): Boolean {
        if (System.currentTimeMillis() < lockedUntil) return false
        val ok = pin?.let { Pin.matches(entry, it) } == true
        if (ok) fails = 0 else if (++fails >= 5) { fails = 0; lockedUntil = System.currentTimeMillis() + 300_000 }
        return ok
    }

    val listFile get() = File(c.filesDir, "hosts.txt")
    fun loadBlockList(): BlockList {
        val set = c.assets.open("starter_hosts.txt").bufferedReader().useLines { BlockList.parse(it) }
        if (listFile.exists()) runCatching { listFile.useLines { set.addAll(BlockList.parse(it)) } }
        set += "use-application-dns.net" // asks Firefox to use the phone's normal DNS
        listSize = set.size
        return BlockList(set, allowed)
    }
}
