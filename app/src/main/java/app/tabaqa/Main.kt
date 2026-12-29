package app.tabaqa

import android.Manifest
import android.content.Intent
import android.graphics.Bitmap
import android.net.ConnectivityManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.PowerManager
import android.provider.Settings
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.first
import java.io.IOException
import java.util.UUID

/** Keeps the parts on the bed when Android rebuilds the screen, as it does when the wallpaper's colours change. */
class Work(app: android.app.Application) : androidx.lifecycle.AndroidViewModel(app) { val plate = Plate(app, (app as TabaqaApp).store, viewModelScope) }

class MainActivity : ComponentActivity() {
    private val app get() = application as TabaqaApp
    private val plate get() = androidx.lifecycle.ViewModelProvider(this)[Work::class.java].plate
    private var tab by mutableIntStateOf(0)

    override fun onCreate(b: Bundle?) {
        super.onCreate(b); enableEdgeToEdge()
        tab = b?.getInt("tab") ?: 0
        if (b == null) incoming(intent)
        if (Build.VERSION.SDK_INT >= 33) requestPermissions(arrayOf(Manifest.permission.POST_NOTIFICATIONS), 1)
        setContent { Theme(app.store) { Root(app, plate, tab) { tab = it } } }
    }
    override fun onSaveInstanceState(o: Bundle) { super.onSaveInstanceState(o); o.putInt("tab", tab) }
    override fun onNewIntent(i: Intent) { super.onNewIntent(i); incoming(i) }
    override fun onStart() { super.onStart(); app.hold(); app.link?.let { if (it.link == Moonraker.Link.OFFLINE) it.retry() } }
    override fun onStop() { app.release(); super.onStop() }
    @Suppress("DEPRECATION") private fun incoming(i: Intent?) { val u = when (i?.action) { Intent.ACTION_VIEW -> i.data; Intent.ACTION_SEND -> i.getParcelableExtra(Intent.EXTRA_STREAM) as? Uri; else -> null } ?: return
        tab = 1; lifecycleScope.launch { snapshotFlow { plate.ready && plate.busy == null }.first { it }; plate.open(u) } }
}

@Composable fun Root(app: TabaqaApp, plate: Plate, tab: Int, go: (Int) -> Unit) {
    val snack = remember { SnackbarHostState() }; val scope = rememberCoroutineScope(); val say: (String) -> Unit = { t -> scope.launch { snack.currentSnackbarData?.dismiss(); snack.showSnackbar(t) } }
    var settings by remember { mutableStateOf(false) }; var list by remember { mutableStateOf(false) }; val m = app.link; val store = app.store
    LaunchedEffect(store.current, store.printers) { app.connect() }
    BackHandler(settings || tab != 0 || plate.result != null) { if (settings) settings = false else if (tab == 1 && plate.result != null) plate.result = null else go(0) }
    Scaffold(snackbarHost = { SnackbarHost(snack) }, topBar = {
        Row(Modifier.fillMaxWidth().statusBarsPadding().padding(start = 16.dp, end = 6.dp).height(60.dp), verticalAlignment = Alignment.CenterVertically) {
            if (settings) { IconButton({ settings = false }) { Icon(Icons.AutoMirrored.Rounded.ArrowBack, tr("رجوع", "Back")) }; Text(tr("الإعدادات", "Settings"), style = MaterialTheme.typography.titleLarge) }
            else {
                Row(Modifier.weight(1f).clip(MaterialTheme.shapes.small).clickable(m != null) { list = true }.padding(vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                    if (m != null) { Box(Modifier.size(10.dp).background(when (m.link) { Moonraker.Link.ONLINE -> if (m.s.klippy == "ready") good else GOLD; Moonraker.Link.CONNECTING -> GOLD; else -> MaterialTheme.colorScheme.error }, CircleShape)); Spacer(Modifier.width(10.dp)) }
                    Text(m?.p?.name ?: tr("طبقة", "Tabaqa"), style = MaterialTheme.typography.titleLarge, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f, false)); if (store.printers.size > 1) Icon(Icons.Rounded.ExpandMore, null)
                    if (m != null) { Spacer(Modifier.width(10.dp)); Text(word(m), color = soft); if (m.remote && m.link == Moonraker.Link.ONLINE) { Spacer(Modifier.width(6.dp)); Icon(Icons.Rounded.Public, tr("من خارج البيت", "Away from home"), Modifier.size(18.dp), tint = soft) } } }
                IconButton({ settings = true }) { Icon(Icons.Rounded.Settings, tr("الإعدادات", "Settings")) } } }
    }, bottomBar = { if (!settings) NavigationBar(containerColor = MaterialTheme.colorScheme.surfaceContainer) { listOf(Icons.Rounded.Print to tr("الطابعة", "Printer"), Icons.Rounded.Layers to tr("التقطيع", "Slice"), Icons.Rounded.Folder to tr("الملفات", "Files")).forEachIndexed { i, (ic, t) -> NavigationBarItem(tab == i, { go(i) }, { Icon(ic, null) }, label = { Text(t) }) } } }) { pad ->
        Box(Modifier.fillMaxSize().padding(pad).consumeWindowInsets(pad).imePadding()) {
            if (settings) SettingsPage(app) else when (tab) { 1 -> Slicer(plate, app, say) { go(0) }; 2 -> if (m == null) AddPrinter(app) else Files(m, say) { go(0) }; else -> if (m == null) AddPrinter(app) else Monitor(app, m, say) }
        }
    }
    if (list && store.printers.size > 1) Picker(tr("طابعاتك", "Your printers"), store.printers.map { it.id }, store.current, { id -> store.printers.firstOrNull { it.id == id }?.name ?: "" }, no = { list = false }) { store.use(it) }
}
private fun word(m: Moonraker) = when { m.link == Moonraker.Link.CONNECTING -> tr("أتصل", "Connecting"); m.link == Moonraker.Link.OFFLINE -> tr("غير متصلة", "Offline"); m.s.klippy != "ready" -> tr("غير جاهزة", "Not ready"); m.s.printing -> tr("تطبع", "Printing"); m.s.paused -> tr("متوقفة", "Paused"); else -> tr("جاهزة", "Ready") }

@Composable fun AddPrinter(app: TabaqaApp, done: () -> Unit = {}) { val c = LocalContext.current; val found = remember { mutableStateListOf<Printer>() }; var busy by remember { mutableStateOf(true) }; var part by remember { mutableFloatStateOf(0f) }; var nets by remember { mutableStateOf(listOf<String>()) }; var turn by remember { mutableIntStateOf(0) }; var hand by remember { mutableStateOf<Printer?>(null) }
    var fresh by remember { mutableStateOf(false) }; if (fresh) { ScreenPage(app) { fresh = false }; return }
    LaunchedEffect(turn) { busy = true; part = 0f; found.clear(); val cm = c.getSystemService(ConnectivityManager::class.java); nets = Moonraker.homes(cm).map { it.text }; try { Moonraker.scan(cm, { part = it }) { x -> if (app.store.printers.none { it.host == x.host }) found.add(x) } } catch (e: CancellationException) { throw e } catch (_: Exception) {}; busy = false }
    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(20.dp), Arrangement.spacedBy(14.dp)) {
        Text(tr("إضافة طابعة", "Add a printer"), style = MaterialTheme.typography.headlineSmall)
        Text(tr("أبحث في شبكتك عن طابعات Klipper التي عليها Moonraker.", "Looking on your network for Klipper printers with Moonraker."), color = soft)
        found.forEach { x -> Panel { Row(verticalAlignment = Alignment.CenterVertically) { Column(Modifier.weight(1f)) { Text(x.name, style = MaterialTheme.typography.titleMedium); Ltr { Text(x.host, color = soft) } }; Button({ val p = x.copy(id = UUID.randomUUID().toString()); app.store.put(p); app.store.use(p.id); done() }) { Text(tr("إضافة", "Add")) } } } }
        if (nets.isEmpty()) Note(tr("الجوال غير متصل بواي فاي. اتصل بواي فاي البيت ثم ابحث.", "The phone is not on Wi-Fi. Join your home Wi-Fi, then search."), true, tr("بحث", "Search")) { turn++ }
        else if (busy) Column { LinearProgressIndicator({ part }, Modifier.fillMaxWidth()); Spacer(Modifier.height(6.dp)); Text(tr("أبحث في ", "Searching ") + "\u200E" + nets.joinToString(), color = soft, style = MaterialTheme.typography.bodySmall) }
        else if (found.isEmpty()) Note(tr("لم ترد أي طابعة. تأكد أنها تعمل وعلى نفس الواي فاي، أو اكتب عنوانها كما يظهر في شاشتها.", "No printer answered. Check that it is on and on the same Wi-Fi, or type the address its screen shows."), action = tr("بحث", "Search")) { turn++ }
        else TextButton({ turn++ }) { Text(tr("بحث من جديد", "Search again")) }
        OutlinedButton({ hand = Printer(UUID.randomUUID().toString(), "", "") }, Modifier.fillMaxWidth().height(50.dp)) { Text(tr("كتابة العنوان", "Type the address")) }
        Panel(tr("طابعتك جديدة؟", "Is your printer new?")) { Text(tr("إن كانت Ender-3 V3 KE فالتطبيق يجهزها وحده: يثبت عليها Moonraker الذي تحتاجه المتابعة، وواجهة طبقة على شاشتها إن أردت.", "If it is an Ender-3 V3 KE, the app gets it ready by itself: it installs Moonraker, which monitoring needs, and Tabaqa on its screen if you like."), color = soft); FilledTonalButton({ fresh = true }) { Text(tr("تجهيز طابعة جديدة", "Set up a new printer")) } }
    }
    hand?.let { PrinterForm(it, { hand = null }) { p -> app.store.put(p); app.store.use(p.id); done() } }
}
/** What is left of a pasted address: "http://192.168.1.5:4408/#/" becomes "192.168.1.5:4408", and Arabic digits become ordinary ones. */
internal fun address(t: String) = t.trim().map { if (it in '٠'..'٩') '0' + (it - '٠') else it }.joinToString("").replace('٫', '.').substringAfter("://").substringBefore('/').trim()
@Composable fun PrinterForm(p: Printer, no: () -> Unit, on: (Printer) -> Unit) { var name by remember { mutableStateOf(p.name) }; var host by remember { mutableStateOf(if (p.port == 7125) p.host else "${p.host}:${p.port}") }; var key by remember { mutableStateOf(p.key) }; var small by remember { mutableStateOf(p.small) }; var away by remember { mutableStateOf(p.away) }
    AlertDialog(no, { Button({ val h = address(host); val port = h.substringAfter(':', "").toIntOrNull(); no()
        on(p.copy(name = name.trim().ifEmpty { h.substringBefore(':') }, host = h.substringBefore(':'), port = if (port == null || port in listOf(80, 4408, 4409)) 7125 else port, key = key.trim(), small = small, away = address(away))) }, enabled = host.isNotBlank()) { Text(tr("حفظ", "Save")) } }, dismissButton = { TextButton(no) { Text(tr("تراجع", "Back")) } }, title = { Text(tr("الطابعة", "Printer")) }, text = { Column(Modifier.verticalScroll(rememberScrollState()), Arrangement.spacedBy(10.dp)) {
        OutlinedTextField(name, { name = it }, label = { Text(tr("الاسم", "Name")) }, singleLine = true); OutlinedTextField(host, { host = it }, textStyle = LocalTextStyle.current.copy(textDirection = androidx.compose.ui.text.style.TextDirection.Ltr), label = { Text(tr("العنوان", "Address")) }, placeholder = { Text("192.168.1.50") }, singleLine = true); OutlinedTextField(key, { key = it }, label = { Text(tr("مفتاح API (إن وجد)", "API key (if any)")) }, singleLine = true); OutlinedTextField(away, { away = it }, textStyle = LocalTextStyle.current.copy(textDirection = androidx.compose.ui.text.style.TextDirection.Ltr), label = { Text(tr("العنوان من خارج البيت", "Address when away")) }, placeholder = { Text("100.x.y.z") }, supportingText = { Text(tr("عنوان الطابعة أو حاسوب البيت في Tailscale. اتركه فارغاً إن لم تستخدمه.", "The address of the printer, or of your home computer, in Tailscale. Leave it empty if you do not use it.")) }, singleLine = true)
        Row(verticalAlignment = Alignment.CenterVertically) { Column(Modifier.weight(1f)) { Text(tr("حزم صغيرة", "Small packets")); Text(tr("لواي فاي الطابعة الضعيف الذي يعلّق مع الملفات الكبيرة", "For weak printer Wi-Fi that hangs on larger files"), style = MaterialTheme.typography.bodySmall, color = soft) }; Switch(small, { small = it }) } } })
}

@Composable fun Files(m: Moonraker, say: (String) -> Unit, monitor: () -> Unit) { var list by remember(m) { mutableStateOf<List<GFile>?>(null) }; var bad by remember(m) { mutableStateOf(false) }; var ask by remember { mutableStateOf<GFile?>(null) }; var del by remember { mutableStateOf<GFile?>(null) }; var q by remember { mutableStateOf("") }; val scope = rememberCoroutineScope()
    suspend fun load() { try { list = m.files(); bad = false } catch (e: IOException) { bad = true } }
    LaunchedEffect(m, m.link) { if (m.link != Moonraker.Link.CONNECTING) load() }
    Column(Modifier.fillMaxSize()) {
        OutlinedTextField(q, { q = it }, Modifier.fillMaxWidth().padding(horizontal = 16.dp), leadingIcon = { Icon(Icons.Rounded.Search, null) }, placeholder = { Text(tr("ابحث في ملفات الطابعة", "Search the printer's files")) }, singleLine = true)
        if (bad) Note(tr("تعذرت قراءة الملفات من الطابعة", "The printer's files cannot be read"), true, tr("حاول الآن", "Try now"), Modifier.padding(16.dp)) { scope.launch { load() } }
        val l = list; if (l == null) { if (!bad) LinearProgressIndicator(Modifier.fillMaxWidth().padding(16.dp)) } else if (l.isEmpty()) Text(tr("لا توجد ملفات بعد. قطّع قطعة وأرسلها لتظهر هنا.", "No files yet. Slice a part and send it, and it appears here."), Modifier.padding(24.dp), color = soft)
        else LazyColumn(contentPadding = PaddingValues(vertical = 10.dp)) { items(l.filter { q.isBlank() || q.lowercase() in it.path.lowercase() }, { it.path }) { f -> FileRow(m, f, { ask = f }) { del = f } } }
    }
    ask?.let { f -> val free = m.link == Moonraker.Link.ONLINE && !m.s.active && m.s.klippy == "ready"; if (free) Ask(tr("طباعة هذا الملف؟", "Print this file?"), f.path + "\n" + tr("تأكد أن السرير فارغ ونظيف.", "Check that the bed is empty and clean."), tr("ابدأ الطباعة", "Start printing"), no = { ask = null }) { m.scope.launch { try { m.start(f.path); monitor() } catch (e: IOException) { say(e.message ?: "") } } } else { LaunchedEffect(f) { say(tr("الطابعة مشغولة أو غير جاهزة", "The printer is busy or not ready")); ask = null } } }
    del?.let { f -> Ask(tr("حذف الملف؟", "Delete the file?"), tr("يُحذف ${f.path} من الطابعة نهائياً.", "${f.path} is removed from the printer for good."), tr("حذف", "Delete"), true, { del = null }) { scope.launch { try { m.delete(f.path); load() } catch (e: IOException) { say(tr("لم يُحذف: ", "Not deleted: ") + e.message) } } } }
}
@Composable private fun FileRow(m: Moonraker, f: GFile, print: () -> Unit, del: () -> Unit) { var meta by remember(f.path) { mutableStateOf<Meta?>(null) }; var pic by remember(f.path) { mutableStateOf<Bitmap?>(null) }
    LaunchedEffect(f.path) { delay(150); try { meta = m.meta(f.path); pic = meta?.thumb?.let { m.picture(it) } } catch (_: IOException) {} }
    Row(Modifier.fillMaxWidth().clickable(onClick = print).padding(horizontal = 16.dp, vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
        Box(Modifier.size(60.dp).clip(MaterialTheme.shapes.medium).background(MaterialTheme.colorScheme.surfaceVariant), Alignment.Center) { pic?.let { Image(it.asImageBitmap(), null, Modifier.fillMaxSize().padding(4.dp)) } ?: Icon(Icons.Rounded.Layers, null, tint = soft) }
        Column(Modifier.weight(1f).padding(horizontal = 14.dp)) { Text(f.path.removeSuffix(".gcode"), maxLines = 2, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.titleSmall); Text(meta?.let { listOfNotNull(it.seconds?.let(::time), it.grams?.let { g -> "${n1(g)} ${tr("جم", "g")}" }).joinToString(tr("، ", ", ")) }?.ifEmpty { null } ?: "${f.size / 1024} KB", color = soft, style = MaterialTheme.typography.bodySmall) }
        IconButton(del) { Icon(Icons.Rounded.DeleteOutline, tr("حذف", "Delete"), tint = soft) } }
}

@Composable private fun Swatch(name: String, wallpaper: Boolean, s: Store, m: Modifier) { val c = LocalContext.current; val dark = LocalDark.current; val on = s.wallpaper == wallpaper; val k = remember(LocalConfiguration.current, dark, wallpaper) { colors(c, dark, wallpaper, false) }
    Column(m.clip(MaterialTheme.shapes.medium).border(if (on) 2.dp else 1.dp, if (on) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.outlineVariant, MaterialTheme.shapes.medium).selectable(on, role = Role.RadioButton) { s.wallpaper = wallpaper }.padding(12.dp), Arrangement.spacedBy(10.dp)) {
        Row(Modifier.fillMaxWidth().height(34.dp).clip(MaterialTheme.shapes.small)) { listOf(k.primary, k.secondaryContainer, k.tertiary, k.background).forEach { Box(Modifier.weight(1f).fillMaxHeight().background(it)) } }
        Text(name, style = MaterialTheme.typography.labelLarge) } }

@Composable fun SettingsPage(app: TabaqaApp) { val c = LocalContext.current; val s = app.store; var edit by remember { mutableStateOf<Printer?>(null) }; var add by remember { mutableStateOf(false) }; var text by remember { mutableStateOf("") }; var drop by remember { mutableStateOf<Printer?>(null) }
    if (add) { BackHandler { add = false }; AddPrinter(app) { add = false }; return }
    var screen by remember { mutableStateOf(app.screen.busy) }; if (screen) { ScreenPage(app) { screen = false }; return }
    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(16.dp), Arrangement.spacedBy(14.dp)) {
        Panel(tr("الطابعات", "Printers")) { s.printers.forEach { p -> Row(verticalAlignment = Alignment.CenterVertically) { Column(Modifier.weight(1f)) { Text(p.name); Ltr { Text("${p.host}:${p.port}", color = soft, style = MaterialTheme.typography.bodySmall) } }; IconButton({ edit = p }) { Icon(Icons.Rounded.Edit, tr("تعديل", "Edit")) }; IconButton({ drop = p }) { Icon(Icons.Rounded.DeleteOutline, tr("حذف", "Remove")) } } }; FilledTonalButton({ add = true }) { Text(tr("إضافة طابعة", "Add a printer")) } }
        Panel(tr("تجهيز الطابعة وشاشتها", "Printer setup and its screen")) { Text(tr("لطابعة Ender-3 V3 KE: تجهيز طابعة جديدة، وتثبيت واجهة طبقة على شاشتها أو إزالتها، وتغيير كلمة سر الطابعة.", "For the Ender-3 V3 KE: set up a new printer, put Tabaqa on its screen or take it off, and change the printer's password."), color = soft); FilledTonalButton({ screen = true }) { Text(tr("فتح", "Open")) } }
        Panel(tr("الإشعارات", "Notifications")) {
            Row(verticalAlignment = Alignment.CenterVertically) { Column(Modifier.weight(1f)) { Text(tr("متابعة الطباعة والتطبيق مغلق", "Follow prints while the app is closed")); Text(tr("يظهر التقدم في الإشعارات، وينبهك عند الانتهاء أو التوقف", "Shows progress, and tells you when it ends or stops"), color = soft, style = MaterialTheme.typography.bodySmall) }; Switch(s.follow, { s.follow = it }) }
            if (!c.getSystemService(PowerManager::class.java).isIgnoringBatteryOptimizations(c.packageName)) OutlinedButton({ try { c.startActivity(Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS)) } catch (_: Exception) {} }) { Text(tr("منع الجوال من إيقاف المتابعة", "Stop the phone from pausing it")) } }
        val widgets = remember { android.appwidget.AppWidgetManager.getInstance(c) }
        if (widgets.isRequestPinAppWidgetSupported) Panel(tr("الشاشة الرئيسية", "Home screen")) { Text(tr("ودجت يعرض التقدم والوقت الباقي.", "A widget with the progress and the time left."), color = soft)
            FilledTonalButton({ widgets.requestPinAppWidget(android.content.ComponentName(c, Widget::class.java), null, null) }) { Text(tr("إضافة الودجت", "Add the widget")) } }
        Panel(tr("السمة", "Theme")) {
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) { listOf("" to tr("مثل الجوال", "Phone's"), "light" to tr("فاتحة", "Light"), "dark" to tr("داكنة", "Dark")).forEach { (k, n) -> FilterChip(s.theme == k, { s.theme = k }, { Text(n) }) } }
            if (canWallpaper) { Text(tr("الألوان", "Colours")); Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) { Swatch(tr("طبقة", "Tabaqa"), false, s, Modifier.weight(1f)); Swatch("Material You", true, s, Modifier.weight(1f)) }
                Text(tr("Material You يأخذ الألوان من خلفية جوالك.", "Material You takes its colours from your wallpaper."), color = soft, style = MaterialTheme.typography.bodySmall) }
            if (LocalDark.current) Row(verticalAlignment = Alignment.CenterVertically) { Column(Modifier.weight(1f)) { Text(tr("خلفية سوداء تماماً", "Pure black background")); Text(tr("توفر البطارية في شاشات OLED", "Saves battery on OLED screens"), color = soft, style = MaterialTheme.typography.bodySmall) }; Switch(s.black, { s.black = it }) } }
        Panel(tr("اللغة", "Language")) { Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) { listOf("" to tr("لغة الجوال", "Phone's"), "ar" to "العربية", "en" to "English").forEach { (k, n) -> var now by remember { mutableStateOf(s.language) }; LaunchedEffect(arabic) { now = s.language }; FilterChip(now == k, { s.language = k; now = k }, { Text(n) }) } } }
        Panel(tr("عن التطبيق", "About")) { Text("${tr("طبقة", "Tabaqa")} ${BuildConfig.VERSION_NAME}"); Text(tr("التقطيع بمحرك OrcaSlicer 2.5.5 وملفات طابعاته، وهو برنامج حر برخصة AGPL-3.0 مبني على Bambu Studio وPrusaSlicer وSlic3r. لذلك هذا التطبيق أيضاً برخصة AGPL-3.0. هذا تطبيق مستقل، غير تابع لـ OrcaSlicer ولا Klipper ولا أي شركة طابعات.", "Slicing uses the engine and printer presets of OrcaSlicer 2.5.5, free software under AGPL-3.0 built on Bambu Studio, PrusaSlicer and Slic3r. This app is therefore AGPL-3.0 too. It is independent, not affiliated with OrcaSlicer, Klipper or any printer maker."), color = soft)
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) { (c.assets.list("licenses") ?: emptyArray()).forEach { f -> TextButton({ text = f }) { Text(f.removeSuffix(".txt")) } }; TextButton({ c.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse("https://github.com/Saleh123990/tabaqa-android"))) }) { Text(tr("مصدر التطبيق", "This app's source")) }; TextButton({ c.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse("https://github.com/OrcaSlicer/OrcaSlicer/tree/v2.5.5"))) }) { Text(tr("مصدر OrcaSlicer", "OrcaSlicer source")) } } }
    }
    edit?.let { PrinterForm(it, { edit = null }) { p -> s.put(p) } }
    drop?.let { p -> Ask(tr("حذف ${p.name}؟", "Remove ${p.name}?"), tr("تُحذف من التطبيق فقط.", "It is removed from the app only."), tr("حذف", "Remove"), true, { drop = null }) { s.drop(p.id) } }
    if (text.isNotEmpty()) AlertDialog({ text = "" }, { TextButton({ text = "" }) { Text(tr("إغلاق", "Close")) } }, text = { Ltr { Text(remember(text) { c.assets.open("licenses/$text").use { String(it.readBytes()) } }, Modifier.verticalScroll(rememberScrollState()), style = MaterialTheme.typography.bodySmall) } })
}
