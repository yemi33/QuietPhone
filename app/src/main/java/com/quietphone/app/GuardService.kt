package com.quietphone.app

import android.accessibilityservice.AccessibilityService
import android.content.Intent
import android.graphics.Color
import android.graphics.PixelFormat
import android.graphics.Rect
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.provider.Settings
import android.telecom.TelecomManager
import android.view.Gravity
import android.view.View
import android.view.WindowManager
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityNodeInfo
import android.view.accessibility.AccessibilityWindowInfo
import android.widget.Button
import android.widget.LinearLayout
import android.widget.TextView
import java.util.concurrent.Executors

/**
 * Watches for ads and install screens and puts a solid cover on top, so taps never reach them.
 * Nothing on the screen is saved or sent anywhere.
 */
class GuardService : AccessibilityService() {
    private lateinit var store: Store
    private lateinit var wm: WindowManager
    private val main = Handler(Looper.getMainLooper())
    private val eyesThread = android.os.HandlerThread("eyes").apply { start() }
    private val eyes = Handler(eyesThread.looper)
    private var screenWindow = -1
    private var screenAt = 0L
    private val bg = Executors.newSingleThreadExecutor()
    private val covers = mutableListOf<Pair<TextView, Rect>>()
    private val installs by lazy { Phone.installReceiver(bg) }
    private val retryTask: Runnable = object : Runnable {
        override fun run() { bg.execute { runCatching { Alerts.retry(this@GuardService) } }; watch(); keepBlocking(); main.postDelayed(this, 600_000) }
    }
    private fun tell(kind: Alerts.Kind, about: String, message: String) { bg.execute { runCatching { Alerts.send(this, kind, about, message) } } }
    @Volatile private var shield: View? = null
    private var shieldFor = ""
    @Volatile private var pkg = ""
    private var cls = ""
    @Volatile private var lastScan = 0L
    private val verdicts = java.util.concurrent.ConcurrentHashMap<String, Pair<Long, Level?>>() // null level: came with the phone
    private var lastTapAt = 0L
    private var lastTapIn = ""
    private var lastWatch = 0L
    @Volatile private var welcome = ""
    private val settingsWatch by lazy { object : android.database.ContentObserver(main) {
        override fun onChange(self: Boolean) { watch() }
    } }
    private val watchTask = Runnable { lastWatch = SystemClock.uptimeMillis(); bg.execute {
        runCatching { Watch.check(this, store) }.onFailure { android.util.Log.w("QuietPhone", "Settings check failed", it) }
            .getOrNull()?.let { app -> main.post { homeTaken(app) } }
    } }
    private fun watch() { if (!main.hasMessages(WATCH)) main.sendMessageDelayed(android.os.Message.obtain(main, watchTask).apply { what = WATCH }, 400) }
    private fun homeTaken(app: String) = showShield(INSTALL, tr(R.string.g_home_changed), tr(R.string.g_home_changed_body, Phone.label(this, app)), tr(R.string.home_fix)) {
        hideShield(); runCatching { startActivity(Intent(Settings.ACTION_HOME_SETTINGS).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }
    }
    private var neverTouch = emptySet<String>()
    @Volatile private var scanQueued = false
    private val scanTask = Runnable { scanQueued = false; scan() }
    private val settleTask: Runnable = object : Runnable {
        // Keep checking while something is covered, in case the page moves without telling us.
        override fun run() { scan(); if (covers.isNotEmpty()) eyes.postDelayed(this, 1000) }
    }

    /** Turns ad blocking back on if another app or the system stopped it. */
    private fun keepBlocking() {
        if (!store.enabled || Live.running.value) return
        if (android.net.VpnService.prepare(this) == null) runCatching { AdBlockService.start(this) }
        else { AdBlockService.notifyOff(this); tell(Alerts.Kind.PROTECTION, "vpn", tr(R.string.m_vpn_off)) }
    }

    override fun onServiceConnected() {
        store = Store(this)
        wm = getSystemService(WindowManager::class.java)
        Live.guard.value = true
        AdBlockService.channels(this)
        androidx.core.content.ContextCompat.registerReceiver(this, installs, Phone.installFilter, androidx.core.content.ContextCompat.RECEIVER_NOT_EXPORTED)
        main.post(retryTask)
        val dialer = getSystemService(TelecomManager::class.java)?.defaultDialerPackage
        val settings = Intent(Settings.ACTION_SETTINGS).resolveActivity(packageManager)?.packageName
        // Phone calls, settings and system parts must always work.
        neverTouch = setOfNotNull(dialer, settings, packageName, "com.android.systemui", "android",
            "com.android.phone", "com.android.server.telecom", "com.android.emergency", "com.android.incallui")
        contentResolver.registerContentObserver(Settings.Secure.CONTENT_URI, true, settingsWatch)
        bg.execute { runCatching { Phone.catchUp(this) } }
        watch()
    }

    override fun onAccessibilityEvent(e: AccessibilityEvent) {
        val p = e.packageName?.toString() ?: return
        if (p == packageName && e.className?.toString()?.startsWith("com.quietphone") != true) return // our own covers
        if (e.eventType == AccessibilityEvent.TYPE_VIEW_CLICKED) { lastTapAt = SystemClock.uptimeMillis(); lastTapIn = p; return }
        if (e.eventType == AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED) {
            if (SystemClock.uptimeMillis() - lastWatch > 3000) watch()
            val c = e.className?.toString().orEmpty()
            // Keyboards and the notification shade also send this event. They are not a new app screen.
            if (p == "com.android.systemui" || isKeyboard(p)) return
            // A window floating over another app is not a new screen. scan() covers it without hiding the app below.
            val floats = runCatching { windows }.getOrNull().orEmpty().any { it.id == e.windowId && it.type != AccessibilityWindowInfo.TYPE_APPLICATION }
            val sameScreen = p == pkg && (c.startsWith("android.") || c.startsWith("androidx."))
            if (!floats) {
                if (!sameScreen) { pkg = p; cls = c }
                screenWindow = e.windowId; screenAt = e.eventTime
                onScreen()
            }
        }
        val wait = (120 - (SystemClock.uptimeMillis() - lastScan)).coerceAtLeast(0)
        if (!scanQueued) { scanQueued = true; eyes.postDelayed(scanTask, wait) }
        // Positions are wrong while a screen is still sliding in, so look again once it settles.
        eyes.removeCallbacks(settleTask)
        eyes.postDelayed(settleTask, 500)
    }

    private fun isKeyboard(p: String) =
        Settings.Secure.getString(contentResolver, Settings.Secure.DEFAULT_INPUT_METHOD)?.startsWith("$p/") == true

    private fun onScreen() {
        val here = "$pkg/$cls"
        if (shield != null && shieldFor != here && shieldFor != INSTALL) hideShield()
        if (store.settingsLocked() && AdRules.isPowerScreen(pkg, cls) && System.currentTimeMillis() > Phone.removingUntil) {
            showShield(INSTALL, tr(R.string.g_settings), tr(R.string.g_settings_body), tr(R.string.ok)) { performGlobalAction(GLOBAL_ACTION_HOME); hideShield() }
            performGlobalAction(GLOBAL_ACTION_BACK)
            tell(Alerts.Kind.SETTINGS, "screen", tr(R.string.m_settings))
            return
        }
        if (pkg in neverTouch) { clearCovers(); return }
        if (store.installsLocked() && (AdRules.isStore(pkg) ||
                AdRules.isInstaller(pkg) && !AdRules.isUninstall(cls) && System.currentTimeMillis() > Phone.removingUntil)) {
            tell(Alerts.Kind.INSTALL_TRY, pkg, this.tr(R.string.m_try, Phone.label(this, pkg)))
            performGlobalAction(GLOBAL_ACTION_HOME)
            showShield(INSTALL, this.tr(R.string.g_locked), this.tr(R.string.g_locked_body), this.tr(R.string.ok)) { hideShield() }
            return
        }
        if (AdRules.isBilling(cls) || AdRules.isPayApp(pkg))
            tell(Alerts.Kind.PAYMENT, pkg, if (AdRules.isPayApp(pkg)) this.tr(R.string.m_payapp, Phone.label(this, pkg)) else this.tr(R.string.m_buy, Phone.label(this, pkg)))
        if (!store.coverAds) return
        if (AdRules.isAdScreen(cls) && Phone.home(this)?.second != cls && pkg !in store.trusted) {
            tell(Alerts.Kind.AD, pkg, this.tr(R.string.m_ad, Phone.label(this, pkg)))
            showShield(here, this.tr(R.string.g_ad), this.tr(R.string.g_ad_body), this.tr(R.string.g_close)) { closeAd(here) }
            return
        }
        // Opened by a tap on the home screen: keep its content and only cover the ads.
        val invited = SystemClock.uptimeMillis() - lastTapAt < 3000 && (lastTapIn == Phone.home(this)?.first || lastTapIn == pkg)
        if (invited) welcome = pkg
        if (welcome != pkg) { welcome = ""; checkBadApp(pkg) }
    }

    private fun closeAd(here: String) {
        hideShield()
        performGlobalAction(GLOBAL_ACTION_BACK)
        // Some ads ignore Back, so leave for the home screen instead.
        val gone = { "$pkg/$cls" != here }
        showShield(here, this.tr(R.string.g_closing), "", null) {}
        main.postDelayed({ if (!gone()) performGlobalAction(GLOBAL_ACTION_HOME); hideShield() }, 900)
    }

    /** A suspicious app that puts itself on screen is pushed back. One he opened himself keeps its content. */
    private fun checkBadApp(p: String) {
        if (level(p) { if (it == Level.BAD && pkg == p && welcome != p) blockApp(p) } == Level.BAD) blockApp(p)
    }

    /** The app's rating if already known. Otherwise null, and [later] gets it. */
    private fun level(p: String, later: (Level?) -> Unit = {}): Level? {
        verdicts[p]?.let { if (SystemClock.uptimeMillis() - it.first < 60_000) return it.second }
        verdicts[p] = SystemClock.uptimeMillis() to verdicts[p]?.second
        bg.execute {
            val l = Phone.app(this, p, store)?.verdict?.level
            main.post { verdicts[p] = SystemClock.uptimeMillis() to l; later(l) }
        }
        return null
    }

    private fun blockApp(p: String) {
        // Never cover the home screen whole: he must always be able to use the phone.
        if (p in store.trusted || !store.coverAds || Phone.home(this)?.first == p) return
        val front = runCatching { windows }.getOrNull().orEmpty().firstOrNull { it.type == AccessibilityWindowInfo.TYPE_APPLICATION && it.isActive }?.id
        if (front != null && front != screenWindow) return // only floating, or already gone
        tell(Alerts.Kind.UNSAFE_APP, p, this.tr(R.string.m_unsafe, Phone.label(this, p)))
        showShield("$p/$cls", this.tr(R.string.g_unsafe), this.tr(R.string.g_unsafe_body), this.tr(R.string.g_home)) {
            performGlobalAction(GLOBAL_ACTION_HOME); hideShield()
        }
    }

    // ---------- covers for ads inside a page ----------

    /** Reading a slow app can take seconds, so it happens off the main thread. Only drawing covers happens there. */
    private fun put(rects: List<Rect>) { main.post { if (shield != null) clearCovers() else showCovers(rects) } }

    private fun scan() {
        lastScan = SystemClock.uptimeMillis()
        if (shield != null || !store.coverAds && !store.alertsOn) { put(emptyList()); return }
        val win = runCatching { windows }.getOrNull().orEmpty()
            .firstOrNull { it.type == AccessibilityWindowInfo.TYPE_APPLICATION && it.isActive }
            ?: windows.firstOrNull { it.type == AccessibilityWindowInfo.TYPE_APPLICATION && it.isFocused }
        val root = win?.root
        val p = root?.packageName?.toString()
        // Windows that suspicious apps float on top of other apps.
        val floating = if (!store.coverAds) emptyList() else runCatching { windows }.getOrNull().orEmpty()
            .filter { it.type == AccessibilityWindowInfo.TYPE_SYSTEM }
            .mapNotNull { w ->
                val o = w.root?.packageName?.toString() ?: return@mapNotNull null
                if (o in neverTouch || o in store.trusted || isKeyboard(o)) return@mapNotNull null
                val l = level(o) { if (it == Level.BAD) eyes.post(scanTask) }
                if (l == Level.BAD) Rect().also { r -> w.getBoundsInScreen(r) } else null
            }
        if (root == null || p == null || p in neverTouch) { put(floating); return }
        val home = Phone.home(this)?.first
        if (p == home && level(p) { if (it != null) eyes.post(scanTask) } == null) { put(floating); return }
        if (p == pkg && welcome != p && store.coverAds) main.post { if (p == pkg) checkBadApp(p) }
        val cover = store.coverAds && p !in store.trusted
        val labels = mutableListOf<String>()
        val screen = Rect().also { win.getBoundsInScreen(it) }
        val found = mutableListOf<Rect>()
        var budget = 1500
        fun visit(n: AccessibilityNodeInfo, depth: Int) {
            if (budget-- <= 0 || depth > 50 || found.size >= 8 || !n.isVisibleToUser) return
            val r = Rect().also { n.getBoundsInScreen(it) }
            if (!r.intersect(screen)) return
            // Field names only, for spotting payment forms. What is typed is never read.
            (n.hintText ?: if (n.isEditable || n.isPassword) n.contentDescription else n.text)?.let { if (it.length < 60) labels += it.toString() }
            if (n.isEditable) n.viewIdResourceName?.let { labels += it }
            if (cover && !n.isEditable && !n.isPassword) {
                val box = when {
                    AdRules.isAdId(n.viewIdResourceName) && fits(r, screen) -> r
                    AdRules.isAdLabel(n.text?.toString()) || AdRules.isAdLabel(n.contentDescription?.toString()) -> around(n, r, screen)
                    else -> null
                }
                if (box != null) { found += box; return }
            }
            for (i in 0 until n.childCount) n.getChild(i)?.let { visit(it, depth + 1) }
        }
        visit(root, 0)
        if (AdRules.isCardForm(labels)) tell(Alerts.Kind.PAYMENT, p, this.tr(R.string.m_card, Phone.label(this, p)))
        var boxes = found.filter { a -> found.none { it !== a && it.contains(a) && it != a } }.distinct()
        if (p == home) boxes = underCap(boxes, screen)
        put((boxes + floating).distinct())
    }

    /** On a home screen, cover the smaller ads first and never more than 40% in total. */
    private fun underCap(boxes: List<Rect>, s: Rect): List<Rect> {
        var left = s.width().toLong() * s.height() * 4 / 10
        return boxes.sortedBy { it.width().toLong() * it.height() }.filter { val a = it.width().toLong() * it.height(); if (a <= left) { left -= a; true } else false }
    }

    private fun dp(v: Int) = (v * resources.displayMetrics.density).toInt()
    private fun fits(r: Rect, s: Rect) = r.width() >= dp(40) && r.height() >= dp(24) &&
        r.width().toLong() * r.height() <= s.width().toLong() * s.height() * 6 / 10

    /** An "Ad" label is tiny. Grow to the box that holds the whole ad, but never most of the page. */
    private fun around(n: AccessibilityNodeInfo, start: Rect, s: Rect): Rect? {
        var best: Rect? = if (fits(start, s)) start else null
        var node: AccessibilityNodeInfo? = n.parent
        repeat(4) {
            val cur = node ?: return best
            val r = Rect().also { cur.getBoundsInScreen(it) }
            if (!r.intersect(s) || !fits(r, s) || cur.isScrollable) return best
            best = r
            if (r.height() >= dp(90)) return best
            node = cur.parent
        }
        return best
    }

    private fun showCovers(rects: List<Rect>) {
        if (covers.map { it.second } == rects) return
        while (covers.size > rects.size) remove(covers.removeAt(covers.lastIndex).first)
        rects.forEachIndexed { i, r ->
            if (i < covers.size) {
                val v = covers[i].first
                runCatching { wm.updateViewLayout(v, params(r)) }
                covers[i] = v to r
            } else {
                val v = TextView(this).apply {
                    text = this@GuardService.tr(R.string.g_cover); textSize = 16f; gravity = Gravity.CENTER
                    setTextColor(Color.DKGRAY); setBackgroundColor(Color.rgb(232, 230, 220))
                    setOnClickListener { } // swallow the tap
                }
                if (runCatching { wm.addView(v, params(r)) }.isSuccess) covers += v to r
            }
        }
    }

    private fun clearCovers() { covers.forEach { remove(it.first) }; covers.clear() }
    private fun remove(v: View) { runCatching { wm.removeViewImmediate(v) } }

    private fun params(r: Rect?) = WindowManager.LayoutParams(
        r?.width() ?: WindowManager.LayoutParams.MATCH_PARENT, r?.height() ?: WindowManager.LayoutParams.MATCH_PARENT,
        WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
        WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN or
            WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS or
            (if (r != null) WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL else 0),
        PixelFormat.OPAQUE,
    ).apply {
        gravity = Gravity.TOP or Gravity.START
        if (r != null) { x = r.left; y = r.top }
        if (Build.VERSION.SDK_INT >= 30) {
            fitInsetsTypes = 0
            layoutInDisplayCutoutMode = WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_ALWAYS
        }
    }

    // ---------- full-screen cover ----------

    private fun showShield(key: String, title: String, text: String, button: String?, action: () -> Unit) {
        if (shield != null && shieldFor == key) return
        hideShield(); clearCovers()
        val pad = dp(28)
        val box = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL; gravity = Gravity.CENTER
            setPadding(pad, pad, pad, pad); setBackgroundColor(Color.rgb(250, 249, 245))
            setOnClickListener { }
        }
        fun label(t: String, size: Float) = TextView(this).apply {
            this.text = t; textSize = size; gravity = Gravity.CENTER; setTextColor(Color.rgb(20, 20, 19)); setPadding(0, 0, 0, pad)
        }
        box.addView(label(title, 34f).apply { typeface = android.graphics.Typeface.SERIF }); box.addView(label(text, 22f))
        if (button != null) box.addView(Button(this).apply {
            this.text = button; textSize = 24f; isAllCaps = false; setTextColor(Color.WHITE)
            background = android.graphics.drawable.GradientDrawable().apply { setColor(Color.rgb(86, 107, 67)); cornerRadius = dp(22).toFloat() }; minHeight = dp(80)
            setOnClickListener { action() }
        }, LinearLayout.LayoutParams(-1, -2))
        if (runCatching { wm.addView(box, params(null)) }.isSuccess) {
            shield = box; shieldFor = key
            android.util.Log.d("QuietPhone", "Covered ${SystemClock.uptimeMillis() - screenAt} ms after the screen changed")
        }
    }

    private fun hideShield() { shield?.let { remove(it) }; shield = null; shieldFor = "" }

    override fun onInterrupt() {}
    override fun onUnbind(intent: Intent?): Boolean {
        Live.guard.value = false
        val c = applicationContext
        // Tells family it was turned off. It does not turn itself back on: that stays the owner's choice.
        Thread { runCatching { Thread.sleep(1500); if (!Phone.guardOn(c)) Alerts.send(c, Alerts.Kind.PROTECTION, "guard", c.tr(R.string.m_guard_off)) } }.start()
        hideShield(); clearCovers(); return super.onUnbind(intent) }
    override fun onDestroy() { runCatching { unregisterReceiver(installs) }; contentResolver.unregisterContentObserver(settingsWatch); Live.guard.value = false; eyes.removeCallbacksAndMessages(null); eyesThread.quitSafely(); main.removeCallbacksAndMessages(null); bg.shutdownNow(); super.onDestroy() }

    private companion object { const val INSTALL = "install"; const val WATCH = 7 }
}
