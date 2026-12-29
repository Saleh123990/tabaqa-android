package app.tabaqa

import android.graphics.Bitmap
import androidx.compose.foundation.*
import androidx.compose.foundation.gestures.detectTransformGestures
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.*
import androidx.compose.ui.graphics.*
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.*
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import kotlinx.coroutines.*
import androidx.lifecycle.repeatOnLifecycle
import java.io.IOException
import kotlin.math.*

/** Runs a printer command and shows what went wrong, if anything. */
class Runner(val m: Moonraker, private val say: (String) -> Unit) { operator fun invoke(f: suspend Moonraker.() -> Unit) { m.scope.launch { try { m.f() } catch (e: IOException) { say(e.message ?: "") } } } }

@Composable fun Monitor(app: TabaqaApp, m: Moonraker, say: (String) -> Unit) {
    val s = m.s; val run = remember(m) { Runner(m, say) }; var stop by remember { mutableStateOf(false) }; var halt by remember { mutableStateOf(false) }
    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal = 16.dp).padding(bottom = 24.dp), Arrangement.spacedBy(14.dp)) {
        if (m.link == Moonraker.Link.OFFLINE) { Note(m.error.ifEmpty { tr("لا أصل إلى الطابعة. تأكد أنها تعمل وأنك على نفس الشبكة.", "Cannot reach the printer. Check that it is on and on the same network.") }, true, tr("حاول الآن", "Try now")) { m.retry() }; Moved(app, m) }
        if (m.link == Moonraker.Link.ONLINE && s.klippy.isNotEmpty() && s.klippy != "ready") Note(if (s.klippy == "startup") tr("الطابعة تبدأ التشغيل", "The printer is starting") else s.message.lineSequence().firstOrNull { it.isNotBlank() && it.trim() != "Printer is ready" } ?: tr("Klipper متوقف", "Klipper is stopped"), s.klippy != "startup", if (s.klippy == "startup") null else tr("إعادة تشغيل", "Restart")) { run { call("printer.firmware_restart") } }
        if (s.filament == false) Note(tr("لا يوجد فتيل في الحساس", "The sensor sees no filament"), true)
        Stage(m)
        if (s.active || s.state == "complete" && s.file.isNotEmpty()) Job(m, run) { stop = true }
        Heat(m, run)
        if (s.active) Tune(s, run)
        if (s.active && s.objects.size > 1) Objects(s, run)
        if (!s.active) Move(s, run)
        if (m.link == Moonraker.Link.ONLINE) Panel { Row(verticalAlignment = Alignment.CenterVertically) { Column(Modifier.weight(1f)) { Text(tr("تصوير متتابع", "Timelapse"), style = MaterialTheme.typography.titleMedium)
            Text(when { app.lapse.making -> tr("أصنع الفيديو", "Making the video"); app.lapse.count > 0 -> tr("التقطت ${app.lapse.count} صورة. أبقِ الجوال متصلاً حتى تنتهي الطباعة.", "${app.lapse.count} pictures so far. Keep the phone connected until the print ends."); else -> tr("صورة من الكاميرا عند كل طبقة، ثم فيديو في معرض الجوال بعد انتهاء الطباعة.", "A camera picture at every layer, then a video in your gallery when the print ends.") }, color = soft, style = MaterialTheme.typography.bodySmall) }; Spacer(Modifier.width(12.dp)); Switch(app.store.lapse, { app.store.lapse = it }) } }
        Extras(m, run) { halt = true }
    }
    if (stop) Ask(tr("إلغاء الطباعة؟", "Cancel the print?"), tr("تتوقف الطباعة نهائياً ولا يمكن إكمالها.", "The print ends here and cannot be continued."), tr("إلغاء الطباعة", "Cancel print"), true, { stop = false }) { run { call("printer.print.cancel", timeout = 180_000) } }
    if (halt) Ask(tr("إيقاف طوارئ؟", "Emergency stop?"), tr("تنطفئ السخانات والمحركات فوراً، وتحتاج إعادة تشغيل بعدها.", "Heaters and motors switch off at once. The printer needs a restart afterwards."), tr("إيقاف الآن", "Stop now"), true, { halt = false }) { run { call("printer.emergency_stop") } }
}

/** The router may have given the printer a new address: look for it, and let the user choose. */
@Composable private fun Moved(app: TabaqaApp, m: Moonraker) { val scope = rememberCoroutineScope(); val c = androidx.compose.ui.platform.LocalContext.current; var part by remember(m) { mutableStateOf<Float?>(null) }; var none by remember(m) { mutableStateOf(false) }; val found = remember(m) { mutableStateListOf<Printer>() }
    found.forEach { x -> Panel { Row(verticalAlignment = Alignment.CenterVertically) { Column(Modifier.weight(1f)) { Text(x.name, style = MaterialTheme.typography.titleMedium); Ltr { Text(x.host, color = soft) } }; Button({ app.store.put(m.p.copy(host = x.host, port = x.port)) }) { Text(tr("هذه طابعتي", "This is mine")) } } } }
    if (none) Note(tr("لم ترد أي طابعة في الشبكة. تأكد أنها تعمل وظاهرة في الواي فاي.", "No printer answered on the network. Check that it is on and joined to the Wi-Fi."))
    val now = part; if (now != null) LinearProgressIndicator({ now }, Modifier.fillMaxWidth())
    else OutlinedButton({ part = 0f; none = false; found.clear(); scope.launch { try { Moonraker.scan(c.getSystemService(android.net.ConnectivityManager::class.java), { part = it }) { x -> if (app.store.printers.none { it.host == x.host && it.id != m.p.id }) found.add(x) } } finally { part = null }; none = found.isEmpty() } }, Modifier.fillMaxWidth()) { Icon(Icons.Rounded.Search, null); Spacer(Modifier.width(8.dp)); Text(tr("البحث عن عنوانها الجديد", "Look for its new address")) }
}

/** The camera, or the part itself growing layer by layer. */
@Composable private fun Stage(m: Moonraker) {
    var cams by remember(m) { mutableStateOf<List<Moonraker.Cam>>(emptyList()) }; var pick by remember(m) { mutableIntStateOf(0) }; var frame by remember(m) { mutableStateOf<Bitmap?>(null) }; var big by remember { mutableStateOf(false) }; var part by remember { mutableStateOf(false) }
    LaunchedEffect(m, m.link) { if (m.link == Moonraker.Link.ONLINE && cams.isEmpty()) try { cams = m.cameras() } catch (_: Exception) {} }
    val cam = cams.getOrNull(pick)
    val life = androidx.lifecycle.compose.LocalLifecycleOwner.current
    LaunchedEffect(m, cam, m.link, part) { if (cam != null && !part && m.link == Moonraker.Link.ONLINE) life.repeatOnLifecycle(androidx.lifecycle.Lifecycle.State.STARTED) { m.watch(cam) { frame = it } } }
    val s = m.s; val showCam = cam != null && !part
    if (!showCam && !s.active && m.thumb == null) return
    Row(Modifier.fillMaxWidth().height(IntrinsicSize.Min), Arrangement.spacedBy(12.dp)) {
        Box(Modifier.weight(1f).aspectRatio(4 / 3f).clip(MaterialTheme.shapes.large).background(if (showCam) Color(0xFF0D1226) else MaterialTheme.colorScheme.surfaceContainer)) {
            if (showCam) {
                val f = frame
                if (f != null) Cam(f, cam!!, Modifier.fillMaxSize().clickable(onClickLabel = tr("تكبير", "Enlarge")) { big = true }) else Column(Modifier.align(Alignment.Center), horizontalAlignment = Alignment.CenterHorizontally) { CircularProgressIndicator(Modifier.size(26.dp), GOLD, 3.dp); Spacer(Modifier.height(8.dp)); Text(tr("أفتح الكاميرا", "Opening the camera"), color = Color(0xFFB8C2E0), style = MaterialTheme.typography.bodySmall) }
            } else Growing(m.thumb, if (s.state == "complete") 1f else s.progress, Modifier.fillMaxSize().padding(14.dp))
            Row(Modifier.align(Alignment.BottomEnd).padding(8.dp), Arrangement.spacedBy(6.dp)) {
                if (showCam && cams.size > 1) Chip(Icons.Rounded.Cameraswitch, tr("كاميرا أخرى", "Other camera")) { frame = null; pick = (pick + 1) % cams.size }
                if (cam != null && (s.active || m.thumb != null)) Chip(if (part) Icons.Rounded.Videocam else Icons.Rounded.Layers, if (part) tr("الكاميرا", "Camera") else tr("القطعة", "Part")) { part = !part }
            }
        }
        if (s.active) Rail(if (s.layers > 0) s.layer.toFloat() / s.layers else s.progress, Modifier.width(30.dp).fillMaxHeight())
    }
    if (big && frame != null && cam != null) Dialog({ big = false }, DialogProperties(usePlatformDefaultWidth = false)) { Box(Modifier.fillMaxSize().background(Color.Black).clickable { big = false }) { Zoom(frame!!, cam) } }
}
@Composable private fun Chip(i: androidx.compose.ui.graphics.vector.ImageVector, t: String, on: () -> Unit) = Box(Modifier.size(44.dp).clip(CircleShape).background(Color(0xB3131930)).clickable(onClickLabel = t, onClick = on), Alignment.Center) { Icon(i, t, tint = Color.White) }
@Composable private fun Cam(f: Bitmap, c: Moonraker.Cam, m: Modifier, scale: ContentScale = ContentScale.Crop) = Image(f.asImageBitmap(), tr("صورة الكاميرا", "Camera picture"), m.graphicsLayer { rotationZ = c.turn.toFloat(); scaleX = if (c.flipH) -1f else 1f; scaleY = if (c.flipV) -1f else 1f }, contentScale = scale)
@Composable private fun Zoom(f: Bitmap, c: Moonraker.Cam) { var k by remember { mutableFloatStateOf(1f) }; var o by remember { mutableStateOf(Offset.Zero) }
    Box(Modifier.fillMaxSize().pointerInput(Unit) { detectTransformGestures { _, pan, z, _ -> k = (k * z).coerceIn(1f, 6f); o = if (k == 1f) Offset.Zero else o + pan } }.graphicsLayer { scaleX = k; scaleY = k; translationX = o.x; translationY = o.y }) { Cam(f, c, Modifier.fillMaxSize(), ContentScale.Fit) } }

/** The slicer's picture of the part: solid up to the height printed so far, a shadow above it. */
@Composable private fun Growing(b: Bitmap?, p: Float, m: Modifier) {
    val at by androidx.compose.animation.core.animateFloatAsState(p, label = "layers")
    if (b == null) { Box(m, Alignment.Center) { Text(tr("لا توجد صورة لهذه القطعة", "This file has no picture"), color = soft, style = MaterialTheme.typography.bodySmall) }; return }
    val rows = remember(b) { val c = b.copy(Bitmap.Config.ARGB_8888, false); val px = IntArray(c.width); var a = -1; var z = c.height; for (y in 0 until c.height) { c.getPixels(px, 0, c.width, 0, y, c.width, 1); if (px.any { it ushr 24 > 40 }) { if (a < 0) a = y; z = y + 1 } }; (if (a < 0) 0 else a) to z }
    val img = remember(b) { b.asImageBitmap() }
    Canvas(m) {
        val k = min(size.width / b.width, size.height / b.height); val w = b.width * k; val h = b.height * k; val x = (size.width - w) / 2; val y = (size.height - h) / 2
        val cut = y + (rows.second - (rows.second - rows.first) * at) * k; val dst = IntOffset(x.roundToInt(), y.roundToInt()); val ds = IntSize(w.roundToInt(), h.roundToInt())
        clipRect(bottom = cut) { drawImage(img, dstOffset = dst, dstSize = ds, alpha = .22f, colorFilter = ColorFilter.colorMatrix(ColorMatrix().apply { setToSaturation(0f) })) }
        clipRect(top = cut) { drawImage(img, dstOffset = dst, dstSize = ds) }
        if (at in .001f..0.999f) drawLine(HEAT, Offset(x, cut), Offset(x + w, cut), 2.dp.toPx())
    }
}

/** Progress as a stack of layers, printed from the bottom up. */
@Composable private fun Rail(p: Float, m: Modifier) { val off = MaterialTheme.colorScheme.surfaceVariant; val on = MaterialTheme.colorScheme.primary; val now = MaterialTheme.colorScheme.tertiary
    Canvas(m) { val n = (size.height / 7.dp.toPx()).toInt(); val step = size.height / n; val done = (p * n).toInt(); for (i in 0 until n) { val y = size.height - (i + 1) * step + step * .2f; drawRoundRect(if (i < done) on else if (i == done) now else off, Offset(0f, y), Size(size.width, step * .62f), CornerRadius(step * .31f)) } } }

@Composable private fun Job(m: Moonraker, run: Runner, stop: () -> Unit) { val s = m.s; val done = s.state == "complete"; val left = m.left()
    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(if (done) "100%" else "${(s.progress * 100).toInt()}%", style = MaterialTheme.typography.displayMedium); Spacer(Modifier.width(16.dp))
            Column { Text(if (done) tr("اكتملت خلال ${time(s.total)}", "Finished in ${time(s.total)}") else if (s.paused) tr("متوقفة مؤقتاً", "Paused") else tr("باقي ${time(left)}", "${time(left)} left"), style = MaterialTheme.typography.titleMedium)
                if (!done && left != null && s.printing) Text(tr("تنتهي ${clock(left)}", "Done at ${clock(left)}"), color = soft) }
        }
        Text(s.file.substringAfterLast('/').removeSuffix(".gcode"), maxLines = 2, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.bodyLarge)
        if (!done) Text(listOfNotNull(if (s.layers > 0) tr("الطبقة ${s.layer} من ${s.layers}", "Layer ${s.layer} of ${s.layers}") else null, tr("الارتفاع ${n1(s.z)} مم", "height ${n1(s.z)} mm")).joinToString(tr("، ", ", ")), color = soft)
        if (s.active) Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            if (s.printing) Button({ run { call("printer.print.pause", timeout = 180_000) } }, Modifier.weight(1f).height(52.dp)) { Icon(Icons.Rounded.Pause, null); Spacer(Modifier.width(8.dp)); Text(tr("إيقاف مؤقت", "Pause")) }
            else Button({ run { call("printer.print.resume", timeout = 180_000) } }, Modifier.weight(1f).height(52.dp), colors = ButtonDefaults.buttonColors(MaterialTheme.colorScheme.secondary)) { Icon(Icons.Rounded.PlayArrow, null); Spacer(Modifier.width(8.dp)); Text(tr("إكمال", "Resume")) }
            OutlinedButton(stop, Modifier.height(52.dp), colors = ButtonDefaults.outlinedButtonColors(contentColor = MaterialTheme.colorScheme.error)) { Text(tr("إلغاء", "Cancel")) }
        }
    }
}

@Composable private fun Heat(m: Moonraker, run: Runner) { val s = m.s; var ask by remember { mutableStateOf("") }
    Panel(tr("الحرارة", "Heat")) {
        Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            Temp(tr("الفوهة", "Nozzle"), s.nozzle, s.nozzleTarget, hot, Modifier.weight(1f)) { ask = "extruder" }
            Temp(tr("السرير", "Bed"), s.bed, s.bedTarget, good, Modifier.weight(1f)) { ask = "heater_bed" }
        }
        if (m.history.size > 10) { val a = hot; val b = good; val g = MaterialTheme.colorScheme.outlineVariant
            Canvas(Modifier.fillMaxWidth().height(84.dp)) { val h = m.history.toList(); val top = max(60f, h.maxOf { max(it.nozzle, it.bed) } * 1.1f); for (it in listOf(.5f, 1f)) { drawLine(g, Offset(0f, size.height * it), Offset(size.width, size.height * it)) }
                fun line(c: Color, f: (Sample) -> Float) = drawPath(Path().apply { h.forEachIndexed { i, x -> val px = size.width * i / (h.size - 1); val py = size.height * (1 - f(x) / top); if (i == 0) moveTo(px, py) else lineTo(px, py) } }, c, style = Stroke(2.dp.toPx(), join = StrokeJoin.Round))
                line(a, { it.nozzle }); line(b, { it.bed })
            } }
        if (!s.active) Row(Modifier.horizontalScroll(rememberScrollState()), Arrangement.spacedBy(8.dp)) {
            if (s.nozzleTarget + s.bedTarget > 0) AssistChip({ run { heat("extruder", 0); heat("heater_bed", 0) } }, { Text(tr("برّد", "Cool down")) })
            listOf(Triple("PLA", 220, 60), Triple("PETG", 240, 75), Triple("TPU", 220, 50)).forEach { (n, e, b) -> AssistChip({ run { heat("extruder", e); heat("heater_bed", b) } }, { Text(tr("سخّن لـ $n", "Heat for $n")) }) }
        }
    }
    if (ask.isNotEmpty()) { val e = ask == "extruder"; Number(if (e) tr("حرارة الفوهة", "Nozzle temperature") else tr("حرارة السرير", "Bed temperature"), (if (e) s.nozzleTarget else s.bedTarget).toInt().toString(), "°C", (if (e) listOf(0, 200, 220, 240) else listOf(0, 50, 60, 75)).map { (if (it == 0) tr("إطفاء", "Off") else deg(it.toDouble())) to "$it" }, { ask = "" }) { v -> val t = v.toDouble().toInt().coerceIn(0, if (e) 300 else 120); run { heat(if (e) "extruder" else "heater_bed", t) } } }
}
private fun deg(v: Double) = "\u200E${v.roundToInt()}°\u200E" // the sign stays on the right of the number in Arabic too
@Composable private fun Temp(n: String, now: Double?, target: Double, c: Color, m: Modifier, on: () -> Unit) = Column(m.clip(MaterialTheme.shapes.medium).background(MaterialTheme.colorScheme.surfaceVariant.copy(alpha = .55f)).clickable(onClickLabel = tr("تغيير", "Change"), onClick = on).padding(14.dp)) {
    Row(verticalAlignment = Alignment.CenterVertically) { Box(Modifier.size(9.dp).background(c, CircleShape)); Spacer(Modifier.width(7.dp)); Text(n, color = soft) }
    Text(now?.let { deg(it) } ?: "–", style = MaterialTheme.typography.headlineSmall); Text(if (target > 0) tr("الهدف ", "Target ") + deg(target) else tr("مطفأ", "Off"), color = soft, style = MaterialTheme.typography.bodySmall)
}

@Composable private fun Tune(s: Status, run: Runner) = Panel(tr("ضبط أثناء الطباعة", "Adjust while printing")) {
    Slide(tr("السرعة", "Speed"), s.speed.toFloat() * 100, 30f..200f) { v -> run { gcode("M220 S$v") } }
    Slide(tr("كمية البلاستيك", "Flow"), s.flow.toFloat() * 100, 80f..120f) { v -> run { gcode("M221 S$v") } }
    if (s.fan != null) Slide(tr("المروحة", "Fan"), s.fan.toFloat() * 100, 0f..100f) { v -> run { gcode("M106 S${v * 255 / 100}") } }
    Row(verticalAlignment = Alignment.CenterVertically) { Column(Modifier.weight(1f)) { Text(tr("بعد الفوهة عن السرير", "Nozzle height")); Text("${if (s.zOffset > 0) "+" else ""}${String.format(java.util.Locale.US, "%.2f", s.zOffset)} ${tr("مم", "mm")}", color = soft) }
        FilledTonalButton({ run { gcode("SET_GCODE_OFFSET Z_ADJUST=-0.02 MOVE=1") } }) { Text(tr("أقرب", "Closer")) }; Spacer(Modifier.width(8.dp)); FilledTonalButton({ run { gcode("SET_GCODE_OFFSET Z_ADJUST=0.02 MOVE=1") } }) { Text(tr("أبعد", "Farther")) } }
}
@Composable fun Slide(n: String, now: Float, r: ClosedFloatingPointRange<Float>, on: (Int) -> Unit) { var d by remember { mutableStateOf<Float?>(null) }; LaunchedEffect(now) { d = null }
    Column { Row { Text(n, Modifier.weight(1f)); Text("${(d ?: now).roundToInt()}%", style = MaterialTheme.typography.titleSmall) }; Slider((d ?: now).coerceIn(r), { d = it }, valueRange = r, onValueChangeFinished = { d?.let { on(it.roundToInt()) } }) } }

@Composable private fun Objects(s: Status, run: Runner) { var ask by remember { mutableStateOf("") }
    fun nice(n: String) = n.replace(Regex("_ID_\\d+_COPY_\\d+$"), "").replace(Regex("\\.(STL|3MF|OBJ)$"), "")
    Panel(tr("القطع على السرير", "Parts on the bed")) { s.objects.forEach { o -> val gone = o in s.excluded
        Row(verticalAlignment = Alignment.CenterVertically) { Text(nice(o), Modifier.weight(1f), color = if (gone) soft else LocalContentColor.current, maxLines = 1, overflow = TextOverflow.Ellipsis); if (gone) Text(tr("متروكة", "Skipped"), color = soft) else { if (o == s.current) Text(tr("تُطبع الآن", "Printing now"), color = MaterialTheme.colorScheme.secondary, style = MaterialTheme.typography.labelMedium); TextButton({ ask = o }) { Text(tr("اترك", "Skip")) } } } } }
    if (ask.isNotEmpty()) { val o = ask; Ask(tr("ترك هذه القطعة؟", "Skip this part?"), tr("تكمل الطابعة باقي القطع بدون ${nice(o)}. لا يمكن الرجوع عن ذلك.", "The printer goes on without ${nice(o)}. This cannot be undone."), tr("اتركها", "Skip it"), true, { ask = "" }) { run { gcode("EXCLUDE_OBJECT NAME=$o") } } }
}

@Composable private fun Move(s: Status, run: Runner) { var step by remember { mutableStateOf(10.0) }; val ok = s.klippy == "ready"; val homed = s.homed.contains("x") && s.homed.contains("y") && s.homed.contains("z")
    Panel(tr("التحريك", "Move")) {
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) { listOf(1.0, 10.0, 50.0).forEach { FilterChip(step == it, { step = it }, { Text("${it.toInt()} ${tr("مم", "mm")}") }) } }
        Ltr { Row(Modifier.fillMaxWidth(), Arrangement.SpaceEvenly, Alignment.CenterVertically) {
            @Composable fun b(i: androidx.compose.ui.graphics.vector.ImageVector, t: String, a: String, d: Int) = FilledTonalIconButton({ run { move(a, d * step) } }, Modifier.size(54.dp), ok && homed) { Icon(i, t) }
            Column(horizontalAlignment = Alignment.CenterHorizontally) { b(Icons.Rounded.KeyboardArrowUp, tr("للخلف", "Back"), "Y", 1); Row(verticalAlignment = Alignment.CenterVertically) { b(Icons.Rounded.KeyboardArrowLeft, tr("يسار", "Left"), "X", -1); FilledIconButton({ run { gcode("G28") } }, Modifier.padding(6.dp).size(54.dp), ok) { Icon(Icons.Rounded.Home, tr("الرجوع لنقطة البداية", "Home")) }; b(Icons.Rounded.KeyboardArrowRight, tr("يمين", "Right"), "X", 1) }; b(Icons.Rounded.KeyboardArrowDown, tr("للأمام", "Front"), "Y", -1) }
            Column(horizontalAlignment = Alignment.CenterHorizontally) { b(Icons.Rounded.KeyboardArrowUp, tr("أعلى", "Up"), "Z", 1); Text("Z", Modifier.padding(10.dp), style = MaterialTheme.typography.titleMedium); b(Icons.Rounded.KeyboardArrowDown, tr("أسفل", "Down"), "Z", -1) }
        } }
        if (ok && !homed) Text(tr("اضغط زر البيت أولاً حتى تعرف الطابعة مكان الفوهة.", "Press home first, so the printer knows where the nozzle is."), color = soft, style = MaterialTheme.typography.bodySmall)
    }
}

@Composable private fun Extras(m: Moonraker, run: Runner, halt: () -> Unit) { var open by remember { mutableStateOf(false) }; var line by remember { mutableStateOf("") }; var macro by remember { mutableStateOf(false) }; var ask by remember { mutableStateOf("") }
    Row(Modifier.fillMaxWidth(), Arrangement.spacedBy(8.dp)) { OutlinedButton({ macro = true }, Modifier.weight(1f), enabled = m.macros.isNotEmpty()) { Text(tr("أوامر الطابعة", "Macros")) }; OutlinedButton({ open = !open }, Modifier.weight(1f)) { Text(tr("سطر الأوامر", "Console")) } }
    if (open) Panel { Ltr { Column(Modifier.fillMaxWidth().heightIn(max = 240.dp).verticalScroll(rememberScrollState(), reverseScrolling = true)) { if (m.console.isEmpty()) Text(tr("ردود الطابعة تظهر هنا", "The printer's answers appear here"), color = soft); m.console.takeLast(80).forEach { Text(it, style = MaterialTheme.typography.bodySmall) } }
        OutlinedTextField(line, { line = it }, Modifier.fillMaxWidth(), placeholder = { Text("M117 hello") }, singleLine = true, trailingIcon = { IconButton({ val l = line; line = ""; run { gcode(l) } }, enabled = line.isNotBlank()) { Icon(Icons.Rounded.Send, tr("إرسال", "Send")) } }) } }
    TextButton(halt, Modifier.fillMaxWidth(), colors = ButtonDefaults.textButtonColors(contentColor = MaterialTheme.colorScheme.error)) { Icon(Icons.Rounded.Dangerous, null); Spacer(Modifier.width(8.dp)); Text(tr("إيقاف طوارئ", "Emergency stop")) }
    if (macro) Picker(tr("أوامر الطابعة", "Macros"), m.macros, "", no = { macro = false }) { ask = it }
    if (ask.isNotEmpty()) { val a = ask; Ask(tr("تشغيل $a؟", "Run $a?"), if (m.s.active) tr("الطابعة تطبع الآن، وهذا الأمر قد يفسد القطعة.", "The printer is printing. This may ruin the part.") else tr("تنفذ الطابعة هذا الأمر مباشرة.", "The printer runs this right away."), tr("تشغيل", "Run"), m.s.active, { ask = "" }) { run { gcode(a) } } }
}
