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
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInParent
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

/** Gets a printer ready over SSH: Moonraker if it has none, Tabaqa on its screen, a password of one's own. The work on the printer is done by its own setup.sh, which goes on even if the phone drops out; here it is only sent, started and followed. */
class ScreenSetup(private val app: TabaqaApp) {
    enum class Step { IDLE, CHECKING, SENDING, WORKING, PASSWORD }
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)
    var step by mutableStateOf(Step.IDLE); private set
    var sent by mutableFloatStateOf(0f); private set
    /** What the printer is at while WORKING: "download 43", "unpack", "update", "place", "start", "tabaqa". */
    var stage by mutableStateOf(""); private set
    /** It still has the password every new printer has. */
    var stock by mutableStateOf(false); private set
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
    private fun open(host: String, pass: String): Session = JSch().getSession("root", host.substringBefore(':'), if (BuildConfig.DEBUG) host.substringAfter(':', "22").toInt() else 22).apply {
        setPassword(pass.ifEmpty { STOCK }) // what Creality's own Root page shows for every printer
        setConfig("StrictHostKeyChecking", "no"); setConfig("PreferredAuthentications", "password,keyboard-interactive"); setServerAliveInterval(5000); timeout = 20_000
        setSocketFactory(object : SocketFactory { override fun createSocket(h: String, p: Int) = SmallPackets.createSocket().apply { connect(InetSocketAddress(h, p), 7000) }; override fun getInputStream(s: Socket) = s.getInputStream(); override fun getOutputStream(s: Socket) = s.getOutputStream() })
        try { connect(12_000) } catch (e: JSchException) {
            throw Refused(if ("auth" in (e.message ?: "").lowercase()) tr("كلمة السر غير صحيحة. إن لم تغيّرها يوماً فاترك الخانة فارغة، أو انظر صفحة Root في إعدادات الطابعة.", "Wrong password. If you never changed it, leave the field empty, or look at the Root page in the printer's settings.")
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
        "moonraker" -> false to tr("لا يعمل Moonraker على الطابعة، وواجهة طبقة تحتاجه.", "Moonraker does not run on the printer, and Tabaqa Screen needs it."); "ready" -> true to tr("تم تثبيت Moonraker، والطابعة جاهزة للمتابعة من جوالك.", "Moonraker is installed. You can follow the printer from your phone now.")
        "internet" -> false to tr("لم تستطع الطابعة تنزيل Moonraker. تأكد أن الواي فاي الذي عليه الطابعة فيه إنترنت، ثم حاول مرة أخرى. لم يتغير شيء.", "The printer could not download Moonraker. Check that its Wi-Fi has internet, then try again. Nothing was changed.")
        "silent" -> false to tr("لا يرد Moonraker على الطابعة. أطفئها ثم شغلها، وافحصها بعد دقيقتين.", "Moonraker does not answer on the printer. Switch it off and on, and check it again after two minutes.")
        "space" -> false to tr("لا توجد مساحة كافية في الطابعة.", "There is not enough room on the printer.")
        "damaged" -> false to tr("وصل الملف ناقصاً. لم يتغير شيء، حاول مرة أخرى.", "The file arrived damaged. Nothing was changed, try again."); "failed" -> false to tr("لم تعمل طبقة على هذه الطابعة، فرجعت واجهة Creality.", "Tabaqa did not run on this printer, so Creality's interface is back.")
        "absent" -> false to tr("طبقة غير مثبتة على هذه الطابعة.", "Tabaqa is not on this printer."); else -> false to tr("لم تكتمل العملية. افحص الطابعة مرة أخرى.", "It did not finish. Check the printer again.") }
    private fun work(first: Step, f: suspend CoroutineScope.() -> Unit) { if (busy) return; step = first; word = null; sent = 0f
        scope.launch { try { withContext(Dispatchers.IO, f) } catch (e: CancellationException) { throw e } catch (e: Refused) { word = false to e.message!! } catch (_: Exception) { word = false to tr("انقطع الاتصال بالطابعة. افحصها مرة أخرى.", "The connection to the printer broke. Check it again.") }; step = Step.IDLE } }

    private val dir = "/usr/data/tabaqa-new"; private val log = "/tmp/tabaqa-setup.log"
    /** Asks the printer; "going" if an earlier installation is still at work there, for instance after the app was closed. */
    private fun Session.look() = read(run("ps w | grep -q '[t]abaqa-new/tabaqa/setup.sh' && echo going=1; sh -s check", asset("setup.sh")))
    fun check(h: String, pass: String) = work(Step.CHECKING) { facts = null; host = h; val s = open(h, pass)
        try { stock = pass.isEmpty() || pass == STOCK; val f = s.look(); if (f["going"] != null) { follow(s, pass); return@work }; facts = f; if (f["end"] !in listOf("ok", "moonraker")) word = means(f["end"]) } finally { s.disconnect() } }

    /** Waits for the printer's own script to end. The phone may lose the printer meanwhile; the script does not mind. */
    private suspend fun follow(first: Session, pass: String) { var s = first; step = Step.WORKING; stage = ""; var end: String? = null; val until = System.nanoTime() + 1_500_000_000_000
        try {
            while (end == null && System.nanoTime() < until) { delay(1200); try { val f = read(s.run("tail -n 40 $log")); stage = f["step"] ?: stage; end = f["end"] ?: if (s.run("ps w | grep '[t]abaqa-new/tabaqa/setup.sh'").isBlank()) read(s.run("tail -n 5 $log"))["end"] ?: "cut" else null } catch (_: Exception) { s.disconnect(); delay(1500); try { s = open(host, pass) } catch (_: IOException) {} } }
            word = means(end); if (end != null) s.run("rm -rf $dir $log")
            try { facts = s.look() } catch (_: Exception) {}
        } finally { if (s !== first) s.disconnect() } }

    /** [what]: install (Tabaqa, and Moonraker first if there is none), moonraker (only that) or remove. */
    fun change(pass: String, what: String) = work(if (what == "remove") Step.WORKING else Step.SENDING) { stage = ""
        val s = open(host, pass)
        try {
            val data = asset("bundle"); val sum = MessageDigest.getInstance("SHA-256").digest(data).joinToString("") { "%02x".format(it) }
            val f = s.look(); if (f["going"] != null) { follow(s, pass); return@work }
            val bad = when { f["end"] == "moonraker" -> if (what == "remove") "moonraker" else null; f["end"] != "ok" -> f["end"]; f["state"] in listOf("printing", "paused") -> "busy"; else -> null }; if (bad != null) { word = means(bad); return@work } // before sending anything to a busy printer
            if ("ready" !in s.run("rm -rf $dir $log; mkdir -p $dir && cat > $dir/b.tar && [ \$(sha256sum < $dir/b.tar | cut -d' ' -f1) = $sum ] && tar xf $dir/b.tar -C $dir && echo ready", data) { sent = it }) { word = means("damaged"); s.run("rm -rf $dir"); return@work }
            s.run("NOW=${System.currentTimeMillis() / 1000} setsid sh $dir/tabaqa/setup.sh $what ${if (arabic) "ar" else "en"} </dev/null >$log 2>&1 &"); follow(s, pass)
        } finally { s.disconnect() }
    }

    /** Gives root a new password, then logs in with it: only that proves it. The app keeps neither. */
    fun password(old: String, new: String, done: () -> Unit) = work(Step.PASSWORD) {
        val s = open(host, old); try { s.run("passwd -a sha256 root >/dev/null 2>&1; sync", "$new\n$new\n".toByteArray()) } finally { s.disconnect() } // over the connection's input: a command line can be seen by others
        try { open(host, new).disconnect(); stock = false; withContext(Dispatchers.Main) { done() }; word = true to tr("تغيرت كلمة السر، وجربتها فعملت. اكتبها الآن في مكان آمن.", "The password is changed, and I tried it: it works. Write it down somewhere safe now.") }
        catch (_: Refused) { word = false to try { open(host, old).disconnect(); tr("لم تتغير كلمة السر. القديمة ما زالت تعمل.", "The password was not changed. The old one still works.") } catch (_: Refused) { tr("لم أستطع التأكد من كلمة السر. افحص الطابعة بالجديدة، ثم بالقديمة.", "I could not make sure of the password. Check the printer with the new one, then with the old one.") } }
    }
}
private const val STOCK = "Creality2023"
/** Whether a password can be typed on any keyboard and is long enough; else what is wrong with it. */
internal fun weak(p: String) = when { p.isEmpty() -> null; p.any { it !in '!'..'~' } -> tr("حروف إنجليزية وأرقام ورموز فقط، بلا مسافات", "Only English letters, digits and signs, without spaces"); p.length < 8 -> tr("8 خانات على الأقل", "At least 8 characters"); else -> null }

@Composable private fun Secret(v: String, on: (String) -> Unit, label: String, help: String?, bad: Boolean, enabled: Boolean) { var show by remember { mutableStateOf(false) }
    OutlinedTextField(v, on, Modifier.fillMaxWidth(), enabled = enabled, isError = bad, label = { Text(label) }, supportingText = help?.let { { Text(it) } }, singleLine = true, textStyle = LocalTextStyle.current.copy(textDirection = TextDirection.Ltr), visualTransformation = if (show) VisualTransformation.None else PasswordVisualTransformation(), keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password), trailingIcon = { IconButton({ show = !show }) { Icon(if (show) Icons.Rounded.VisibilityOff else Icons.Rounded.Visibility, tr("إظهار كلمة السر", "Show the password")) } }) }

@Composable private fun Guide() = Panel(tr("طابعة جديدة؟ ابدأ من هنا", "A new printer? Start here")) {
    listOf(tr("على شاشة الطابعة، افتح الإعدادات واتصل بنفس الواي فاي الذي عليه جوالك.", "On the printer's screen, open Settings and join the same Wi-Fi as your phone."),
        tr("في الإعدادات افتح Root account information. ضع علامة الموافقة، وانتظر نحو 30 ثانية، ثم اضغط OK. هذا يسمح للتطبيق بالتثبيت.", "In Settings open Root account information. Tick the box to agree, wait about 30 seconds, then press OK. This lets the app install things."),
        tr("اترك الطابعة تعمل من غير طباعة.", "Leave the printer on, and not printing."),
        tr("اختر الطابعة هنا في الأسفل واضغط «فحص الطابعة». الباقي على التطبيق: ينزّل Moonraker ويثبته، ثم يضع واجهة طبقة على الشاشة.", "Choose the printer below and press “Check the printer”. The app does the rest: it downloads and installs Moonraker, then puts Tabaqa on the screen.")
    ).forEachIndexed { i, t -> Row { Text("${i + 1}", Modifier.width(26.dp), color = MaterialTheme.colorScheme.primary, style = MaterialTheme.typography.titleMedium); Text(t) } } }

@Composable fun ScreenPage(app: TabaqaApp, done: () -> Unit) { BackHandler(onBack = done); val w = app.screen; val c = LocalContext.current; val found = remember { mutableStateListOf<Printer>() }; var part by remember { mutableFloatStateOf(0f) }; var looking by remember { mutableStateOf(false) }; var turn by remember { mutableIntStateOf(0) }
    var host by remember { mutableStateOf(w.host.ifEmpty { app.store.printers.firstOrNull { it.id == app.store.current }?.host ?: "" }) }; var pass by remember { mutableStateOf("") }; var read by remember { mutableStateOf(false) }; var drop by remember { mutableStateOf(false) }; var new by remember { mutableStateOf("") }; var again by remember { mutableStateOf("") }
    val first = remember { app.store.printers.isEmpty() }; val at = address(host).let { if (BuildConfig.DEBUG && it.endsWith(":2222")) it else it.substringBefore(':') }; val same = w.host == at
    LaunchedEffect(turn) { looking = true; found.clear(); try { Moonraker.scan(c.getSystemService(ConnectivityManager::class.java), { part = it }, true) { x -> if (app.store.printers.none { it.host == x.host }) found.add(x); if (host.isBlank()) host = x.host } } catch (e: CancellationException) { throw e } catch (_: Exception) {}; looking = false }
    val scroll = rememberScrollState(); var results by remember { mutableIntStateOf(0) }
    LaunchedEffect(w.step) { if (results > 0 && w.step != ScreenSetup.Step.CHECKING && (w.busy || w.word != null || w.facts != null)) { delay(150); scroll.animateScrollTo(results) } } // what happened is below the form
    Column(Modifier.fillMaxSize().verticalScroll(scroll).padding(16.dp), Arrangement.spacedBy(14.dp)) {
        Text(tr("تجهيز الطابعة وشاشتها", "Printer setup and its screen"), style = MaterialTheme.typography.headlineSmall)
        Text(tr("لطابعة Ender-3 V3 KE فقط. يثبت التطبيق عليها ما تحتاجه المتابعة، ويضع على شاشتها واجهة طبقة بالعربية والإنجليزية بدل واجهة Creality. وتستطيع إزالة الواجهة من هنا.", "Only for the Ender-3 V3 KE. The app installs what monitoring needs, and puts Tabaqa, in Arabic and English, on its screen in place of Creality's interface. You can take the interface off again here."), color = soft)
        if (first) Guide()
        Panel(tr("الطابعة", "Printer")) {
            (app.store.printers + found).distinctBy { it.host }.forEach { p -> Row(Modifier.fillMaxWidth().selectable(at == p.host, !w.busy, Role.RadioButton) { host = p.host; w.forget() }.heightIn(min = 48.dp), verticalAlignment = Alignment.CenterVertically) { RadioButton(at == p.host, null); Spacer(Modifier.width(12.dp)); Column { Text(p.name); Ltr { Text(p.host, color = soft, style = MaterialTheme.typography.bodySmall) } } } }
            Box(Modifier.height(52.dp), Alignment.CenterStart) { if (looking) Column { LinearProgressIndicator({ part }, Modifier.fillMaxWidth()); Text(tr("أبحث في شبكتك", "Searching your network"), color = soft, style = MaterialTheme.typography.bodySmall) } else TextButton({ turn++ }, enabled = !w.busy) { Text(tr("بحث من جديد", "Search again")) } } // one height: the fields below must not move under a finger
            OutlinedTextField(host, { host = it; w.forget() }, Modifier.fillMaxWidth(), enabled = !w.busy, label = { Text(tr("أو اكتب عنوان IP", "Or type the IP address")) }, placeholder = { Text("192.168.1.50") }, singleLine = true, textStyle = LocalTextStyle.current.copy(textDirection = TextDirection.Ltr), keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri))
            Secret(pass, { pass = it }, tr("كلمة سر root", "root password"), tr("اتركها فارغة إن لم تغيّرها. لا يحفظها التطبيق.", "Leave it empty if you never changed it. The app does not keep it."), false, !w.busy)
            FilledTonalButton({ w.check(at, pass) }, Modifier.fillMaxWidth().height(50.dp), enabled = !w.busy && at.isNotBlank()) { Text(if (w.step == ScreenSetup.Step.CHECKING) tr("أفحص الطابعة", "Checking") else tr("فحص الطابعة", "Check the printer")) }
        }
        Spacer(Modifier.onGloballyPositioned { results = it.positionInParent().y.toInt() })
        if (w.busy && w.step != ScreenSetup.Step.CHECKING) Panel { val down = w.stage.substringAfter("download ", "").toIntOrNull()
            Text(when { w.step == ScreenSetup.Step.PASSWORD -> tr("أغيّر كلمة السر وأجربها", "Changing the password and trying it"); w.step == ScreenSetup.Step.SENDING -> tr("أرسل الملفات إلى الطابعة", "Sending the files to the printer"); down != null -> tr("الطابعة تنزّل Moonraker: اكتمل $down%", "The printer is downloading Moonraker, $down%"); w.stage == "unpack" -> tr("تفك الطابعة ملفات Moonraker", "Unpacking Moonraker"); w.stage == "update" -> tr("تجلب الطابعة آخر نسخة مجرّبة من Moonraker", "Getting the tried version of Moonraker"); w.stage == "place" || w.stage == "start" -> tr("تشغّل الطابعة Moonraker لأول مرة. قد يأخذ دقيقتين.", "Starting Moonraker for the first time. This can take two minutes."); w.stage == "tabaqa" -> tr("أضع واجهة طبقة على الشاشة", "Putting Tabaqa on the screen"); else -> tr("الطابعة تعمل على ذلك", "The printer is working on it") })
            val p = if (w.step == ScreenSetup.Step.SENDING) w.sent else down?.div(100f); if (p != null) LinearProgressIndicator({ p }, Modifier.fillMaxWidth()) else LinearProgressIndicator(Modifier.fillMaxWidth())
            if (w.step != ScreenSetup.Step.PASSWORD) Text(tr("لا تطفئ الطابعة ولا تبدأ طباعة حتى ينتهي.", "Do not switch the printer off or start a print until this is done."), color = soft, style = MaterialTheme.typography.bodySmall) }
        w.word?.let { (good, t) -> Note(t, !good) }
        val f = w.facts; if (f != null && same && (f["end"] == "ok" || f["end"] == "moonraker")) { val has = f["installed"].orEmpty(); val bare = f["end"] == "moonraker"
            if (!bare && app.store.printers.none { it.host == at }) Button({ val p = Printer(java.util.UUID.randomUUID().toString(), "Ender-3 V3 KE", at); app.store.put(p); app.store.use(p.id); done() }, Modifier.fillMaxWidth().height(54.dp), enabled = !w.busy) { Text(tr("إضافة الطابعة إلى التطبيق", "Add this printer to the app")) }
            Panel("Ender-3 V3 KE") { Text(tr("نظام الطابعة ${f["firmware"]}", "Printer firmware ${f["firmware"]}"), color = soft)
                Text(if (bare) tr("ليس عليها Moonraker بعد، أو أنه لا يعمل. سأجهزه أولاً: تنزله الطابعة بنفسها من مصدره على الإنترنت، نحو 25 م.ب، وتتأكد من سلامته. يأخذ بضع دقائق.", "It has no Moonraker yet, or it is not running. That comes first: the printer downloads it from its source on the internet, about 25 MB, and checks it. It takes a few minutes.") else tr("Moonraker يعمل عليها.", "Moonraker is running on it."))
                if (bare) Text(tr("Moonraker برنامج حر (GPL-3.0) من Arksine، ومجهز لهذه الطابعات من Creality Helper Script لـ Guilouz.", "Moonraker is free software (GPL-3.0) by Arksine, packed for these printers by Guilouz's Creality Helper Script."), color = soft, style = MaterialTheme.typography.bodySmall)
                Text(if (has.isEmpty()) tr("طبقة غير مثبتة عليها.", "Tabaqa is not on it.") else tr("المثبتة عليها: \u2066$has\u2069", "On it now: $has")); if (!w.busy) Text(tr("الموجودة في التطبيق: \u2066${w.offers}\u2069", "In this app: ${w.offers}")) }
            Panel(tr("نسخة تجريبية (Beta)", "Beta version")) { Text(tr("جُرّبت على طابعة واحدة فقط، وقد تجد فيها أخطاء. خذ نسخة احتياطية من إعداداتك، وابق قرب الطابعة وأنت تجرّبها. الاستخدام على مسؤوليتك وبلا ضمان. لا يتغير أي ملف من ملفات Creality، وترجع واجهتها عند الإزالة.", "Tried on a single printer only; expect mistakes. Back up your settings and stay near the printer while you try it. At your own risk, without warranty. None of Creality's files is changed, and its interface returns when you remove this one."))
                Row(Modifier.fillMaxWidth().toggleable(read, !w.busy, Role.Checkbox) { read = it }.heightIn(min = 48.dp), verticalAlignment = Alignment.CenterVertically) { Checkbox(read, null); Spacer(Modifier.width(12.dp)); Text(tr("قرأت التنبيه وأوافق", "I have read this and agree")) }
                Button({ w.change(pass, "install") }, Modifier.fillMaxWidth().height(54.dp), enabled = read && !w.busy) { Text(when { bare -> tr("تجهيز الطابعة تلقائياً", "Set the printer up automatically"); has.isEmpty() -> tr("تثبيت على الطابعة", "Install on the printer"); has == w.offers -> tr("تثبيت من جديد", "Install again"); else -> tr("تحديث", "Update") }) }
                if (bare) OutlinedButton({ w.change(pass, "moonraker") }, Modifier.fillMaxWidth().height(50.dp), enabled = read && !w.busy) { Text(tr("Moonraker فقط، من غير تغيير الشاشة", "Only Moonraker, leave the screen as it is")) }
                if (has.isNotEmpty() && !bare) OutlinedButton({ drop = true }, Modifier.fillMaxWidth().height(50.dp), enabled = !w.busy) { Text(tr("إزالة وإرجاع واجهة Creality", "Remove, back to Creality's")) } }
            Panel(tr("كلمة سر الطابعة", "The printer's password")) { Text(if (w.stock) tr("كلمة سر طابعتك هي الأصلية، وهي نفسها في كل الطابعات ومعروفة للجميع. غيّرها حتى لا يتحكم بها غيرك.", "Your printer has the original password, the same on every printer and known to all. Change it so that nobody else can control yours.") else tr("هذه كلمة سر الإدارة (SSH، المستخدم root).", "This is the password for managing it (SSH, user root)."), color = soft)
                Secret(new, { new = it }, tr("كلمة السر الجديدة", "New password"), weak(new), weak(new) != null, !w.busy)
                Secret(again, { again = it }, tr("كلمة السر الجديدة مرة أخرى", "The new password again"), if (again.isNotEmpty() && again != new) tr("ليست مثل الأولى", "Not the same as the first") else null, again.isNotEmpty() && again != new, !w.busy)
                Text(tr("لا يحفظها التطبيق ولا يستطيع استرجاعها. إن نسيتها فإعادة ضبط المصنع من شاشة الطابعة ترجع الأصلية، لكنها تمسح كل ما ثبّته.", "The app does not keep it and cannot get it back. If you forget it, a factory reset on the printer's screen brings the original back, but wipes everything you installed."), color = soft, style = MaterialTheme.typography.bodySmall)
                FilledTonalButton({ w.password(pass, new) { pass = new; new = ""; again = "" } }, Modifier.fillMaxWidth().height(50.dp), enabled = !w.busy && new.isNotEmpty() && weak(new) == null && again == new) { Text(tr("تغيير كلمة السر", "Change the password")) } } }
        if (!first) Guide()
    }
    if (drop) Ask(tr("إزالة طبقة من الطابعة؟", "Remove Tabaqa from the printer?"), tr("ترجع واجهة Creality إلى الشاشة. ملفات الطباعة وإعدادات Klipper تبقى كما هي.", "Creality's interface returns to the screen. Your print files and Klipper settings stay as they are."), tr("إزالة", "Remove"), true, { drop = false }) { w.change(pass, "remove") }
}
