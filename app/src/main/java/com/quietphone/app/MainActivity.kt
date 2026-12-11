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
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.automirrored.rounded.KeyboardArrowRight
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.graphics.drawable.toBitmap
import androidx.lifecycle.compose.LifecycleResumeEffect
import androidx.lifecycle.compose.LifecycleStartEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.util.Calendar

// ---------- palette: warm paper, soft ink, one calm green, clay only for danger ----------
private val Cream = Color(0xFFFAF9F5)
private val Paper = Color(0xFFFFFFFF)
private val Line = Color(0xFFE8E6DC)
private val Ink = Color(0xFF141413)
private val Muted = Color(0xFF5E5D59)
private val Sage = Color(0xFF566B43)
private val SageSoft = Color(0xFFE9EDE2)
private val Clay = Color(0xFFA8492F)
private val ClaySoft = Color(0xFFF7E7DF)
private val Ochre = Color(0xFF80602A)
private val OchreSoft = Color(0xFFF4ECDB)
private val Serif = FontFamily.Serif

private enum class Tone(val ink: Color, val soft: Color) { CALM(Sage, SageSoft), WARN(Ochre, OchreSoft), DANGER(Clay, ClaySoft), PLAIN(Ink, Color(0xFFF0EEE6)) }

private enum class Screen { HOME, APPS, POPUP, PIN, FAMILY }

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        AdBlockService.channels(this)
        setContent {
            MaterialTheme(colorScheme = lightColorScheme(
                primary = Sage, onPrimary = Color.White, background = Cream, surface = Paper, onSurface = Ink,
                onSurfaceVariant = Muted, outline = Color(0xFFB9B6AB), outlineVariant = Line, error = Clay,
            )) {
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
    // Family settings close when the app is left, so whoever opens it next needs the PIN again.
    // Only a settings page opened from family settings may come back without it, within 5 minutes.
    LifecycleStartEffect(Unit) {
        if (screen == Screen.FAMILY && !FamilyTrip.on()) screen = Screen.HOME
        FamilyTrip.until = 0
        onStopOrDispose { if (screen == Screen.FAMILY && !FamilyTrip.on()) screen = Screen.HOME }
    }
    val home = { screen = Screen.HOME }
    when (screen) {
        Screen.HOME -> Home(store) { screen = it }
        Screen.APPS -> AppList(c.tr(R.string.check_apps), popup = false, store, home)
        Screen.POPUP -> AppList(c.tr(R.string.what_ad), popup = true, store, home)
        Screen.PIN -> EnterPin(store, home) { screen = Screen.FAMILY }
        Screen.FAMILY -> Family(store, home)
    }
}

// ---------- building blocks ----------

@Composable
private fun Page(title: String?, back: (() -> Unit)? = null, top: (@Composable () -> Unit)? = null, content: @Composable ColumnScope.() -> Unit) {
    val c = LocalContext.current
    Column(
        Modifier.fillMaxSize().safeDrawingPadding().verticalScroll(rememberScrollState()).padding(horizontal = 20.dp, vertical = 16.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        if (back != null) Surface(onClick = back, shape = CircleShape, color = Paper, border = BorderStroke(1.dp, Line), modifier = Modifier.heightIn(min = 52.dp)) {
            Row(Modifier.padding(start = 12.dp, end = 20.dp, top = 12.dp, bottom = 12.dp), verticalAlignment = Alignment.CenterVertically) {
                Icon(Icons.AutoMirrored.Rounded.ArrowBack, null, tint = Ink)
                Spacer(Modifier.width(8.dp))
                Text(c.tr(R.string.back), fontSize = 19.sp, color = Ink)
            }
        }
        top?.invoke()
        if (title != null) Text(title, Modifier.padding(top = 4.dp, bottom = 2.dp), fontSize = 32.sp, lineHeight = 40.sp, fontFamily = Serif, color = Ink)
        content()
        Spacer(Modifier.height(24.dp))
    }
}

@Composable
private fun Body(text: String, color: Color = Muted, size: Int = 19) = Text(text, fontSize = size.sp, lineHeight = (size * 1.4).sp, color = color)

@Composable
private fun Bubble(icon: ImageVector?, tone: Tone, size: Dp = 56.dp, filled: Boolean = false) {
    Box(Modifier.size(size).clip(CircleShape).background(if (filled) tone.ink else tone.soft), contentAlignment = Alignment.Center) {
        if (icon != null) Icon(icon, null, Modifier.size(size * 0.5f), tint = if (filled) Color.White else tone.ink)
        else Image(painterResource(R.drawable.ic_shield), null, Modifier.size(size * 0.55f))
    }
}

@Composable
private fun Primary(text: String, tone: Tone = Tone.CALM, enabled: Boolean = true, onClick: () -> Unit) {
    Button(onClick, Modifier.fillMaxWidth().heightIn(min = 68.dp), enabled = enabled, shape = RoundedCornerShape(20.dp),
        colors = ButtonDefaults.buttonColors(containerColor = tone.ink, contentColor = Color.White, disabledContainerColor = Line, disabledContentColor = Muted),
        elevation = ButtonDefaults.buttonElevation(0.dp)) {
        Text(text, fontSize = 21.sp, lineHeight = 26.sp, fontWeight = FontWeight.Medium, textAlign = TextAlign.Center)
    }
}

@Composable
private fun Secondary(text: String, tone: Tone = Tone.PLAIN, onClick: () -> Unit) {
    OutlinedButton(onClick, Modifier.fillMaxWidth().heightIn(min = 60.dp), shape = RoundedCornerShape(20.dp),
        border = BorderStroke(1.5.dp, if (tone == Tone.PLAIN) Line else tone.ink.copy(alpha = 0.5f)),
        colors = ButtonDefaults.outlinedButtonColors(containerColor = Paper, contentColor = tone.ink)) {
        Text(text, fontSize = 19.sp, textAlign = TextAlign.Center)
    }
}

/** A large tappable card: icon, title, one line about what it does. */
@Composable
private fun ActionCard(icon: ImageVector, title: String, sub: String, tone: Tone = Tone.PLAIN, onClick: () -> Unit) {
    Surface(onClick = onClick, shape = RoundedCornerShape(24.dp), color = Paper, border = BorderStroke(1.dp, Line), modifier = Modifier.fillMaxWidth()) {
        Row(Modifier.padding(18.dp).heightIn(min = 64.dp), verticalAlignment = Alignment.CenterVertically) {
            Bubble(icon, tone)
            Spacer(Modifier.width(16.dp))
            Column(Modifier.weight(1f)) {
                Text(title, fontSize = 22.sp, lineHeight = 28.sp, fontWeight = FontWeight.SemiBold, color = Ink)
                Text(sub, fontSize = 17.sp, lineHeight = 23.sp, color = Muted)
            }
            Icon(Icons.AutoMirrored.Rounded.KeyboardArrowRight, null, Modifier.size(30.dp), tint = Muted)
        }
    }
}

@Composable
private fun Hero(tone: Tone, title: String, body: String, icon: ImageVector? = null, action: (@Composable () -> Unit)? = null) {
    Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(28.dp)).background(tone.soft).padding(22.dp), verticalArrangement = Arrangement.spacedBy(16.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Box(Modifier.size(68.dp).clip(CircleShape).background(Paper), contentAlignment = Alignment.Center) {
                if (icon == null) Image(painterResource(R.drawable.ic_shield), null, Modifier.size(40.dp))
                else Icon(icon, null, Modifier.size(36.dp), tint = tone.ink)
            }
            Spacer(Modifier.width(16.dp))
            Column {
                Text(title, fontSize = 26.sp, lineHeight = 32.sp, fontFamily = Serif, color = Ink)
                Spacer(Modifier.height(4.dp))
                Text(body, fontSize = 18.sp, lineHeight = 24.sp, color = Muted)
            }
        }
        action?.invoke()
    }
}

@Composable
private fun Section(title: String, content: @Composable ColumnScope.() -> Unit) {
    Column(Modifier.padding(top = 10.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text(title, Modifier.padding(start = 6.dp), fontSize = 17.sp, fontWeight = FontWeight.SemiBold, color = Sage)
        Surface(shape = RoundedCornerShape(24.dp), color = Paper, border = BorderStroke(1.dp, Line), modifier = Modifier.fillMaxWidth()) {
            Column { content() }
        }
    }
}

@Composable
private fun Divider() = HorizontalDivider(Modifier.padding(start = 20.dp), color = Line)

/** One row inside a section. Give [onClick] for a link, [checked] for a switch, [done] for a status mark. */
@Composable
private fun SRow(
    title: String, sub: String? = null, icon: ImageVector? = null, tone: Tone = Tone.PLAIN,
    done: Boolean? = null, checked: Boolean? = null, last: Boolean = false, onClick: (() -> Unit)? = null,
) {
    val action = when {
        checked != null -> Modifier.toggleable(value = checked, role = Role.Switch, onValueChange = { onClick?.invoke() })
        onClick != null -> Modifier.clickable(onClick = onClick)
        else -> Modifier
    }
    val status = if (done == null) Modifier else {
        val description = LocalContext.current.tr(if (done) R.string.status_done else R.string.status_needs_attention)
        Modifier.semantics(mergeDescendants = true) { stateDescription = description }
    }
    Row(action.then(status).fillMaxWidth().heightIn(min = 64.dp).padding(horizontal = 20.dp, vertical = 14.dp), verticalAlignment = Alignment.CenterVertically) {
        when {
            done != null -> Bubble(if (done) Icons.Rounded.Check else Icons.Rounded.Warning, if (done) Tone.CALM else Tone.WARN, 36.dp)
            icon != null -> Bubble(icon, tone, 40.dp)
        }
        if (done != null || icon != null) Spacer(Modifier.width(14.dp))
        Column(Modifier.weight(1f)) {
            Text(title, fontSize = 19.sp, lineHeight = 25.sp, color = if (tone == Tone.DANGER && icon == null) Clay else Ink, fontWeight = FontWeight.Medium)
            if (sub != null) Text(sub, fontSize = 16.sp, lineHeight = 22.sp, color = Muted)
        }
        when {
            // Keep the spacing of the interactive switch while the row handles input.
            checked != null -> Switch(checked, onCheckedChange = null, Modifier.padding(start = 12.dp).minimumInteractiveComponentSize(),
                colors = SwitchDefaults.colors(checkedTrackColor = Sage, uncheckedTrackColor = Line, uncheckedBorderColor = Color(0xFFB9B6AB)))
            onClick != null -> Icon(Icons.AutoMirrored.Rounded.KeyboardArrowRight, null, Modifier.padding(start = 8.dp), tint = Muted)
        }
    }
    if (!last) Divider()
}

@Composable
private fun Field(label: String, value: String, type: KeyboardType, onChange: (String) -> Unit) {
    val pin = type == KeyboardType.NumberPassword
    OutlinedTextField(value, onChange, Modifier.fillMaxWidth(), label = { Text(label, fontSize = 17.sp) }, singleLine = true,
        shape = RoundedCornerShape(18.dp),
        textStyle = TextStyle(fontSize = 24.sp, letterSpacing = if (pin) 6.sp else 0.sp, color = Ink),
        colors = OutlinedTextFieldDefaults.colors(focusedContainerColor = Paper, unfocusedContainerColor = Paper, unfocusedBorderColor = Line, focusedBorderColor = Sage, focusedLabelColor = Sage),
        visualTransformation = if (pin) PasswordVisualTransformation() else VisualTransformation.None,
        keyboardOptions = KeyboardOptions(keyboardType = type))
}

@Composable
private fun Chip(text: String, tone: Tone) =
    Text(text, Modifier.clip(CircleShape).background(tone.soft).padding(horizontal = 12.dp, vertical = 5.dp), fontSize = 15.sp, fontWeight = FontWeight.SemiBold, color = tone.ink)

/** Family came in with the PIN, so let them change settings for a few minutes, and come back here without it. */
private fun android.content.Context.goFamily(s: Store, i: Intent) {
    s.settingsOpenUntil = System.currentTimeMillis() + 300_000
    FamilyTrip.until = s.settingsOpenUntil
    go(i)
}

/** A settings page that family opened from family settings. */
internal object FamilyTrip {
    @Volatile var until = 0L
    fun on() = System.currentTimeMillis() < until
}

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
    Page(c.tr(R.string.setup), top = { Spacer(Modifier.height(12.dp)); Bubble(null, Tone.CALM, 72.dp) }) {
        Body(c.tr(R.string.setup_body), size = 20)
        Field(c.tr(R.string.pin_new), pin, KeyboardType.NumberPassword) { pin = it.filter(Char::isDigit).take(8) }
        Field(c.tr(R.string.pin_again), again, KeyboardType.NumberPassword) { again = it.filter(Char::isDigit).take(8) }
        Field(c.tr(R.string.family_number), phone, KeyboardType.Phone) { phone = it.filter { ch -> ch.isDigit() || ch in "+*#- ()" }.take(24) }
        if (again.isNotEmpty() && pin != again) Body(c.tr(R.string.pin_differs), Clay)
        Primary(c.tr(R.string.save), enabled = pin.length >= 4 && pin == again) { store.pin = Pin.create(pin); store.phone = phone; done() }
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
        strangeHome = Phone.home(c)?.first?.let { it !in store.trusted && Phone.app(c, it, store) != null } == true
        conflict = Phone.privateDnsConflict(c); paused = System.currentTimeMillis() < store.pausedUntil
        onPauseOrDispose { }
    }
    LaunchedEffect(paused) {
        if (paused) { kotlinx.coroutines.delay((store.pausedUntil - System.currentTimeMillis()).coerceAtLeast(0)); paused = false }
    }
    // Android's VPN question gets past settings protection only while it is being asked.
    val vpn = rememberLauncherForActivityResult(StartActivityForResult()) {
        Phone.askingVpnUntil = 0
        if (it.resultCode == Activity.RESULT_OK) AdBlockService.start(c)
    }
    val startVpn = {
        val ask = VpnService.prepare(c)
        if (ask == null) AdBlockService.start(c)
        else { Phone.askingVpnUntil = System.currentTimeMillis() + 60_000; vpn.launch(ask) }
    }
    val notify = rememberLauncherForActivityResult(RequestPermission()) { startVpn() }
    val turnOn: () -> Unit = {
        if (Build.VERSION.SDK_INT >= 33) notify.launch(Manifest.permission.POST_NOTIFICATIONS) else startVpn()
    }
    val hour = Calendar.getInstance().get(Calendar.HOUR_OF_DAY)
    val hello = c.tr(if (hour < 12) R.string.hello_morning else if (hour < 18) R.string.hello_day else R.string.hello_evening)

    Page(null, top = {
        Text("QuietPhone", Modifier.padding(top = 8.dp), fontSize = 17.sp, fontWeight = FontWeight.SemiBold, color = Sage)
        Text(hello, fontSize = 34.sp, lineHeight = 42.sp, fontFamily = Serif, color = Ink)
    }) {
        when {
            !running -> Hero(Tone.DANGER, c.tr(R.string.off), c.tr(R.string.off_body), Icons.Rounded.Warning) { Primary(c.tr(R.string.turn_on), Tone.CALM, onClick = turnOn) }
            paused -> Hero(Tone.WARN, c.tr(R.string.paused), c.tr(R.string.paused_body), Icons.Rounded.Info)
            !guard -> Hero(Tone.WARN, c.tr(R.string.covers_off), c.tr(R.string.covers_off_body), Icons.Rounded.Warning) {
                Primary(c.tr(R.string.turn_on_covers)) { c.go(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS)) }
            }
            conflict -> Hero(Tone.WARN, c.tr(R.string.conflict), c.tr(R.string.conflict_body), Icons.Rounded.Warning)
            else -> Hero(Tone.CALM, c.tr(R.string.on_title), c.tr(R.string.count_today, count))
        }
        if (strangeHome) Primary(c.tr(R.string.home_fix), Tone.WARN) { c.go(Intent(Settings.ACTION_HOME_SETTINGS)) }
        Spacer(Modifier.height(2.dp))
        ActionCard(Icons.Rounded.Search, c.tr(R.string.popped), c.tr(R.string.popped_sub), Tone.WARN) { go(Screen.POPUP) }
        ActionCard(Icons.Rounded.CheckCircle, c.tr(R.string.check_apps), c.tr(R.string.check_sub), Tone.CALM) { go(Screen.APPS) }
        if (store.phone.isNotBlank()) ActionCard(Icons.Rounded.Phone, c.tr(R.string.call_family), c.tr(R.string.call_sub), Tone.DANGER) {
            c.go(Intent(Intent.ACTION_DIAL, Uri.fromParts("tel", store.phone, null)))
        }
        if (store.alertsOn && Alerts.canText(c)) Row(Modifier.padding(horizontal = 6.dp), verticalAlignment = Alignment.CenterVertically) {
            Icon(Icons.Rounded.Notifications, null, Modifier.size(20.dp), tint = Muted); Spacer(Modifier.width(8.dp)); Body(c.tr(R.string.texts_note), size = 16)
        }
        TextButton({ go(Screen.PIN) }, Modifier.fillMaxWidth().heightIn(min = 56.dp)) {
            Icon(Icons.Rounded.Lock, null, Modifier.size(20.dp), tint = Muted); Spacer(Modifier.width(8.dp))
            Text(c.tr(R.string.family_settings), fontSize = 18.sp, color = Muted)
        }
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
            list == null -> Row(verticalAlignment = Alignment.CenterVertically) {
                CircularProgressIndicator(Modifier.size(28.dp), color = Sage, strokeWidth = 3.dp); Spacer(Modifier.width(14.dp)); Body(c.tr(R.string.looking))
            }
            !allowed -> {
                Hero(Tone.WARN, c.tr(R.string.usage), c.tr(R.string.need_usage), Icons.Rounded.Lock) {
                    Primary(c.tr(R.string.open_settings)) { c.go(Intent(Settings.ACTION_USAGE_ACCESS_SETTINGS)) }
                }
            }
            popup && list.isEmpty() -> Hero(Tone.CALM, c.tr(R.string.good_news), c.tr(R.string.none_recent), Icons.Rounded.Check)
            popup -> {
                Body(c.tr(R.string.recent_body))
                list.forEach { AppCard(it) }
            }
            else -> {
                val risky = list.filter { it.verdict.level != Level.OK }
                val bad = list.filter { it.verdict.level == Level.BAD }
                if (risky.isEmpty()) Hero(Tone.CALM, c.tr(R.string.good_news), c.tr(R.string.check_sub), Icons.Rounded.Check)
                else Hero(if (bad.isEmpty()) Tone.WARN else Tone.DANGER, c.tr(R.string.risky_title, risky.size), c.tr(R.string.risky_body), Icons.Rounded.Warning) {
                    if (bad.isNotEmpty()) Primary(c.tr(R.string.clean_up, bad.size), Tone.DANGER) { queue = bad.map { it.pkg } }
                }
                risky.forEach { AppCard(it) }
                val fine = list.filter { it.verdict.level == Level.OK }
                if (fine.isNotEmpty()) {
                    Text(c.tr(R.string.no_signs), Modifier.padding(top = 12.dp, start = 6.dp), fontSize = 17.sp, fontWeight = FontWeight.SemiBold, color = Sage)
                    Surface(shape = RoundedCornerShape(24.dp), color = Paper, border = BorderStroke(1.dp, Line)) {
                        Column { fine.forEachIndexed { i, a -> AppLine(a); if (i < fine.lastIndex) Divider() } }
                    }
                }
            }
        }
    }
}

@Composable
private fun AppIcon(pkg: String, size: Dp = 52.dp) {
    val c = LocalContext.current
    val img = remember(pkg) { runCatching { c.packageManager.getApplicationIcon(pkg).toBitmap(144, 144).asImageBitmap() }.getOrNull() }
    if (img != null) Image(img, null, Modifier.size(size).clip(RoundedCornerShape(14.dp)))
    else Box(Modifier.size(size).clip(RoundedCornerShape(14.dp)).background(Line))
}

/** A plain line for apps with no warning signs. */
@Composable
private fun AppLine(app: PhoneApp) = Row(Modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 12.dp), verticalAlignment = Alignment.CenterVertically) {
    AppIcon(app.pkg, 40.dp); Spacer(Modifier.width(14.dp))
    Text(app.name, fontSize = 19.sp, color = Ink, modifier = Modifier.weight(1f))
}

@Composable
private fun AppCard(app: PhoneApp) {
    val c = LocalContext.current
    val (tag, tone) = when (app.verdict.level) {
        Level.BAD -> c.tr(R.string.probably_remove) to Tone.DANGER
        Level.CHECK -> c.tr(R.string.ask_family) to Tone.WARN
        Level.OK -> c.tr(R.string.no_signs) to Tone.CALM
    }
    Surface(shape = RoundedCornerShape(24.dp), color = Paper, border = BorderStroke(1.dp, Line), modifier = Modifier.fillMaxWidth()) {
        Column(Modifier.padding(20.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                AppIcon(app.pkg); Spacer(Modifier.width(14.dp))
                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text(app.name, fontSize = 22.sp, lineHeight = 28.sp, fontWeight = FontWeight.SemiBold, color = Ink)
                    Chip(tag, tone)
                }
            }
            if (app.lastShown > 0) Body(c.tr(R.string.on_screen, DateUtils.getRelativeTimeSpanString(app.lastShown, System.currentTimeMillis(), DateUtils.MINUTE_IN_MILLIS)), size = 17)
            if (app.verdict.reasons.isNotEmpty()) Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                app.verdict.reasons.forEach { r ->
                    Row { Text("•", fontSize = 17.sp, color = tone.ink); Spacer(Modifier.width(10.dp)); Body(c.tr(r), size = 17) }
                }
            }
            Secondary(c.tr(R.string.remove_app, app.name), Tone.DANGER) { c.go(Phone.uninstall(app.pkg)) }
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
    Page(c.tr(R.string.family_pin), back, top = { Spacer(Modifier.height(8.dp)); Bubble(Icons.Rounded.Lock, Tone.CALM, 72.dp) }) {
        Body(c.tr(R.string.family_sub))
        Field(c.tr(R.string.pin), pin, KeyboardType.NumberPassword) { pin = it.filter(Char::isDigit).take(8) }
        if (msg.isNotEmpty()) Body(msg, Clay)
        Primary(c.tr(R.string.open), enabled = !busy && pin.length >= 4) {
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
    val sms = rememberLauncherForActivityResult(RequestPermission()) { tick++ }
    var number by remember { mutableStateOf(store.phone) }
    key(tick) {
        Page(c.tr(R.string.family_settings), back) {
            Section(c.tr(R.string.checklist)) {
                SRow(c.tr(R.string.access), c.tr(R.string.c_access), done = guardLive) { c.goFamily(store, Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS)) }
                SRow(c.tr(R.string.usage), c.tr(R.string.c_usage), done = Phone.canSeeUsage(c)) { c.goFamily(store, Intent(Settings.ACTION_USAGE_ACCESS_SETTINGS)) }
                SRow(c.tr(R.string.vpn), c.tr(R.string.c_vpn), icon = Icons.Rounded.Settings) { c.goFamily(store, Intent(Settings.ACTION_VPN_SETTINGS)) }
                SRow(c.tr(R.string.unknown), c.tr(R.string.c_unknown), icon = Icons.Rounded.Settings) { c.goFamily(store, Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES)) }
                SRow(c.tr(R.string.c_dns), done = !Phone.privateDnsConflict(c), last = true)
            }

            Section(c.tr(R.string.h_protection)) {
                SRow(c.tr(R.string.h_covers), checked = store.coverAds) { store.coverAds = !store.coverAds; tick++ }
                SRow(c.tr(R.string.h_install), if (!store.lockInstalls) c.tr(R.string.i_off) else if (store.installsLocked()) c.tr(R.string.i_on) else c.tr(R.string.i_open),
                    checked = store.lockInstalls) { store.lockInstalls = !store.lockInstalls; store.installsOpenUntil = 0; tick++ }
                SRow(c.tr(R.string.i_allow), icon = Icons.Rounded.Refresh, tone = Tone.CALM) { store.installsOpenUntil = System.currentTimeMillis() + 900_000; tick++ }
                SRow(c.tr(R.string.h_settings), c.tr(if (!store.lockSettings) R.string.set_off else if (store.settingsLocked()) R.string.set_on else R.string.set_open),
                    checked = store.lockSettings) { store.lockSettings = !store.lockSettings; store.settingsOpenUntil = 0; tick++ }
                SRow(c.tr(R.string.set_allow), icon = Icons.Rounded.Refresh, tone = Tone.CALM) { store.settingsOpenUntil = System.currentTimeMillis() + 900_000; tick++ }
                SRow(c.tr(R.string.home_pick), icon = Icons.Rounded.Home) { c.goFamily(store, Intent(Settings.ACTION_HOME_SETTINGS)) }
                SRow(c.tr(if (Watch.canUndo(c)) R.string.undo_on else R.string.undo_off), done = Watch.canUndo(c), last = true)
            }

            Section(c.tr(R.string.h_texts)) {
                Column(Modifier.padding(20.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Body(when {
                        store.phone.isBlank() -> c.tr(R.string.t_number)
                        !Alerts.canText(c) -> c.tr(R.string.t_allow)
                        store.alertsOn -> c.tr(R.string.t_on, store.phone, Alerts.MAX_PER_DAY)
                        else -> c.tr(R.string.t_off)
                    }, size = 17)
                    Field(c.tr(R.string.t_field), number, KeyboardType.Phone) { number = it.filter { ch -> ch.isDigit() || ch in "+*#- ()" }.take(24) }
                    if (number != store.phone) Primary(c.tr(R.string.t_save)) { store.phone = number; tick++ }
                }
                Divider()
                SRow(c.tr(R.string.h_texts), checked = store.alertsOn) { store.alertsOn = !store.alertsOn; tick++ }
                if (!Alerts.canText(c)) SRow(c.tr(R.string.t_perm), icon = Icons.Rounded.Notifications, tone = Tone.WARN, last = true) { sms.launch(Manifest.permission.SEND_SMS) }
                else SRow(c.tr(R.string.t_test), icon = Icons.Rounded.Email, tone = Tone.CALM, last = Alerts.log(c).isEmpty()) {
                    Alerts.send(c, Alerts.Kind.TEST, "test", c.tr(R.string.t_test_msg)); tick++
                }
                val log = Alerts.log(c).take(6)
                log.forEachIndexed { i, l ->
                    val sent = l.split('|').getOrNull(1) == "SENT"
                    SRow(l.substringAfter('|').substringAfter('|').trim(), c.tr(if (sent) R.string.sent else R.string.not_sent), done = sent, last = i == log.lastIndex)
                }
            }

            Section(c.tr(R.string.h_block)) {
                SRow(c.tr(R.string.list_size, store.listSize), status.ifEmpty { null }, icon = Icons.Rounded.Refresh, tone = Tone.CALM) {
                    status = c.tr(R.string.updating)
                    scope.launch {
                        status = withContext(Dispatchers.IO) { runCatching { ListUpdater.update(store); store.loadBlockList() } }
                            .fold({ c.tr(R.string.updated) }, { c.tr(R.string.update_failed) })
                        AdBlockService.reload(c); tick++
                    }
                }
                if (running) {
                    SRow(c.tr(R.string.pause), icon = Icons.Rounded.Info, tone = Tone.WARN) { store.pausedUntil = System.currentTimeMillis() + 600_000; status = c.tr(R.string.paused10) }
                    SRow(c.tr(R.string.resume), icon = Icons.Rounded.PlayArrow, tone = Tone.CALM) { store.pausedUntil = 0; status = c.tr(R.string.resumed) }
                    SRow(c.tr(R.string.turn_off), tone = Tone.DANGER, last = true) { AdBlockService.stop(c); back() }
                } else SRow(c.tr(R.string.off), done = false, last = true)
            }

            Section(c.tr(R.string.h_strong)) {
                if (Phone.canLock(c)) {
                    val locked = Phone.isLocked(c)
                    SRow(c.tr(R.string.s_block), if (locked) c.tr(R.string.s_on) else c.tr(R.string.s_off), checked = locked) { Phone.setLocked(c, !locked); tick++ }
                    SRow(c.tr(R.string.s_give), tone = Tone.DANGER, last = true) { Phone.giveUpLock(c); tick++ }
                } else SRow(c.tr(R.string.s_need), icon = Icons.Rounded.Info, last = true)
            }

            Section(c.tr(R.string.h_trust)) {
                val rows = flagged.map { a -> Triple(c.tr(R.string.trust, a.name), Tone.CALM) { store.trusted = store.trusted + a.pkg; tick++; Unit } } +
                    store.trusted.map { p -> Triple(c.tr(R.string.untrust, Phone.label(c, p)), Tone.DANGER) { store.trusted = store.trusted - p; tick++; Unit } }
                if (rows.isEmpty()) SRow(c.tr(R.string.no_flagged), done = true, last = true)
                rows.forEachIndexed { i, (t, tone, f) -> SRow(t, icon = if (tone == Tone.CALM) Icons.Rounded.Check else Icons.Rounded.Close, tone = tone, last = i == rows.lastIndex, onClick = f) }
            }

            Section(c.tr(R.string.h_broken)) {
                val allow = recent.filter { it !in store.allowed }.take(15)
                SRow(c.tr(R.string.broken_body), icon = Icons.Rounded.Info, last = allow.isEmpty() && store.allowed.isEmpty())
                val rows = allow.map { h -> Triple(c.tr(R.string.allow_h, h), Tone.CALM) { store.allowed = store.allowed + h; AdBlockService.reload(c); tick++; Unit } } +
                    store.allowed.map { h -> Triple(c.tr(R.string.block_h, h), Tone.DANGER) { store.allowed = store.allowed - h; AdBlockService.reload(c); tick++; Unit } }
                rows.forEachIndexed { i, (t, tone, f) -> SRow(t, icon = if (tone == Tone.CALM) Icons.Rounded.Check else Icons.Rounded.Close, tone = tone, last = i == rows.lastIndex, onClick = f) }
            }
        }
    }
}
