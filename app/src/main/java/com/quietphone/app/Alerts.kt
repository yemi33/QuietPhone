package com.quietphone.app

import android.Manifest
import android.app.Activity
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.telephony.SmsManager
import androidx.core.app.NotificationCompat
import androidx.core.content.ContextCompat
import androidx.core.content.edit
import java.text.DateFormat
import java.util.Date

/** Texts the caretaker. Repeats are limited so one bad day doesn't send a hundred texts. */
object Alerts {
    enum class Kind(val quietMinutes: Int) { INSTALL(10), INSTALL_TRY(30), AD(120), UNSAFE_APP(120), PAYMENT(10), HOME(10), SETTINGS(10), PROTECTION(30), TEST(0) }
    const val MAX_PER_DAY = 20

    private fun prefs(c: Context) = c.getSharedPreferences("alerts", Context.MODE_PRIVATE)
    fun canText(c: Context) = Store(c).phone.isNotBlank() &&
        ContextCompat.checkSelfPermission(c, Manifest.permission.SEND_SMS) == PackageManager.PERMISSION_GRANTED

    /** Pure rule, so it can be tested. */
    fun shouldSend(last: Long, now: Long, kind: Kind, sentToday: Int) =
        now - last >= kind.quietMinutes * 60_000L && (sentToday < MAX_PER_DAY || kind == Kind.TEST)

    @Synchronized fun send(ctx: Context, kind: Kind, about: String, message: String) {
        val c = ctx.applicationContext
        if (!Store(c).alertsOn && kind != Kind.TEST) return
        val p = prefs(c)
        val now = System.currentTimeMillis()
        val key = "last:$kind:$about"
        val day = "count:" + now / 86_400_000L
        if (!shouldSend(p.getLong(key, 0), now, kind, p.getInt(day, 0))) return
        p.edit { putLong(key, now); putInt(day, p.getInt(day, 0) + 1) }
        val id = now.toString()
        val line = DateFormat.getDateTimeInstance(DateFormat.SHORT, DateFormat.SHORT).format(Date(now)) + "  " + message
        p.edit { putString("log", (listOf("$id|NOT SENT|$line") + log(c)).take(30).joinToString("\n")) }
        // The phone's owner can always see that family was told.
        AdBlockService.post(c, 3, NotificationCompat.Builder(c, "alerts").setSmallIcon(R.drawable.ic_shield)
            .setContentTitle(c.tr(R.string.n_telling)).setContentText(message).setAutoCancel(true).setContentIntent(AdBlockService.open(c)))
        if (canText(c)) text(c, id, message)
    }

    /**
     * Cuts a message into single texts: 70 characters for Korean, 160 for plain English.
     * Android's own divideMessage() crashes on long Korean text without READ_PHONE_STATE.
     */
    fun split(m: String): List<String> {
        val max = if (m.all { it.code in 32..126 }) 150 else 65
        val out = mutableListOf<String>()
        var rest = m.trim()
        while (rest.length > max) {
            var cut = rest.lastIndexOf(' ', max).let { if (it < max / 2) max else it }
            if (rest[cut - 1].isHighSurrogate()) cut--
            out += rest.take(cut).trim(); rest = rest.drop(cut).trim()
        }
        if (rest.isNotEmpty()) out += rest
        return out
    }

    private fun text(c: Context, id: String, message: String) = runCatching {
        @Suppress("DEPRECATION")
        val sms = if (Build.VERSION.SDK_INT >= 31) c.getSystemService(SmsManager::class.java) else SmsManager.getDefault()
        prefs(c).edit { remove("bad:$id") }
        val parts = split("QuietPhone: $message")
        parts.forEachIndexed { i, part ->
            val done = PendingIntent.getBroadcast(c, (id + i).hashCode(),
                Intent(c, SmsResult::class.java).putExtra("id", id).putExtra("last", i == parts.lastIndex),
                PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
            sms.sendTextMessage(Store(c).phone, null, part, done, null)
        }
    }.onFailure { android.util.Log.w("QuietPhone", "Text not sent", it) }

    /** Counts as sent only when every part went out. */
    @Synchronized fun mark(c: Context, id: String, ok: Boolean, last: Boolean) {
        if (!ok) prefs(c).edit { putBoolean("bad:$id", true) }
        else if (!last || prefs(c).getBoolean("bad:$id", false)) return
        val lines = log(c).map { if (it.startsWith("$id|")) it.replaceFirst(Regex("\\|[^|]*\\|"), if (ok) "|SENT|" else "|NOT SENT|") else it }
        prefs(c).edit { putString("log", lines.joinToString("\n")) }
    }

    /** Tries again for texts from the last day that did not go out, for example with no signal. */
    @Synchronized fun retry(c: Context) {
        if (!canText(c) || !Store(c).alertsOn) return
        val now = System.currentTimeMillis()
        log(c).map { it.split('|', limit = 3) }.filter { it.size == 3 && it[1] == "NOT SENT" }
            .filter { val age = now - it[0].toLong(); age in 120_000L..86_400_000L }
            .take(3).forEach { text(c, it[0], it[2]) }
    }

    fun log(c: Context): List<String> = prefs(c).getString("log", "")!!.lines().filter { it.isNotBlank() }
}

class SmsResult : BroadcastReceiver() {
    override fun onReceive(c: Context, i: Intent) { i.getStringExtra("id")?.let { Alerts.mark(c, it, resultCode == Activity.RESULT_OK, i.getBooleanExtra("last", true)) } }
}
