package com.quietphone.app

import android.Manifest
import android.app.Activity
import android.content.Intent
import android.net.Uri
import android.net.VpnService
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import android.text.format.DateUtils
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts.RequestPermission
import androidx.activity.result.contract.ActivityResultContracts.StartActivityForResult
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.LifecycleResumeEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

private val Green = Color(0xFF566B43) // sage
private val Red = Color(0xFFA8492F) // deep clay
private val Amber = Color(0xFF80602A) // ochre
private val Ink = Color(0xFF141413)
private val Cream = Color(0xFFFAF9F5)
private val Sand = Color(0xFFE8E6DC)

private enum class Screen { HOME, APPS, POPUP, PIN, FAMILY }

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        AdBlockService.channels(this)
        setContent {
            MaterialTheme(colorScheme = lightColorScheme(primary = Green, background = Cream, surface = Cream, onSurface = Ink, onSurfaceVariant = Color(0xFF5E5D59), outline = Color(0xFF8A887F))) {
                Surface(Modifier.fillMaxSize(), color = Cream) { App(Store(this)) }
            }
        }
    }
}

@Composable
private fun App(store: Store) {
    val c = LocalContext.current
    var setup by remember { mutableStateOf(store.pin == null) }
    var screen by remember { mutableStateOf(Screen.HOME) }
    if (setup) { SetUp(store) { setup = false }; return }
    BackHandler(screen != Screen.HOME) { screen = Screen.HOME }
    val home = { screen = Screen.HOME }
    when (screen) {
        Screen.HOME -> Home(store) { screen = it }
        Screen.APPS -> AppList(c.tr(R.string.check_apps), popup = false, store, home)
        Screen.POPUP -> AppList(c.tr(R.string.what_ad), popup = true, store, home)
        Screen.PIN -> EnterPin(store, home) { screen = Screen.FAMILY }
        Screen.FAMILY -> Family(store, home)
    }
}

// ---------- building blocks: big text, big buttons, words rather than icons ----------

@Composable
private fun Page(title: String, back: (() -> Unit)? = null, content: @Composable ColumnScope.() -> Unit) {
    val c = LocalContext.current
    Column(
        Modifier.fillMaxSize().safeDrawingPadding().verticalScroll(rememberScrollState()).padding(20.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp),
    ) {
        if (back != null) OutlinedButton(back, Modifier.heightIn(min = 56.dp)) { Text(c.tr(R.string.go_back), fontSize = 20.sp) }
        Text(title, fontSize = 32.sp, lineHeight = 40.sp, fontFamily = androidx.compose.ui.text.font.FontFamily.Serif, fontWeight = FontWeight.Medium, color = Ink)
        content()
    }
}

@Composable
private fun Big(text: String, color: Color = Green, enabled: Boolean = true, onClick: () -> Unit) {
    Button(onClick, Modifier.fillMaxWidth().heightIn(min = 76.dp), enabled = enabled,
        shape = RoundedCornerShape(22.dp), colors = ButtonDefaults.buttonColors(containerColor = color, contentColor = if (color == Sand) Ink else Color.White)) {
        Text(text, fontSize = 24.sp, lineHeight = 29.sp, textAlign = TextAlign.Center)
    }
}

@Composable
private fun Small(text: String, onClick: () -> Unit) {
    OutlinedButton(onClick, Modifier.fillMaxWidth().heightIn(min = 60.dp), shape = RoundedCornerShape(22.dp)) {
        Text(text, fontSize = 19.sp, textAlign = TextAlign.Center)
    }
}

@Composable
private fun Body(text: String, color: Color = Ink) = Text(text, fontSize = 20.sp, lineHeight = 27.sp, color = color)

@Composable
private fun Field(label: String, value: String, type: KeyboardType, onChange: (String) -> Unit) {
    OutlinedTextField(value, onChange, Modifier.fillMaxWidth(), label = { Text(label, fontSize = 18.sp) }, singleLine = true,
        textStyle = LocalTextStyle.current.copy(fontSize = 24.sp),
        visualTransformation = if (type == KeyboardType.NumberPassword) PasswordVisualTransformation() else androidx.compose.ui.text.input.VisualTransformation.None,
        keyboardOptions = KeyboardOptions(keyboardType = type))
}

/** Family came in with the PIN, so let them change settings for a few minutes. */
private fun android.content.Context.goFamily(s: Store, i: Intent) { s.settingsOpenUntil = System.currentTimeMillis() + 300_000; go(i) }

/** Opens a settings page, which some phones leave out. */
private fun android.content.Context.go(i: Intent) {
    val c = this
    if (i.action == Intent.ACTION_DELETE) Phone.removingUntil = System.currentTimeMillis() + 60_000
    try { startActivity(i) } catch (_: Exception) { Toast.makeText(this, c.tr(R.string.cant_open), Toast.LENGTH_LONG).show() }
}

// ---------- screens ----------

@Composable
private fun SetUp(store: Store, done: () -> Unit) {
    val c = LocalContext.current
    var pin by remember { mutableStateOf("") }
    var again by remember { mutableStateOf("") }
    var phone by remember { mutableStateOf("") }
    Page(c.tr(R.string.setup)) {
        Body(c.tr(R.string.setup_body))
        Field(c.tr(R.string.pin_new), pin, KeyboardType.NumberPassword) { pin = it.filter(Char::isDigit).take(8) }
        Field(c.tr(R.string.pin_again), again, KeyboardType.NumberPassword) { again = it.filter(Char::isDigit).take(8) }
        Field(c.tr(R.string.family_number), phone, KeyboardType.Phone) { phone = it.filter { ch -> ch.isDigit() || ch in "+*#- ()" }.take(24) }
        if (again.isNotEmpty() && pin != again) Body(c.tr(R.string.pin_differs), Red)
        Big(c.tr(R.string.save), enabled = pin.length >= 4 && pin == again) { store.pin = Pin.create(pin); store.phone = phone; done() }
    }
}

@Composable
private fun Home(store: Store, go: (Screen) -> Unit) {
    val c = LocalContext.current
    val running by Live.running.collectAsStateWithLifecycle()
    val count by Live.blockedToday.collectAsStateWithLifecycle()
    val guard by Live.guard.collectAsStateWithLifecycle()
    var strangeHome by remember { mutableStateOf(false) }
    var conflict by remember { mutableStateOf(false) }
    var paused by remember { mutableStateOf(false) }
    LifecycleResumeEffect(Unit) {
        strangeHome = Phone.home(c)?.first?.let { it !in store.trusted && Phone.app(c, it, store) != null } == true; conflict = Phone.privateDnsConflict(c); paused = System.currentTimeMillis() < store.pausedUntil
        onPauseOrDispose { }
    }
    LaunchedEffect(paused) {
        if (paused) { kotlinx.coroutines.delay((store.pausedUntil - System.currentTimeMillis()).coerceAtLeast(0)); paused = false }
    }
    val vpn = rememberLauncherForActivityResult(StartActivityForResult()) { if (it.resultCode == Activity.RESULT_OK) AdBlockService.start(c) }
    val startVpn = {
        store.settingsOpenUntil = maxOf(store.settingsOpenUntil, System.currentTimeMillis() + 60_000)
        val ask = VpnService.prepare(c)
        if (ask == null) AdBlockService.start(c) else vpn.launch(ask)
    }
    val notify = rememberLauncherForActivityResult(RequestPermission()) { startVpn() }
    val turnOn: () -> Unit = {
        if (Build.VERSION.SDK_INT >= 33) notify.launch(Manifest.permission.POST_NOTIFICATIONS) else startVpn()
    }
    val (label, detail, color) = when {
        !running -> Triple(c.tr(R.string.off), c.tr(R.string.off_body), Red)
        paused -> Triple(c.tr(R.string.paused), c.tr(R.string.paused_body), Amber)
        !guard -> Triple(c.tr(R.string.covers_off), c.tr(R.string.covers_off_body), Amber)
        conflict -> Triple(c.tr(R.string.conflict), c.tr(R.string.conflict_body), Amber)
        else -> Triple(c.tr(R.string.on), c.tr(R.string.count_today, count), Green)
    }
    Page("QuietPhone") {
        Column(Modifier.fillMaxWidth().background(color, RoundedCornerShape(26.dp)).padding(24.dp),
            horizontalAlignment = Alignment.CenterHorizontally) {
            Text(label, color = Color.White, fontSize = 30.sp, lineHeight = 38.sp, fontFamily = androidx.compose.ui.text.font.FontFamily.Serif, fontWeight = FontWeight.Medium, textAlign = TextAlign.Center)
            Spacer(Modifier.height(8.dp))
            Text(detail, color = Color.White, fontSize = 20.sp, lineHeight = 26.sp, textAlign = TextAlign.Center)
        }
        if (!running) Big(c.tr(R.string.turn_on), onClick = turnOn)
        if (!guard) Big(c.tr(R.string.turn_on_covers)) { c.go(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS)) }
        if (strangeHome) Big(c.tr(R.string.home_fix)) { c.go(Intent(Settings.ACTION_HOME_SETTINGS)) }
        Big(c.tr(R.string.popped), Sand) { go(Screen.POPUP) }
        Big(c.tr(R.string.check_apps), Sand) { go(Screen.APPS) }
        if (store.phone.isNotBlank()) Big(c.tr(R.string.call_family), Sand) { c.go(Intent(Intent.ACTION_DIAL, Uri.fromParts("tel", store.phone, null))) }
        if (store.alertsOn && Alerts.canText(c)) Body(c.tr(R.string.texts_note))
        Small(c.tr(R.string.family_settings)) { go(Screen.PIN) }
    }
}

@Composable
private fun AppList(title: String, popup: Boolean, store: Store, back: () -> Unit) {
    val c = LocalContext.current
    var apps by remember { mutableStateOf<List<PhoneApp>?>(null) }
    var allowed by remember { mutableStateOf(true) }
    var refresh by remember { mutableIntStateOf(0) }
    // Guided cleanup: asks about one bad app at a time. Saying no skips to the next one.
    var queue by remember { mutableStateOf<List<String>>(emptyList()) }
    val remover = rememberLauncherForActivityResult(StartActivityForResult()) { queue = queue.drop(1); refresh++ }
    LaunchedEffect(queue) {
        queue.firstOrNull()?.let {
            Phone.removingUntil = System.currentTimeMillis() + 60_000
            remover.launch(Intent(Intent.ACTION_DELETE, Uri.parse("package:$it")).putExtra(Intent.EXTRA_RETURN_RESULT, true))
        }
    }
    LifecycleResumeEffect(Unit) { refresh++; onPauseOrDispose { } }
    LaunchedEffect(refresh) {
        allowed = !popup || Phone.canSeeUsage(c)
        apps = if (!allowed) emptyList() else withContext(Dispatchers.Default) { if (popup) Phone.recentlyShown(c, store) else Phone.scan(c, store) }
    }
    Page(title, back) {
        val list = apps
        when {
            list == null -> Body(c.tr(R.string.looking))
            !allowed -> {
                Body(c.tr(R.string.need_usage))
                Big(c.tr(R.string.open_settings)) { c.go(Intent(Settings.ACTION_USAGE_ACCESS_SETTINGS)) }
            }
            popup && list.isEmpty() -> Body(c.tr(R.string.none_recent))
            popup -> {
                Body(c.tr(R.string.recent_body))
                list.forEach { AppCard(it, true) }
            }
            else -> {
                val risky = list.filter { it.verdict.level != Level.OK }
                Body(if (risky.isEmpty()) c.tr(R.string.good_news) else c.tr(R.string.look_at, risky.size))
                val bad = list.filter { it.verdict.level == Level.BAD }
                if (bad.isNotEmpty()) Big(c.tr(R.string.clean_up, bad.size), Red) { queue = bad.map { it.pkg } }
                risky.forEach { AppCard(it, true) }
                val fine = list.filter { it.verdict.level == Level.OK }
                if (fine.isNotEmpty()) { Text(c.tr(R.string.no_signs), fontSize = 24.sp, fontWeight = FontWeight.Bold); fine.forEach { AppCard(it, false) } }
            }
        }
    }
}

@Composable
private fun AppCard(app: PhoneApp, removable: Boolean) {
    val c = LocalContext.current
    val (tag, color) = when (app.verdict.level) {
        Level.BAD -> c.tr(R.string.probably_remove) to Red
        Level.CHECK -> c.tr(R.string.ask_family) to Amber
        Level.OK -> c.tr(R.string.no_signs) to Green
    }
    Card(Modifier.fillMaxWidth(), colors = CardDefaults.cardColors(containerColor = Color.White)) {
        Column(Modifier.padding(18.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(app.name, fontSize = 25.sp, lineHeight = 30.sp, fontWeight = FontWeight.Bold)
            Text(tag, fontSize = 20.sp, color = color, fontWeight = FontWeight.Bold)
            if (app.lastShown > 0) Body(c.tr(R.string.on_screen, DateUtils.getRelativeTimeSpanString(app.lastShown, System.currentTimeMillis(), DateUtils.MINUTE_IN_MILLIS)))
            app.verdict.reasons.forEach { Body("• " + c.tr(it)) }
            if (removable) Big(c.tr(R.string.remove_app, app.name), Red) { c.go(Phone.uninstall(app.pkg)) }
        }
    }
}

@Composable
private fun EnterPin(store: Store, back: () -> Unit, ok: () -> Unit) {
    val c = LocalContext.current
    var pin by remember { mutableStateOf("") }
    var msg by remember { mutableStateOf("") }
    var busy by remember { mutableStateOf(false) }
    val scope = rememberCoroutineScope()
    Page(c.tr(R.string.family_pin), back) {
        Field(c.tr(R.string.pin), pin, KeyboardType.NumberPassword) { pin = it.filter(Char::isDigit).take(8) }
        if (msg.isNotEmpty()) Body(msg, Red)
        Big(c.tr(R.string.open), enabled = !busy && pin.length >= 4) {
            busy = true
            scope.launch {
                if (withContext(Dispatchers.Default) { store.checkPin(pin) }) ok()
                else {
                    msg = if (System.currentTimeMillis() < store.lockedUntil) c.tr(R.string.too_many) else c.tr(R.string.wrong_pin)
                    pin = ""
                }
                busy = false
            }
        }
    }
}

@Composable
private fun Family(store: Store, back: () -> Unit) {
    val c = LocalContext.current
    val scope = rememberCoroutineScope()
    val guardLive by Live.guard.collectAsStateWithLifecycle()
    val running by Live.running.collectAsStateWithLifecycle()
    val recent by Live.recentBlocked.collectAsStateWithLifecycle()
    var tick by remember { mutableIntStateOf(0) }
    var status by remember { mutableStateOf("") }
    var flagged by remember { mutableStateOf<List<PhoneApp>>(emptyList()) }
    LifecycleResumeEffect(Unit) { tick++; onPauseOrDispose { } }
    LaunchedEffect(tick) { flagged = withContext(Dispatchers.Default) { Phone.scan(c, store).filter { it.verdict.level != Level.OK } } }
    key(tick) {
        Page(c.tr(R.string.family_settings), back) {
            Head(c.tr(R.string.checklist))
            Body((if (Phone.canSeeUsage(c)) c.tr(R.string.done) else c.tr(R.string.todo)) + c.tr(R.string.c_usage))
            Small(c.tr(R.string.usage)) { c.goFamily(store, Intent(Settings.ACTION_USAGE_ACCESS_SETTINGS)) }
            Body(c.tr(R.string.c_vpn))
            Small(c.tr(R.string.vpn)) { c.goFamily(store, Intent(Settings.ACTION_VPN_SETTINGS)) }
            Body((if (Phone.privateDnsConflict(c)) c.tr(R.string.todo) else c.tr(R.string.done)) + c.tr(R.string.c_dns))
            Body(c.tr(R.string.c_unknown))
            Small(c.tr(R.string.unknown)) { c.goFamily(store, Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES)) }

            Body((if (guardLive) c.tr(R.string.done) else c.tr(R.string.todo)) + c.tr(R.string.c_access))
            Small(c.tr(R.string.access)) { c.goFamily(store, Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS)) }

            Head(c.tr(R.string.h_texts))
            Body(when {
                store.phone.isBlank() -> c.tr(R.string.t_number)
                !Alerts.canText(c) -> c.tr(R.string.t_allow)
                store.alertsOn -> c.tr(R.string.t_on, store.phone, Alerts.MAX_PER_DAY)
                else -> c.tr(R.string.t_off)
            })
            var number by remember { mutableStateOf(store.phone) }
            Field(c.tr(R.string.t_field), number, KeyboardType.Phone) { number = it.filter { ch -> ch.isDigit() || ch in "+*#- ()" }.take(24) }
            if (number != store.phone) Small(c.tr(R.string.t_save)) { store.phone = number; tick++ }
            val sms = rememberLauncherForActivityResult(RequestPermission()) { tick++ }
            if (!Alerts.canText(c)) Small(c.tr(R.string.t_perm)) { sms.launch(Manifest.permission.SEND_SMS) }
            else Small(c.tr(R.string.t_test)) { Alerts.send(c, Alerts.Kind.TEST, "test", c.tr(R.string.t_test_msg)); tick++ }
            Small(if (store.alertsOn) c.tr(R.string.t_turn_off) else c.tr(R.string.t_turn_on)) { store.alertsOn = !store.alertsOn; tick++ }
            Alerts.log(c).take(8).forEach { l -> Body(l.substringAfter('|').replace("NOT SENT|", c.tr(R.string.not_sent) + ": ").replace("SENT|", c.tr(R.string.sent) + ": ")) }

            Head(c.tr(R.string.h_covers))
            Small(if (store.coverAds) c.tr(R.string.turn_off_covers) else c.tr(R.string.turn_on_covers)) { store.coverAds = !store.coverAds; tick++ }

            Head(c.tr(R.string.h_block))
            Body(c.tr(R.string.list_size, store.listSize))
            Small(c.tr(R.string.update)) {
                status = c.tr(R.string.updating)
                scope.launch {
                    status = withContext(Dispatchers.IO) { runCatching { ListUpdater.update(store); store.loadBlockList() } }
                        .fold({ c.tr(R.string.updated) }, { c.tr(R.string.update_failed) })
                    AdBlockService.reload(c); tick++
                }
            }
            if (status.isNotEmpty()) Body(status)
            if (running) {
                Small(c.tr(R.string.pause)) { store.pausedUntil = System.currentTimeMillis() + 600_000; status = c.tr(R.string.paused10) }
                Small(c.tr(R.string.resume)) { store.pausedUntil = 0; status = c.tr(R.string.resumed) }
                Small(c.tr(R.string.turn_off)) { AdBlockService.stop(c); back() }
            }

            Head(c.tr(R.string.h_settings))
            Body(c.tr(if (!store.lockSettings) R.string.set_off else if (store.settingsLocked()) R.string.set_on else R.string.set_open))
            Body(c.tr(if (Watch.canUndo(c)) R.string.undo_on else R.string.undo_off))
            Small(c.tr(R.string.set_allow)) { store.settingsOpenUntil = System.currentTimeMillis() + 900_000; tick++ }
            Small(c.tr(if (store.lockSettings) R.string.set_turn_off else R.string.set_turn_on)) { store.lockSettings = !store.lockSettings; store.settingsOpenUntil = 0; tick++ }
            Small(c.tr(R.string.home_pick)) { c.goFamily(store, Intent(Settings.ACTION_HOME_SETTINGS)) }
            Head(c.tr(R.string.h_install))
            Body(if (!store.lockInstalls) c.tr(R.string.i_off) else if (store.installsLocked()) c.tr(R.string.i_on) else c.tr(R.string.i_open))
            Small(c.tr(R.string.i_allow)) { store.installsOpenUntil = System.currentTimeMillis() + 900_000; tick++ }
            Small(if (store.lockInstalls) c.tr(R.string.i_turn_off) else c.tr(R.string.i_turn_on)) { store.lockInstalls = !store.lockInstalls; store.installsOpenUntil = 0; tick++ }
            Head(c.tr(R.string.h_strong))
            if (Phone.canLock(c)) {
                val locked = Phone.isLocked(c)
                Body(if (locked) c.tr(R.string.s_on) else c.tr(R.string.s_off))
                Small(if (locked) c.tr(R.string.s_allow) else c.tr(R.string.s_block)) { Phone.setLocked(c, !locked); tick++ }
                Small(c.tr(R.string.s_give)) { Phone.giveUpLock(c); tick++ }
            } else Body(c.tr(R.string.s_need))

            Head(c.tr(R.string.h_trust))
            if (flagged.isEmpty()) Body(c.tr(R.string.no_flagged))
            flagged.forEach { a -> Small(c.tr(R.string.trust, a.name)) { store.trusted = store.trusted + a.pkg; tick++ } }
            store.trusted.forEach { p -> Small(c.tr(R.string.untrust, p)) { store.trusted = store.trusted - p; tick++ } }

            Head(c.tr(R.string.h_broken))
            Body(c.tr(R.string.broken_body))
            recent.filter { it !in store.allowed }.take(15).forEach { h -> Small(c.tr(R.string.allow_h, h)) { store.allowed = store.allowed + h; AdBlockService.reload(c); tick++ } }
            store.allowed.forEach { h -> Small(c.tr(R.string.block_h, h)) { store.allowed = store.allowed - h; AdBlockService.reload(c); tick++ } }
        }
    }
}

@Composable
private fun Head(t: String) = Text(t, Modifier.padding(top = 12.dp), fontSize = 25.sp, fontWeight = FontWeight.Bold, color = Green)
