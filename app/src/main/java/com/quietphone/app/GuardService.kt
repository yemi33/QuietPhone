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
    private val covers = mutableListOf<Pair<View, Rect>>()
    private val installs by lazy { Phone.installReceiver(bg) }
    private val retryTask: Runnable = object : Runnable {
        override fun run() { bg.execute { runCatching { Alerts.retry(this@GuardService) } }; watch(); keepBlocking(); main.postDelayed(this, 600_000) }
    }
    private fun tell(kind: Alerts.Kind, about: String, message: String) { bg.execute { runCatching { Alerts.send(this, kind, about, message) } } }
    @Volatile private var shield: View? = null
    private var shieldFor = ""
    @Volatile private var pkg = ""
    private var cls = ""
    private var title: String? = null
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
    /** Checks settings soon, at most once every 3 seconds. A change inside those 3 seconds is checked when they end, never skipped. */
    private fun watch() {
        if (main.hasMessages(WATCH)) return
        val wait = (3000 - (SystemClock.uptimeMillis() - lastWatch)).coerceIn(400, 3000)
        main.sendMessageDelayed(android.os.Message.obtain(main, watchTask).apply { what = WATCH }, wait)
    }
    private fun homeTaken(app: String) = showShield(HOME, tr(R.string.g_home_changed), tr(R.string.g_home_changed_body, Phone.label(this, app)), tr(R.string.home_fix)) {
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
            watch()
            val c = e.className?.toString().orEmpty()
            // Keyboards and the notification shade also send this event. They are not a new app screen.
            if (p == "com.android.systemui" || isKeyboard(p)) return
            // A window floating over another app is not a new screen. scan() covers it without hiding the app below.
            val floats = runCatching { windows }.getOrNull().orEmpty().any { it.id == e.windowId && it.type != AccessibilityWindowInfo.TYPE_APPLICATION }
            val sameScreen = p == pkg && (c.startsWith("android.") || c.startsWith("androidx."))
            if (!floats) {
                if (!sameScreen) { pkg = p; cls = c }
                title = runCatching { windows.firstOrNull { it.id == e.windowId }?.title?.toString() }.getOrNull()
                    ?: e.text.joinToString(" ").ifBlank { null }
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
        if (shield != null && shieldFor != here && shieldFor !in STICKY) hideShield()
        val home = Phone.home(this)
        val now = SystemClock.uptimeMillis()
        val invited = ScreenRules.invited(now - lastTapAt, lastTapIn, home?.first, pkg)
        val act = ScreenRules.decide(ScreenRules.Seen(pkg, cls, title, store.settingsLocked(), System.currentTimeMillis() < Phone.removingUntil,
            pkg in neverTouch, store.installsLocked(), store.coverAds, pkg in store.trusted, home?.second, invited, welcome == pkg,
            askingVpn = System.currentTimeMillis() < Phone.askingVpnUntil))
        android.util.Log.d("QuietPhone", "Screen $here \"${title.orEmpty()}\": $act")
        when (act) {
            ScreenRules.Act.BLOCK_SETTINGS -> {
                showShield(SETTINGS, tr(R.string.g_settings), tr(R.string.g_settings_body), tr(R.string.ok)) { performGlobalAction(GLOBAL_ACTION_HOME); hideShield() }
                performGlobalAction(GLOBAL_ACTION_BACK)
                tell(Alerts.Kind.SETTINGS, "screen", tr(R.string.m_settings))
                return
            }
            ScreenRules.Act.SYSTEM -> { clearCovers(); return }
            ScreenRules.Act.BLOCK_INSTALL -> {
                tell(Alerts.Kind.INSTALL_TRY, pkg, tr(R.string.m_try, Phone.label(this, pkg)))
                performGlobalAction(GLOBAL_ACTION_HOME)
                showShield(INSTALL, tr(R.string.g_locked), tr(R.string.g_locked_body), tr(R.string.ok)) { hideShield() }
                return
            }
            else -> {}
        }
        if (AdRules.isBilling(cls) || AdRules.isPayApp(pkg))
            tell(Alerts.Kind.PAYMENT, pkg, if (AdRules.isPayApp(pkg)) tr(R.string.m_payapp, Phone.label(this, pkg)) else tr(R.string.m_buy, Phone.label(this, pkg)))
        when (act) {
            ScreenRules.Act.CLOSE_AD -> {
                tell(Alerts.Kind.AD, pkg, tr(R.string.m_ad, Phone.label(this, pkg)))
                showShield(here, tr(R.string.g_ad), tr(R.string.g_ad_body), tr(R.string.g_close)) { closeAd(here) }
            }
            ScreenRules.Act.KEEP -> welcome = pkg
            ScreenRules.Act.CHECK_APP -> { welcome = ""; checkBadApp(pkg) }
            else -> {}
        }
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
            ?: runCatching { windows }.getOrNull().orEmpty().firstOrNull { it.type == AccessibilityWindowInfo.TYPE_APPLICATION && it.isFocused }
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
        // Settings may load a page into a generic screen and name it a moment later.
        val t = win?.title?.toString()
        if (p != null && p == pkg && t != null && t != title && AdRules.isPowerTitle(p, cls, t)) main.post { if (p == pkg) { title = t; onScreen() } }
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
    private fun underCap(boxes: List<Rect>, s: Rect) = ScreenRules.underCap(boxes, s.width().toLong() * s.height()) { it.width().toLong() * it.height() }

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
                val v = android.widget.FrameLayout(this).apply {
                    setBackgroundColor(Color.rgb(240, 238, 230))
                    setOnClickListener { } // swallow the tap
                    addView(TextView(this@GuardService).apply {
                        text = this@GuardService.tr(R.string.g_cover); textSize = 15f; setTextColor(Color.rgb(94, 93, 89))
                        setCompoundDrawablesRelativeWithIntrinsicBounds(R.drawable.ic_shield_small, 0, 0, 0); compoundDrawablePadding = dp(8)
                        gravity = Gravity.CENTER_VERTICAL
                    }, android.widget.FrameLayout.LayoutParams(-2, -2, Gravity.CENTER))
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

    private fun round(color: Int, radius: Int, stroke: Int? = null) = android.graphics.drawable.GradientDrawable().apply {
        setColor(color); cornerRadius = dp(radius).toFloat(); if (stroke != null) setStroke(dp(1), stroke)
    }

    private fun showShield(key: String, title: String, text: String, button: String?, action: () -> Unit) {
        if (shield != null && shieldFor == key) return
        hideShield(); clearCovers()
        val pad = dp(24)
        val ink = Color.rgb(20, 20, 19); val muted = Color.rgb(94, 93, 89)
        val page = android.widget.FrameLayout(this).apply { setBackgroundColor(Color.rgb(250, 249, 245)); setOnClickListener { } }
        val card = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL; gravity = Gravity.CENTER_HORIZONTAL
            setPadding(pad, dp(32), pad, pad); background = round(Color.WHITE, 32, Color.rgb(232, 230, 220))
        }
        val badge = android.widget.FrameLayout(this).apply { background = round(Color.rgb(233, 237, 226), 44) }
        badge.addView(android.widget.ImageView(this).apply { setImageResource(R.drawable.ic_shield) },
            android.widget.FrameLayout.LayoutParams(dp(48), dp(48), Gravity.CENTER))
        card.addView(badge, LinearLayout.LayoutParams(dp(88), dp(88)).apply { bottomMargin = dp(20) })
        fun label(t: String, size: Float, color: Int, serif: Boolean = false) = TextView(this).apply {
            this.text = t; textSize = size; gravity = Gravity.CENTER; setTextColor(color); setLineSpacing(0f, 1.15f)
            if (serif) typeface = android.graphics.Typeface.SERIF
        }
        card.addView(label(title, 30f, ink, serif = true), LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = dp(12) })
        if (text.isNotEmpty()) card.addView(label(text, 20f, muted), LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = dp(28) })
        if (button != null) card.addView(Button(this).apply {
            this.text = button; textSize = 21f; isAllCaps = false; setTextColor(Color.WHITE); stateListAnimator = null
            background = round(Color.rgb(86, 107, 67), 20); minHeight = dp(68)
            setOnClickListener { action() }
        }, LinearLayout.LayoutParams(-1, -2))
        page.addView(card, android.widget.FrameLayout.LayoutParams(-1, -2, Gravity.CENTER).apply { leftMargin = dp(20); rightMargin = dp(20) })
        val box = page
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

    private companion object {
        const val INSTALL = "install"; const val SETTINGS = "settings"; const val HOME = "home"; const val WATCH = 7
        /** These stay up when the screen changes underneath, until he presses the button. */
        val STICKY = setOf(INSTALL, SETTINGS, HOME)
    }
}
