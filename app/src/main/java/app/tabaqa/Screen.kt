package app.tabaqa

import android.net.ConnectivityManager
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.input.*
import androidx.compose.ui.text.style.TextDirection
import androidx.compose.ui.unit.dp
import com.jcraft.jsch.*
import kotlinx.coroutines.*
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.net.InetSocketAddress
import java.net.Socket
import java.security.MessageDigest
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.toggleable

/** Puts Tabaqa Screen on the printer over SSH. The work on the printer is done by its own setup.sh, which goes on even if the phone drops out; here it is only sent, started and followed. */
class ScreenSetup(private val app: TabaqaApp) {
    enum class Step { IDLE, CHECKING, SENDING, WORKING }
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)
    var step by mutableStateOf(Step.IDLE); private set
    var sent by mutableFloatStateOf(0f); private set
    /** What the printer said about itself, for the address it was asked at. */
    var facts by mutableStateOf<Map<String, String>?>(null); private set
    var host = ""; private set
    /** The last word: good or bad, and what it means. */
    var word by mutableStateOf<Pair<Boolean, String>?>(null); private set
    val offers by lazy { asset("VERSION").decodeToString().trim() }
    val busy get() = step != Step.IDLE
    private fun asset(n: String) = app.assets.open("screen/$n").use { it.readBytes() }
    fun forget() { if (!busy) { facts = null; word = null } }

    private class Refused(m: String) : IOException(m)
    private fun open(host: String, pass: String): Session = JSch().getSession("root", host, 22).apply {
        setPassword(pass.ifEmpty { "Creality2023" }) // what Creality's own Root page shows for every printer
        setConfig("StrictHostKeyChecking", "no"); setConfig("PreferredAuthentications", "password,keyboard-interactive"); setServerAliveInterval(5000); timeout = 20_000
        setSocketFactory(object : SocketFactory { override fun createSocket(h: String, p: Int) = SmallPackets.createSocket().apply { connect(InetSocketAddress(h, p), 7000) }; override fun getInputStream(s: Socket) = s.getInputStream(); override fun getOutputStream(s: Socket) = s.getOutputStream() })
        try { connect(12_000) } catch (e: JSchException) {
            throw Refused(if ("auth" in (e.message ?: "").lowercase()) tr("كلمة السر غير صحيحة. تجدها في صفحة Root في إعدادات الطابعة.", "Wrong password. The printer's settings show it on the Root page.")
                else tr("لم تفتح الطابعة باب الإدارة (SSH). فعّل Root من إعداداتها، وتأكد من العنوان.", "The printer's door for managing it (SSH) is closed. Turn on Root in its settings, and check the address.")) }
    }
    private fun Session.run(cmd: String, input: ByteArray = ByteArray(0), part: ((Float) -> Unit)? = null): String {
        val c = openChannel("exec") as ChannelExec; val out = ByteArrayOutputStream(); c.setCommand(cmd); c.setOutputStream(out)
        try {
            val i = c.outputStream; c.connect(10_000); var n = 0
            while (n < input.size) { val k = minOf(8192, input.size - n); i.write(input, n, k); i.flush(); n += k; part?.invoke(n.toFloat() / input.size) }
            i.close(); val end = System.nanoTime() + 40_000_000_000; while (!c.isClosed) { if (System.nanoTime() > end) throw IOException("timeout"); Thread.sleep(40) }
        } finally { c.disconnect() }
        return out.toString("UTF-8")
    }
    private fun read(t: String) = t.lines().mapNotNull { l -> l.trim().split('=', limit = 2).takeIf { it.size == 2 }?.let { it[0] to it[1] } }.toMap()
    private fun means(end: String?): Pair<Boolean, String> = when (end) {
        "installed" -> true to tr("تم. انظر إلى شاشة الطابعة.", "Done. Look at the printer's screen."); "removed" -> true to tr("أُزيلت طبقة، ورجعت واجهة Creality.", "Removed. Creality's interface is back.")
        "model" -> false to tr("هذه ليست Ender-3 V3 KE. لم يتغير فيها شيء.", "This is not an Ender-3 V3 KE. Nothing on it was changed."); "busy" -> false to tr("الطابعة تطبع أو متوقفة مؤقتاً. انتظر حتى تنتهي.", "The printer is printing or paused. Wait until it is done.")
        "moonraker" -> false to tr("لا يعمل Moonraker على الطابعة، وواجهة طبقة تحتاجه.", "Moonraker does not run on the printer, and Tabaqa Screen needs it."); "space" -> false to tr("لا توجد مساحة كافية في الطابعة.", "There is not enough room on the printer.")
        "damaged" -> false to tr("وصل الملف ناقصاً. لم يتغير شيء، حاول مرة أخرى.", "The file arrived damaged. Nothing was changed, try again."); "failed" -> false to tr("لم تعمل طبقة على هذه الطابعة، فرجعت واجهة Creality.", "Tabaqa did not run on this printer, so Creality's interface is back.")
        "absent" -> false to tr("طبقة غير مثبتة على هذه الطابعة.", "Tabaqa is not on this printer."); else -> false to tr("لم تكتمل العملية. افحص الطابعة مرة أخرى.", "It did not finish. Check the printer again.") }
    private fun work(first: Step, f: suspend CoroutineScope.() -> Unit) { if (busy) return; step = first; word = null; sent = 0f
        scope.launch { try { withContext(Dispatchers.IO, f) } catch (e: CancellationException) { throw e } catch (e: Refused) { word = false to e.message!! } catch (_: Exception) { word = false to tr("انقطع الاتصال بالطابعة. افحصها مرة أخرى.", "The connection to the printer broke. Check it again.") }; step = Step.IDLE } }

    private fun Session.look() = read(run("sh -s check", asset("setup.sh")))
    fun check(h: String, pass: String) = work(Step.CHECKING) { facts = null; host = h; val s = open(h, pass); try { val f = s.look(); facts = f; if (f["end"] != "ok") word = means(f["end"]) } finally { s.disconnect() } }

    fun change(pass: String, remove: Boolean) = work(if (remove) Step.WORKING else Step.SENDING) {
        val dir = "/usr/data/tabaqa-new"; val log = "/tmp/tabaqa-setup.log"; var s = open(host, pass)
        try {
            val data = asset("bundle"); val sum = MessageDigest.getInstance("SHA-256").digest(data).joinToString("") { "%02x".format(it) }
            if (!remove) { val f = s.look(); if (f["end"] != "ok" || f["state"] in listOf("printing", "paused")) { word = means(if (f["end"] == "ok") "busy" else f["end"]); return@work } } // before sending anything to a busy printer
            if ("ready" !in s.run("rm -rf $dir $log; mkdir -p $dir && cat > $dir/b.tar && [ \$(sha256sum < $dir/b.tar | cut -d' ' -f1) = $sum ] && tar xf $dir/b.tar -C $dir && echo ready", data) { sent = it }) { word = means("damaged"); s.run("rm -rf $dir"); return@work }
            step = Step.WORKING; s.run("setsid sh $dir/tabaqa/setup.sh ${if (remove) "remove" else "install"} ${if (arabic) "ar" else "en"} </dev/null >$log 2>&1 &")
            var end: String? = null; val until = System.nanoTime() + 100_000_000_000
            while (end == null && System.nanoTime() < until) { delay(1200); try { end = read(s.run("cat $log"))["end"] } catch (_: Exception) { s.disconnect(); delay(1500); try { s = open(host, pass) } catch (_: IOException) {} } }
            word = means(end); if (end != null) s.run("rm -rf $dir $log")
            try { facts = s.look() } catch (_: Exception) {}
        } finally { s.disconnect() }
    }
}

@Composable fun ScreenPage(app: TabaqaApp, done: () -> Unit) { BackHandler(onBack = done); val w = app.screen; val c = LocalContext.current; val found = remember { mutableStateListOf<Printer>() }; var part by remember { mutableFloatStateOf(0f) }; var looking by remember { mutableStateOf(false) }; var turn by remember { mutableIntStateOf(0) }
    var host by remember { mutableStateOf(w.host.ifEmpty { app.store.printers.firstOrNull { it.id == app.store.current }?.host ?: "" }) }; var pass by remember { mutableStateOf("") }; var show by remember { mutableStateOf(false) }; var read by remember { mutableStateOf(false) }; var drop by remember { mutableStateOf(false) }
    val at = address(host).substringBefore(':'); val same = w.host == at
    LaunchedEffect(turn) { looking = true; found.clear(); try { Moonraker.scan(c.getSystemService(ConnectivityManager::class.java), { part = it }) { x -> if (app.store.printers.none { it.host == x.host }) found.add(x); if (host.isBlank()) host = x.host } } catch (e: CancellationException) { throw e } catch (_: Exception) {}; looking = false }
    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(16.dp), Arrangement.spacedBy(14.dp)) {
        Text(tr("واجهة طبقة لشاشة الطابعة", "Tabaqa for the printer's screen"), style = MaterialTheme.typography.headlineSmall)
        Text(tr("واجهة عربية وإنجليزية بدل واجهة Creality، لطابعة Ender-3 V3 KE فقط. يرسلها الجوال ويثبتها، وتستطيع إزالتها من هنا.", "An Arabic and English interface in place of Creality's, only for the Ender-3 V3 KE. The phone sends and installs it, and can take it off again."), color = soft)
        Panel(tr("الطابعة", "Printer")) {
            (app.store.printers + found).distinctBy { it.host }.forEach { p -> Row(Modifier.fillMaxWidth().selectable(at == p.host, !w.busy, Role.RadioButton) { host = p.host; w.forget() }.heightIn(min = 48.dp), verticalAlignment = Alignment.CenterVertically) { RadioButton(at == p.host, null); Spacer(Modifier.width(12.dp)); Column { Text(p.name); Ltr { Text(p.host, color = soft, style = MaterialTheme.typography.bodySmall) } } } }
            if (looking) Column { LinearProgressIndicator({ part }, Modifier.fillMaxWidth()); Text(tr("أبحث في شبكتك", "Searching your network"), color = soft, style = MaterialTheme.typography.bodySmall) } else TextButton({ turn++ }, enabled = !w.busy) { Text(tr("بحث من جديد", "Search again")) }
            OutlinedTextField(host, { host = it; w.forget() }, Modifier.fillMaxWidth(), enabled = !w.busy, label = { Text(tr("أو اكتب عنوان IP", "Or type the IP address")) }, placeholder = { Text("192.168.1.50") }, singleLine = true, textStyle = LocalTextStyle.current.copy(textDirection = TextDirection.Ltr), keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri))
            OutlinedTextField(pass, { pass = it }, Modifier.fillMaxWidth(), enabled = !w.busy, label = { Text(tr("كلمة سر root", "root password")) }, supportingText = { Text(tr("اتركها فارغة إن لم تغيّرها. لا يحفظها التطبيق.", "Leave it empty if you never changed it. The app does not keep it.")) }, singleLine = true, textStyle = LocalTextStyle.current.copy(textDirection = TextDirection.Ltr), visualTransformation = if (show) VisualTransformation.None else PasswordVisualTransformation(), keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password), trailingIcon = { IconButton({ show = !show }) { Icon(if (show) Icons.Rounded.VisibilityOff else Icons.Rounded.Visibility, tr("إظهار كلمة السر", "Show the password")) } })
            FilledTonalButton({ w.check(at, pass) }, Modifier.fillMaxWidth().height(50.dp), enabled = !w.busy && at.isNotBlank()) { Text(if (w.step == ScreenSetup.Step.CHECKING) tr("أفحص الطابعة", "Checking") else tr("فحص الطابعة", "Check the printer")) }
        }
        if (w.busy && w.step != ScreenSetup.Step.CHECKING) Panel { Text(if (w.step == ScreenSetup.Step.SENDING) tr("أرسل الواجهة إلى الطابعة", "Sending it to the printer") else tr("الطابعة تكمل العمل. لا تطفئها.", "The printer is working. Do not switch it off.")); if (w.step == ScreenSetup.Step.SENDING) LinearProgressIndicator({ w.sent }, Modifier.fillMaxWidth()) else LinearProgressIndicator(Modifier.fillMaxWidth()) }
        w.word?.let { (good, t) -> Note(t, !good) }
        val f = w.facts; if (f != null && same && f["end"] == "ok") { val has = f["installed"].orEmpty()
            Panel("Ender-3 V3 KE") { Text(tr("نظام الطابعة ${f["firmware"]}", "Printer firmware ${f["firmware"]}"), color = soft); Text(if (has.isEmpty()) tr("طبقة غير مثبتة عليها.", "Tabaqa is not on it.") else tr("المثبتة عليها: \u2066$has\u2069", "On it now: $has")); if (!w.busy) Text(tr("الموجودة في التطبيق: \u2066${w.offers}\u2069", "In this app: ${w.offers}")) }
            Panel(tr("نسخة تجريبية (Beta)", "Beta version")) { Text(tr("جُرّبت على طابعة واحدة فقط، وقد تجد فيها أخطاء. خذ نسخة احتياطية من إعداداتك، وابق قرب الطابعة وأنت تجرّبها. الاستخدام على مسؤوليتك وبلا ضمان. لا يتغير أي ملف من ملفات Creality، وترجع واجهتها عند الإزالة.", "Tried on a single printer only; expect mistakes. Back up your settings and stay near the printer while you try it. At your own risk, without warranty. None of Creality's files is changed, and its interface returns when you remove this one."))
                Row(Modifier.fillMaxWidth().toggleable(read, !w.busy, Role.Checkbox) { read = it }.heightIn(min = 48.dp), verticalAlignment = Alignment.CenterVertically) { Checkbox(read, null); Spacer(Modifier.width(12.dp)); Text(tr("قرأت التنبيه وأوافق", "I have read this and agree")) }
                Button({ w.change(pass, false) }, Modifier.fillMaxWidth().height(54.dp), enabled = read && !w.busy) { Text(when { has.isEmpty() -> tr("تثبيت على الطابعة", "Install on the printer"); has == w.offers -> tr("تثبيت من جديد", "Install again"); else -> tr("تحديث", "Update") }) }
                if (has.isNotEmpty()) OutlinedButton({ drop = true }, Modifier.fillMaxWidth().height(50.dp), enabled = !w.busy) { Text(tr("إزالة وإرجاع واجهة Creality", "Remove, back to Creality's")) } } }
        Panel(tr("قبل أن تبدأ", "Before you start")) { Text(tr("1. من شاشة الطابعة: الإعدادات، ثم Root account information، ووافق على تفعيل Root.\n2. يجب أن يكون Moonraker مثبتاً على الطابعة.\n3. الجوال والطابعة على نفس الواي فاي، والطابعة لا تطبع.", "1. On the printer's screen: Settings, then Root account information, and agree to turn Root on.\n2. Moonraker must be installed on the printer.\n3. Phone and printer on the same Wi-Fi, and the printer not printing."), color = soft) }
    }
    if (drop) Ask(tr("إزالة طبقة من الطابعة؟", "Remove Tabaqa from the printer?"), tr("ترجع واجهة Creality إلى الشاشة. ملفات الطباعة وإعدادات Klipper تبقى كما هي.", "Creality's interface returns to the screen. Your print files and Klipper settings stay as they are."), tr("إزالة", "Remove"), true, { drop = false }) { w.change(pass, true) }
}
