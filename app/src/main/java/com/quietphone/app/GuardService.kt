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
    private val bg = Executors.newSingleThreadExecutor()
    private val covers = mutableListOf<Pair<TextView, Rect>>()
    private val installs by lazy { Phone.installReceiver(bg) }
    private val retryTask: Runnable = object : Runnable {
        override fun run() { bg.execute { runCatching { Alerts.retry(this@GuardService) } }; main.postDelayed(this, 600_000) }
    }
    private fun tell(kind: Alerts.Kind, about: String, message: String) { bg.execute { runCatching { Alerts.send(this, kind, about, message) } } }
    private var shield: View? = null
    private var shieldFor = ""
    private var pkg = ""
    private var cls = ""
    private var lastScan = 0L
    private val verdicts = HashMap<String, Pair<Long, Boolean>>()
    private var neverTouch = emptySet<String>()
    private var scanQueued = false
    private val scanTask = Runnable { scanQueued = false; scan() }
    private val settleTask: Runnable = object : Runnable {
        // Keep checking while something is covered, in case the page moves without telling us.
        override fun run() { scan(); if (covers.isNotEmpty()) main.postDelayed(this, 1000) }
    }

    override fun onServiceConnected() {
        store = Store(this)
        wm = getSystemService(WindowManager::class.java)
        AdBlockService.channels(this)
        androidx.core.content.ContextCompat.registerReceiver(this, installs, Phone.installFilter, androidx.core.content.ContextCompat.RECEIVER_NOT_EXPORTED)
        main.post(retryTask)
        val home = packageManager.resolveActivity(Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_HOME), 0)?.activityInfo?.packageName
        val dialer = getSystemService(TelecomManager::class.java)?.defaultDialerPackage
        val settings = Intent(Settings.ACTION_SETTINGS).resolveActivity(packageManager)?.packageName
        // Phone calls, settings and system parts must always work.
        neverTouch = setOfNotNull(home, dialer, settings, packageName, "com.android.systemui", "android",
            "com.android.phone", "com.android.server.telecom", "com.android.emergency", "com.android.incallui")
    }

    override fun onAccessibilityEvent(e: AccessibilityEvent) {
        val p = e.packageName?.toString() ?: return
        if (p == packageName && e.className?.toString()?.startsWith("com.quietphone") != true) return // our own covers
        if (e.eventType == AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED) {
            val c = e.className?.toString().orEmpty()
            // Keyboards and the notification shade also send this event. They are not a new app screen.
            if (p == "com.android.systemui" || isKeyboard(p)) return
            val sameScreen = p == pkg && (c.startsWith("android.") || c.startsWith("androidx."))
            if (!sameScreen) { pkg = p; cls = c }
            onScreen()
        }
        val wait = (120 - (SystemClock.uptimeMillis() - lastScan)).coerceAtLeast(0)
        if (!scanQueued) { scanQueued = true; main.postDelayed(scanTask, wait) }
        // Positions are wrong while a screen is still sliding in, so look again once it settles.
        main.removeCallbacks(settleTask)
        main.postDelayed(settleTask, 500)
    }

    private fun isKeyboard(p: String) =
        Settings.Secure.getString(contentResolver, Settings.Secure.DEFAULT_INPUT_METHOD)?.startsWith("$p/") == true

    private fun onScreen() {
        val here = "$pkg/$cls"
        if (shield != null && shieldFor != here && shieldFor != INSTALL) hideShield()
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
        if (AdRules.isAdScreen(cls) && pkg !in store.trusted) {
            tell(Alerts.Kind.AD, pkg, this.tr(R.string.m_ad, Phone.label(this, pkg)))
            showShield(here, this.tr(R.string.g_ad), this.tr(R.string.g_ad_body), this.tr(R.string.g_close)) { closeAd(here) }
            return
        }
        checkBadApp(pkg)
    }

    private fun closeAd(here: String) {
        hideShield()
        performGlobalAction(GLOBAL_ACTION_BACK)
        // Some ads ignore Back, so leave for the home screen instead.
        val gone = { "$pkg/$cls" != here }
        showShield(here, this.tr(R.string.g_closing), "", null) {}
        main.postDelayed({ if (!gone()) performGlobalAction(GLOBAL_ACTION_HOME); hideShield() }, 900)
    }

    /** Apps marked "Probably remove" are covered whole, since most pop-ups come from them. */
    private fun checkBadApp(p: String) {
        val hit = verdicts[p]
        if (hit != null && SystemClock.uptimeMillis() - hit.first < 60_000) { if (hit.second) blockApp(p); return }
        bg.execute {
            val bad = Phone.app(this, p, store)?.verdict?.level == Level.BAD
            main.post { verdicts[p] = SystemClock.uptimeMillis() to bad; if (bad && pkg == p) blockApp(p) }
        }
    }

    private fun blockApp(p: String) {
        if (p in store.trusted || !store.coverAds) return
        tell(Alerts.Kind.UNSAFE_APP, p, this.tr(R.string.m_unsafe, Phone.label(this, p)))
        showShield("$p/$cls", this.tr(R.string.g_unsafe), this.tr(R.string.g_unsafe_body), this.tr(R.string.g_home)) {
            performGlobalAction(GLOBAL_ACTION_HOME); hideShield()
        }
    }

    // ---------- covers for ads inside a page ----------

    private fun scan() {
        lastScan = SystemClock.uptimeMillis()
        if (shield != null || !store.coverAds && !store.alertsOn) { clearCovers(); return }
        val win = runCatching { windows }.getOrNull().orEmpty()
            .firstOrNull { it.type == AccessibilityWindowInfo.TYPE_APPLICATION && it.isActive }
            ?: windows.firstOrNull { it.type == AccessibilityWindowInfo.TYPE_APPLICATION && it.isFocused }
        val root = win?.root
        val p = root?.packageName?.toString()
        if (root == null || p == null || p in neverTouch) { clearCovers(); return }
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
        showCovers(found.filter { a -> found.none { it !== a && it.contains(a) && it != a } }.distinct())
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
        if (runCatching { wm.addView(box, params(null)) }.isSuccess) { shield = box; shieldFor = key }
    }

    private fun hideShield() { shield?.let { remove(it) }; shield = null; shieldFor = "" }

    override fun onInterrupt() {}
    override fun onUnbind(intent: Intent?): Boolean { hideShield(); clearCovers(); return super.onUnbind(intent) }
    override fun onDestroy() { runCatching { unregisterReceiver(installs) }; main.removeCallbacksAndMessages(null); bg.shutdownNow(); super.onDestroy() }

    private companion object { const val INSTALL = "install" }
}
