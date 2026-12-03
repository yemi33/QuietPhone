package com.quietphone.app

import android.app.NotificationManager
import android.app.PendingIntent
import android.content.*
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.net.VpnService
import android.os.ParcelFileDescriptor
import android.system.OsConstants
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationChannelCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat
import java.io.FileInputStream
import java.io.FileOutputStream
import java.net.*
import java.util.concurrent.*

/**
 * A VPN that stays on the phone. Only DNS lookups pass through it (not web pages, calls or messages),
 * and lookups for known ad domains get "no such domain".
 */
class AdBlockService : VpnService() {
    private lateinit var store: Store
    @Volatile private var list = BlockList(emptySet(), emptySet())
    private var tun: ParcelFileDescriptor? = null
    private val workers = ThreadPoolExecutor(8, 8, 30, TimeUnit.SECONDS, ArrayBlockingQueue(256), ThreadPoolExecutor.DiscardPolicy())
    private val upkeep = Executors.newSingleThreadScheduledExecutor()

    private val installs by lazy { Phone.installReceiver(upkeep) }

    override fun onCreate() {
        super.onCreate()
        store = Store(this)
        Live.restore(store)
        channels(this)
        ContextCompat.registerReceiver(this, installs, Phone.installFilter, ContextCompat.RECEIVER_NOT_EXPORTED)
        upkeep.scheduleWithFixedDelay({
            runCatching { Phone.catchUp(this) }
            // Switched on in settings but not connected, which can happen after an app update.
            if (Phone.guardOn(this) && !Live.guard.value) runCatching { Alerts.send(this, Alerts.Kind.PROTECTION, "guard", this.tr(R.string.m_guard_dead)) }
            runCatching {
                if (System.currentTimeMillis() - store.listUpdated > 3 * 86_400_000L) {
                    ListUpdater.update(store); list = store.loadBlockList()
                }
            }
        }, 20, 3600, TimeUnit.SECONDS)
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        // Must come first: Android kills the app if a foreground service is slow to announce itself.
        startForeground(1, NotificationCompat.Builder(this, "on").setSmallIcon(R.drawable.ic_shield)
            .setContentTitle(tr(R.string.n_on)).setOngoing(true).setContentIntent(open(this)).build())
        when (intent?.action) {
            STOP -> { store.enabled = false; shutDown(); return START_NOT_STICKY }
            RELOAD -> { upkeep.execute { list = store.loadBlockList() }; if (tun != null) return START_STICKY }
        }
        if (tun == null) {
            if (prepare(this) != null || !connect()) {
                notifyOff(this); shutDown(); return START_NOT_STICKY
            }
            store.enabled = true
        }
        return START_STICKY
    }

    private fun connect(): Boolean {
        val fd = runCatching {
            Builder().setSession("QuietPhone").addAddress("10.111.222.1", 32)
                .addDnsServer(DNS).addRoute(DNS, 32)
                .allowFamily(OsConstants.AF_INET6) // leave IPv6 traffic alone
                .addDisallowedApplication(packageName)
                .setMtu(4096).setBlocking(true)
                .apply { if (android.os.Build.VERSION.SDK_INT >= 29) setMetered(false) }
                .establish()
        }.getOrNull() ?: return false
        tun = fd
        Live.running.value = true
        NotificationManagerCompat.from(this).cancel(2)
        Thread({ readLoop(fd) }, "dns").start()
        return true
    }

    private fun readLoop(fd: ParcelFileDescriptor) {
        list = store.loadBlockList()
        val input = FileInputStream(fd.fileDescriptor)
        val out = FileOutputStream(fd.fileDescriptor)
        val buf = ByteArray(4096)
        try {
            while (true) {
                val n = input.read(buf)
                if (n < 0) break
                val q = DnsPacket.parse(buf, n) ?: continue
                workers.execute {
                    runCatching {
                        val paused = System.currentTimeMillis() < store.pausedUntil
                        val answer = if (!paused && list.isBlocked(q.host)) { Live.blocked(q.host, store); DnsPacket.refusal(q) }
                            else forward(q.dns) ?: DnsPacket.refusal(q, 2)
                        val packet = DnsPacket.wrap(q, answer)
                        synchronized(out) { out.write(packet) }
                    }
                }
            }
        } catch (_: Exception) { /* closed */ }
    }

    /** Cloudflare's malware-blocking DNS first, then the Wi-Fi or carrier's own DNS. */
    private fun forward(q: ByteArray): ByteArray? {
        ask(q, InetAddress.getByAddress(byteArrayOf(1, 1, 1, 2)))?.let { return it }
        return networkDns().take(2).firstNotNullOfOrNull { ask(q, it) }
    }

    private fun ask(q: ByteArray, server: InetAddress): ByteArray? = runCatching {
        DatagramSocket().use { s ->
            check(protect(s))
            s.soTimeout = 2000
            s.connect(InetSocketAddress(server, 53)) // only accept answers from this server
            s.send(DatagramPacket(q, q.size))
            val r = DatagramPacket(ByteArray(4000), 4000)
            do s.receive(r) while (r.length < 12 || r.data[0] != q[0] || r.data[1] != q[1])
            r.data.copyOf(r.length)
        }
    }.getOrNull()

    private fun networkDns(): List<InetAddress> {
        val cm = getSystemService(ConnectivityManager::class.java)
        @Suppress("DEPRECATION")
        return cm.allNetworks.filter { n ->
            cm.getNetworkCapabilities(n)?.let {
                it.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET) && it.hasCapability(NetworkCapabilities.NET_CAPABILITY_NOT_VPN)
            } == true
        }.flatMap { cm.getLinkProperties(it)?.dnsServers.orEmpty() }
    }

    private fun closeTun() { runCatching { tun?.close() }; tun = null; Live.running.value = false }
    private fun shutDown() { closeTun(); stopForeground(STOP_FOREGROUND_REMOVE); stopSelf() }
    override fun onRevoke() { notifyOff(this); upkeep.execute { runCatching { Alerts.send(this, Alerts.Kind.PROTECTION, "vpn", this.tr(R.string.m_vpn_off)) } }; shutDown() }
    override fun onDestroy() {
        runCatching { unregisterReceiver(installs) }
        closeTun(); workers.shutdownNow(); upkeep.shutdown()
        super.onDestroy()
    }

    companion object {
        const val DNS = "10.111.222.2"
        private const val STOP = "stop"
        private const val RELOAD = "reload"
        private fun send(c: Context, action: String?) = ContextCompat.startForegroundService(c, Intent(c, AdBlockService::class.java).setAction(action))
        fun start(c: Context) = send(c, null)
        fun stop(c: Context) = send(c, STOP)
        fun reload(c: Context) { if (Live.running.value) send(c, RELOAD) }

        fun channels(c: Context) {
            val nm = NotificationManagerCompat.from(c)
            nm.createNotificationChannel(NotificationChannelCompat.Builder("on", NotificationManager.IMPORTANCE_LOW).setName(c.tr(R.string.n_on)).build())
            nm.createNotificationChannel(NotificationChannelCompat.Builder("alerts", NotificationManager.IMPORTANCE_HIGH).setName(c.tr(R.string.n_warn)).build())
        }
        fun open(c: Context): PendingIntent = PendingIntent.getActivity(c, 0, Intent(c, MainActivity::class.java), PendingIntent.FLAG_IMMUTABLE)
        fun post(c: Context, id: Int, b: NotificationCompat.Builder) {
            try { NotificationManagerCompat.from(c).notify(id, b.build()) } catch (_: SecurityException) { }
        }
        fun notifyOff(c: Context) {
            channels(c)
            post(c, 2, NotificationCompat.Builder(c, "alerts").setSmallIcon(R.drawable.ic_shield)
                .setContentTitle(c.tr(R.string.n_off)).setContentText(c.tr(R.string.n_off_body))
                .setAutoCancel(true).setContentIntent(open(c)))
        }
    }
}

class BootReceiver : BroadcastReceiver() {
    override fun onReceive(c: Context, i: Intent) {
        if (!Store(c).enabled) return
        if (VpnService.prepare(c) == null) AdBlockService.start(c) else AdBlockService.notifyOff(c)
    }
}
