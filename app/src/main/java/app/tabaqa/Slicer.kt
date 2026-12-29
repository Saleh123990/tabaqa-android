package app.tabaqa

import android.content.Intent
import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.*
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.viewinterop.AndroidView
import kotlinx.coroutines.*
import java.io.IOException
import kotlin.math.*

/** A setting: OrcaSlicer's key, names, unit or choices. "bool" is a switch. */
class Opt(val key: String, val ar: String, val en: String, val unit: String = "", val choices: List<Triple<String, String, String>> = emptyList())
private val SEAM = listOf(Triple("aligned", "على خط واحد", "Aligned"), Triple("back", "في الخلف", "Back"), Triple("nearest", "الأقرب", "Nearest"), Triple("random", "موزع", "Random"))
private val FILL = listOf(Triple("grid", "شبكة", "Grid"), Triple("gyroid", "جايرويد", "Gyroid"), Triple("cubic", "مكعبات", "Cubic"), Triple("adaptivecubic", "مكعبات متدرجة", "Adaptive cubic"), Triple("honeycomb", "خلية نحل", "Honeycomb"), Triple("triangles", "مثلثات", "Triangles"), Triple("crosshatch", "متقاطع", "Cross hatch"), Triple("lightning", "برق، أخف حشو", "Lightning, lightest"))
private val BRIM = listOf(Triple("auto_brim", "تلقائي", "Automatic"), Triple("outer_only", "من الخارج", "Outside"), Triple("no_brim", "بدون", "None"))
private val GROUPS = listOf(
    Triple("القوة", "Strength", listOf(Opt("wall_loops", "عدد الجدران", "Walls"), Opt("top_shell_layers", "طبقات السطح العلوي", "Top layers"), Opt("bottom_shell_layers", "طبقات القاع", "Bottom layers"), Opt("sparse_infill_pattern", "شكل الحشو", "Infill pattern", choices = FILL))),
    Triple("الشكل", "Looks", listOf(Opt("seam_position", "مكان خط الالتقاء", "Seam", choices = SEAM), Opt("spiral_mode", "وضع المزهرية (جدار واحد متصل)", "Vase mode (one continuous wall)", "bool"), Opt("only_one_wall_top", "جدار واحد في السطح", "One wall on top", "bool"), Opt("xy_hole_compensation", "توسيع الفتحات", "Widen holes", "mm"), Opt("xy_contour_compensation", "توسيع الحدود الخارجية", "Grow outline", "mm"), Opt("elefant_foot_compensation", "تعويض انتفاخ القاع", "Elephant foot", "mm"))),
    Triple("الدعامات", "Supports", listOf(Opt("support_type", "النوع", "Type", choices = listOf(Triple("tree(auto)", "شجرية", "Tree"), Triple("normal(auto)", "عادية", "Normal"))), Opt("support_threshold_angle", "زاوية البدء", "Threshold angle", "°"), Opt("support_on_build_plate_only", "من السرير فقط", "From the bed only", "bool"), Opt("support_top_z_distance", "المسافة عن القطعة", "Gap to the part", "mm"))),
    Triple("الالتصاق", "Adhesion", listOf(Opt("brim_type", "حافة الالتصاق", "Brim", choices = BRIM), Opt("brim_width", "عرض الحافة", "Brim width", "mm"), Opt("skirt_loops", "خطوط التجهيز حول القطعة", "Skirt loops"), Opt("raft_layers", "طبقات القاعدة", "Raft layers"))),
    Triple("السرعة", "Speed", listOf(Opt("outer_wall_speed", "الجدار الخارجي", "Outer wall", "mm/s"), Opt("inner_wall_speed", "الجدران الداخلية", "Inner walls", "mm/s"), Opt("sparse_infill_speed", "الحشو", "Infill", "mm/s"), Opt("top_surface_speed", "السطح العلوي", "Top surface", "mm/s"), Opt("initial_layer_speed", "الطبقة الأولى", "First layer", "mm/s"), Opt("travel_speed", "التنقل", "Travel", "mm/s"))),
    Triple("الفتيل", "Filament", listOf(Opt("nozzle_temperature", "حرارة الفوهة", "Nozzle", "°C"), Opt("nozzle_temperature_initial_layer", "الفوهة في الطبقة الأولى", "Nozzle, first layer", "°C"), Opt("hot_plate_temp", "حرارة السرير (الأملس)", "Bed (smooth plate)", "°C"), Opt("textured_plate_temp", "حرارة السرير (PEI المحبب)", "Bed (textured PEI)", "°C"), Opt("filament_flow_ratio", "معامل التدفق", "Flow ratio"), Opt("filament_max_volumetric_speed", "أعلى تدفق", "Max flow", "mm³/s"), Opt("fan_max_speed", "أعلى سرعة للمروحة", "Fan max", "%"), Opt("fan_min_speed", "أقل سرعة للمروحة", "Fan min", "%"))),
)

@Composable fun Slicer(p: Plate, app: TabaqaApp, say: (String) -> Unit, monitor: () -> Unit) {
    val c = LocalContext.current; val dark = LocalDark.current; val own = !app.store.wallpaper || !canWallpaper; val k = MaterialTheme.colorScheme; val view = remember(p) { View3D(c, p) }
    val open = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { it?.let(p::open) }
    val pick = { open.launch(arrayOf("*/*")) }
    var face by remember { mutableStateOf(false) }; var sheet by remember { mutableStateOf(false) }; var tool by remember { mutableStateOf("") }; var choose by remember { mutableStateOf(false) }; var panel by remember { mutableIntStateOf(0) }
    DisposableEffect(view) { p.picture = view::picture; view.onResume(); onDispose { p.picture = null; view.onPause() } }
    val r = p.result; var layer by remember(r) { mutableIntStateOf((r?.preview?.z?.size ?: 1) - 1) }; var hidden by remember { mutableStateOf(emptySet<Int>()) }
    // anything the picture depends on
    LaunchedEffect(view) { snapshotFlow { listOf(p.items.map { listOf(it.m, it.x, it.y) }, p.selected, p.result, p.bed, p.height) }.collect { view.requestRender() } }
    LaunchedEffect(layer, hidden, r) { view.layer = layer; view.hidden = hidden; view.requestRender() }
    LaunchedEffect(k, dark, own) { view.scene = listOf(if (dark) k.background else if (own) Color(0xFFE3E8F2) else k.surfaceContainerHighest, if (!dark) (if (own) Color(0xFFFBFBFF) else k.surfaceContainer) else if (own) Color(0xFF212A4A) else k.surfaceContainerHigh, if (own) (if (dark) Color(0xFF3B476E) else Color(0xFFCCD4E6)) else k.outlineVariant); view.requestRender() }
    LaunchedEffect(face) { view.facePick = if (face) { n -> p.selected?.let { it.m = mul(faceDown(n), it.m); p.touched() }; face = false } else null }
    LaunchedEffect(p.items.size, p.busy == null) { if (p.busy == null && p.items.isNotEmpty() && p.result == null) view.near() }
    LaunchedEffect(p.error) { p.error?.let { say(it); p.error = null } }
    if (!p.ready) { Box(Modifier.fillMaxSize(), Alignment.Center) { CircularProgressIndicator() }; return }
    if (p.machine == null) { MachineSetup(p, app); return }

    BoxWithConstraints(Modifier.fillMaxSize()) { val wide = maxWidth > maxHeight && maxHeight < 700.dp; val side = min(400.dp, maxWidth / 2) // a phone on its side: the settings go next to the picture
        AndroidView({ view }, Modifier.fillMaxSize().padding(end = if (wide) side else 0.dp))
        Box(Modifier.padding(end = if (wide) side else 0.dp, bottom = if (wide) 0.dp else with(LocalDensity.current) { panel.toDp() }).fillMaxSize().onSizeChanged { view.free = it.height; view.requestRender() }) {
            if (p.items.isEmpty() && p.busy == null) Column(Modifier.align(Alignment.Center).padding(32.dp), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(14.dp)) {
                Text(tr("افتح ملف القطعة لتبدأ", "Open a part to begin"), style = MaterialTheme.typography.titleLarge); Text("STL, 3MF, OBJ", color = soft); Button(pick, Modifier.height(52.dp)) { Icon(Icons.Rounded.FolderOpen, null); Spacer(Modifier.width(8.dp)); Text(tr("اختيار ملف", "Choose a file")) } }
            Row(Modifier.align(Alignment.TopStart).padding(12.dp), Arrangement.spacedBy(8.dp)) {
                if (p.items.isNotEmpty() && r == null) { Round(Icons.Rounded.Add, tr("إضافة قطعة", "Add a part"), pick); if (p.items.size > 1) Round(Icons.Rounded.GridView, tr("ترتيب", "Arrange")) { p.arrange() } }
                if (r != null) Round(Icons.Rounded.Edit, tr("تعديل", "Edit")) { p.result = null }
                Round(Icons.Rounded.CenterFocusStrong, tr("إظهار السرير كاملاً", "Show the whole bed")) { view.home() } }
            if (face) Note(tr("المس الوجه الذي تريده على السرير", "Touch the face that should lie on the bed"), action = tr("إلغاء", "Cancel"), m = Modifier.align(Alignment.BottomCenter).padding(12.dp)) { face = false }
            p.selected?.let { i -> if (r == null && !face) { val s = i.size; Surface(Modifier.align(Alignment.TopEnd).padding(12.dp), MaterialTheme.shapes.medium, MaterialTheme.colorScheme.surfaceContainer) { Column(Modifier.widthIn(max = 180.dp).padding(horizontal = 12.dp, vertical = 8.dp)) { Text(i.mesh.name, style = MaterialTheme.typography.labelLarge, maxLines = 1, overflow = TextOverflow.Ellipsis); Ltr { Text(s.joinToString(" × ") { n1(it.toDouble()) } + " mm", style = MaterialTheme.typography.bodySmall, color = soft) }
                if (p.outside(i)) Text(tr("خارج مساحة الطباعة", "Outside the print area"), color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall); if (!i.mesh.manifold) Text(tr("في الشكل ثقوب، قد لا يطبع سليماً", "The shape has gaps and may not print right"), color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall) } } } }
            if (r != null && r.preview.z.isNotEmpty()) Column(Modifier.align(Alignment.CenterEnd).padding(end = 6.dp).fillMaxHeight(.82f).width(56.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                Text("${layer + 1}", style = MaterialTheme.typography.labelLarge); Ltr { Upright(layer.toFloat(), (r.preview.z.size - 1).coerceAtLeast(1).toFloat(), Modifier.weight(1f)) { layer = it.roundToInt() } }; Text("${n1(r.preview.z[layer.coerceIn(r.preview.z.indices)].toDouble())} ${tr("مم", "mm")}", style = MaterialTheme.typography.labelSmall) }
        }
        Surface((if (wide) Modifier.align(Alignment.CenterEnd).width(side).fillMaxHeight() else Modifier.align(Alignment.BottomCenter).fillMaxWidth()).onSizeChanged { panel = it.height }, color = MaterialTheme.colorScheme.surfaceContainer) { Column((if (wide) Modifier.verticalScroll(rememberScrollState()) else Modifier).fillMaxWidth().padding(vertical = 10.dp), Arrangement.spacedBy(10.dp)) {
            val busy = p.busy; val sel = p.selected
            if (busy != null) Row(Modifier.padding(horizontal = 16.dp).heightIn(min = 56.dp), verticalAlignment = Alignment.CenterVertically) { Column(Modifier.weight(1f)) { Text(if (p.percent > 0) "$busy ${p.percent}%" else busy, style = MaterialTheme.typography.titleSmall); Spacer(Modifier.height(8.dp)); if (p.percent > 0) LinearProgressIndicator({ p.percent / 100f }, Modifier.fillMaxWidth()) else LinearProgressIndicator(Modifier.fillMaxWidth()) }; if (p.percent > 0) TextButton({ p.cancel() }) { Text(tr("إلغاء", "Cancel")) } }
            else if (r != null) Ready(p, r, app, hidden, { hidden = it }, say, monitor)
            else {
                if (sel != null) Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(horizontal = 8.dp)) {
                    Tool(Icons.Rounded.AutoFixHigh, tr("أفضل وضعية", "Best side")) { p.orient(sel) }; Tool(Icons.Rounded.VerticalAlignBottom, tr("ضع الوجه", "Lay face"), face) { face = !face }; Tool(Icons.Rounded.Rotate90DegreesCw, tr("تدوير", "Turn"), tool == "turn") { tool = if (tool == "turn") "" else "turn" }
                    Tool(Icons.Rounded.AspectRatio, tr("الحجم", "Size")) { tool = "size" }; Tool(Icons.Rounded.ContentCopy, tr("نسخ", "Copy")) { p.copy(sel) }; Tool(Icons.Rounded.DeleteOutline, tr("حذف", "Remove")) { p.remove(sel) } }
                if (sel != null && tool == "turn") Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(horizontal = 16.dp), Arrangement.spacedBy(8.dp)) { listOf("X", "Y", "Z").forEachIndexed { a, n -> listOf(90f, 15f).forEach { d -> FilledTonalButton({ sel.m = mul(turn(a, d), sel.m); p.touched() }) { Ltr { Text("$n ${d.toInt()}°") } } } } }
                if (sel != null && tool == "size") { val k = p.scale(sel); Number(tr("الحجم", "Size"), "${(k * 100).roundToInt()}", "%", listOf(50, 100, 150, 200).map { "$it%" to "$it" }, { tool = "" }) { p.rescale(sel, (it.toFloat() / 100).coerceIn(.01f, 50f)) } }
                Simple(p, { choose = true }) { sheet = true }
                Button({ p.slice() }, Modifier.fillMaxWidth().padding(horizontal = 16.dp).height(54.dp), enabled = p.items.isNotEmpty() && p.items.none { p.outside(it) }) { Text(tr("تقطيع", "Slice"), style = MaterialTheme.typography.titleMedium) }
            }
        } }
    }
    if (sheet) More(p) { sheet = false }
    if (choose) MachinePicker({ choose = false }) { p.choose(it) }
}
@Composable private fun Round(i: androidx.compose.ui.graphics.vector.ImageVector, t: String, on: () -> Unit) = Surface(on, Modifier.size(48.dp), shape = CircleShape, color = MaterialTheme.colorScheme.surfaceContainer) { Box(contentAlignment = Alignment.Center) { Icon(i, t) } }
@Composable private fun Upright(v: Float, max: Float, m: Modifier, on: (Float) -> Unit) = BoxWithConstraints(m, Alignment.Center) { Slider(v, on, Modifier.requiredWidth(maxHeight).rotate(-90f), valueRange = 0f..max) }
fun nice(n: String) = n.substringBefore(" @").replace(Regex("^(\\d\\.\\d+)mm "), "$1 ")
private fun quality(n: String): String { val h = Regex("^(\\d\\.\\d+)").find(n)?.value ?: return nice(n); val w = nice(n).removePrefix(h).trim(); val ar = mapOf("Standard" to "عادي", "Fine" to "ناعم", "Optimal" to "ناعم", "Draft" to "سريع", "Extra Fine" to "ناعم جداً", "Extra Draft" to "أسرع", "High Quality" to "جودة عالية", "Strength" to "متين")[w]; return if (arabic) "$h مم ${ar ?: w}" else "$h mm $w" }

@Composable private fun Simple(p: Plate, machine: () -> Unit, more: () -> Unit) { var ask by remember { mutableStateOf("") }; val m = p.machine!!
    Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(horizontal = 16.dp), Arrangement.spacedBy(8.dp)) {
        AssistChip(machine, { Text(m.model.removePrefix(m.vendor + " ") + " ${m.nozzle}") }, leadingIcon = { Icon(Icons.Rounded.Print, null, Modifier.size(18.dp)) })
        AssistChip({ ask = "f" }, { Text(nice(p.filament)) }, leadingIcon = { Icon(if (p.favouriteOn) Icons.Rounded.Star else Icons.Rounded.Album, if (p.favouriteOn) tr("إعداداتك المفضلة", "Your favourite settings") else null, Modifier.size(18.dp)) })
        AssistChip({ ask = "q" }, { Text(quality(p.process)) }, leadingIcon = { Icon(Icons.Rounded.Layers, null, Modifier.size(18.dp)) }) }
    val fill = p.value("sparse_infill_density")?.removeSuffix("%")?.toFloatOrNull() ?: 15f; var d by remember(fill) { mutableFloatStateOf(fill) }
    Row(Modifier.padding(horizontal = 16.dp), verticalAlignment = Alignment.CenterVertically) { Text(tr("الحشو ${d.roundToInt()}%", "Infill ${d.roundToInt()}%"), Modifier.width(104.dp)); Slider(d, { d = (it / 5).roundToInt() * 5f }, Modifier.weight(1f), valueRange = 0f..100f, onValueChangeFinished = { p.set("sparse_infill_density", "${d.roundToInt()}%") }) }
    Row(Modifier.padding(start = 16.dp, end = 8.dp), verticalAlignment = Alignment.CenterVertically) { val on = p.value("enable_support") == "1"; FilterChip(on, { p.set("enable_support", if (on) "0" else "1") }, { Text(tr("دعامات", "Supports")) }, leadingIcon = if (on) ({ Icon(Icons.Rounded.Check, null, Modifier.size(18.dp)) }) else null)
        Spacer(Modifier.width(8.dp)); val brim = p.value("brim_type") == "outer_only"; FilterChip(brim, { p.set("brim_type", if (brim) null else "outer_only") }, { Text(tr("حافة التصاق", "Brim")) }, leadingIcon = if (brim) ({ Icon(Icons.Rounded.Check, null, Modifier.size(18.dp)) }) else null)
        Spacer(Modifier.weight(1f)); TextButton(more) { Text(if (p.changes.isEmpty()) tr("كل الإعدادات", "All settings") else tr("كل الإعدادات (${p.changes.size})", "All settings (${p.changes.size})")) } }
    if (ask == "f") Picker(tr("الفتيل", "Filament"), m.filament, p.filament, ::nice, no = { ask = "" }) { p.choose(filament = it) }
    if (ask == "q") Picker(tr("سماكة الطبقة", "Layer height"), m.process, p.process, ::quality, no = { ask = "" }) { p.choose(process = it) }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable private fun More(p: Plate, no: () -> Unit) { var ask by remember { mutableStateOf<Opt?>(null) }
    ModalBottomSheet(no, sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)) { Column(Modifier.verticalScroll(rememberScrollState()).padding(horizontal = 20.dp).padding(bottom = 32.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) { Text(tr("كل الإعدادات", "All settings"), Modifier.weight(1f), style = MaterialTheme.typography.titleLarge); if (p.changes.isNotEmpty()) TextButton({ p.changes.keys.toList().forEach { p.set(it, null) } }) { Text(tr("إرجاع الأصل", "Reset all")) } }
        Text(tr("القيم من ملفات OrcaSlicer لطابعتك. ما تغيّره يظهر بالذهبي.", "Values come from OrcaSlicer's presets for your printer. What you change turns gold."), color = soft, style = MaterialTheme.typography.bodySmall)
        val name = nice(p.filament); val fav = p.favourite
        Row(Modifier.fillMaxWidth().padding(top = 14.dp).background(MaterialTheme.colorScheme.surfaceVariant.copy(alpha = .55f), MaterialTheme.shapes.medium).padding(start = 14.dp, end = 6.dp, top = 6.dp, bottom = 6.dp), verticalAlignment = Alignment.CenterVertically) { Icon(if (p.favouriteOn) Icons.Rounded.Star else Icons.Rounded.StarBorder, null); Spacer(Modifier.width(10.dp))
            Column(Modifier.weight(1f)) { Text(if (p.favouriteOn) tr("إعداداتك لـ $name", "Your settings for $name") else tr("مفضلة $name", "Favourite for $name"), style = MaterialTheme.typography.titleSmall); Text(if (fav == null) tr("احفظ الإعدادات الحالية لتعود كلما اخترت هذا الفتيل", "Keep the current settings; they return whenever you pick this filament") else if (p.favouriteOn) tr("تعود كلما اخترت هذا الفتيل", "They return whenever you pick this filament") else tr("غيّرت شيئاً بعد حفظها", "You changed something since saving"), color = soft, style = MaterialTheme.typography.bodySmall) }
            Column { if (!p.favouriteOn) TextButton({ p.keepFavourite() }) { Text(tr("حفظ", "Save")) }; if (fav != null && !p.favouriteOn) TextButton({ p.useFavourite() }) { Text(tr("استرجاع", "Restore")) }; if (p.favouriteOn) TextButton({ p.dropFavourite() }) { Text(tr("حذف", "Remove")) } } }
        GROUPS.forEach { (ar, en, list) -> Text(tr(ar, en), Modifier.padding(top = 20.dp, bottom = 4.dp), style = MaterialTheme.typography.titleMedium, color = MaterialTheme.colorScheme.primary)
            list.forEach { o -> val v = p.value(o.key) ?: return@forEach; val mine = o.key in p.changes; val flip = { p.set(o.key, if (v == "1") "0" else "1") }
                Row(Modifier.fillMaxWidth().clip(MaterialTheme.shapes.small).clickable { if (o.unit == "bool") flip() else ask = o }.heightIn(min = 48.dp).padding(vertical = 4.dp), verticalAlignment = Alignment.CenterVertically) { Text(tr(o.ar, o.en), Modifier.weight(1f))
                    if (o.unit == "bool") Switch(v == "1", { flip() }) else Text(o.choices.firstOrNull { it.first == v }?.let { tr(it.second, it.third) } ?: "${v.removeSuffix("%")} ${o.unit}", color = if (mine) MaterialTheme.colorScheme.tertiary else soft, style = MaterialTheme.typography.titleSmall)
                    if (mine) IconButton({ p.set(o.key, null) }) { Icon(Icons.Rounded.Undo, tr("إرجاع", "Reset")) } } } }
    } }
    ask?.let { o -> val v = p.value(o.key) ?: ""; if (o.choices.isNotEmpty()) Picker(tr(o.ar, o.en), o.choices.map { it.first }, v, { k -> o.choices.first { it.first == k }.let { tr(it.second, it.third) } }, no = { ask = null }) { p.set(o.key, it) } else Number(tr(o.ar, o.en), v.removeSuffix("%"), o.unit, no = { ask = null }) { n -> p.set(o.key, if (v.endsWith("%")) "$n%" else n) } }
}

@Composable private fun Ready(p: Plate, r: Result, app: TabaqaApp, hidden: Set<Int>, hide: (Set<Int>) -> Unit, say: (String) -> Unit, monitor: () -> Unit) {
    val c = LocalContext.current; val scope = rememberCoroutineScope(); val m = app.link; var up by remember { mutableStateOf<Float?>(null) }; var ask by remember { mutableStateOf(false) }
    val save = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/octet-stream")) { u -> if (u != null) scope.launch { try { withContext(Dispatchers.IO) { c.contentResolver.openOutputStream(u)!!.use { o -> r.gcode.inputStream().use { it.copyTo(o) } } }; say(tr("حُفظ الملف", "File saved")) } catch (e: Exception) { say(e.message ?: "") } } }
    val go: (Boolean) -> Unit = { start -> scope.launch { up = 0f; try { m!!.upload(r.gcode, r.name) { up = it }; if (start) { m.start(r.name); monitor() } else say(tr("وصل الملف إلى الطابعة", "The file is on the printer")) } catch (e: IOException) { say(e.message ?: tr("لم يصل الملف", "The file did not arrive")) } finally { up = null } } }
    Column(Modifier.padding(horizontal = 16.dp), Arrangement.spacedBy(10.dp)) {
        Row(verticalAlignment = Alignment.Bottom) { Text(time(r.seconds), style = MaterialTheme.typography.headlineSmall); Spacer(Modifier.width(14.dp)); Text(tr("${n1(r.grams)} جم، ${n1(r.metres)} م، ${r.layers} طبقة", "${n1(r.grams)} g, ${n1(r.metres)} m, ${r.layers} layers"), color = soft, modifier = Modifier.padding(bottom = 4.dp)) }
        r.warnings.forEach { Note(warning(it), true) }
        val names = listOf(2 to tr("جدار خارجي", "Outer wall"), 1 to tr("جدار داخلي", "Inner wall"), 4 to tr("حشو", "Infill"), 5 to tr("حشو مصمت", "Solid infill"), 6 to tr("السطح", "Top"), 14 to tr("دعامات", "Supports"), 13 to tr("حافة", "Brim"))
        val used = remember(r) { val s = HashSet<Int>(); val b = r.preview.data; for (i in 0 until r.preview.total) s.add(b.getFloat(i * 24 + 20).toInt()); s }
        Row(Modifier.horizontalScroll(rememberScrollState()), Arrangement.spacedBy(14.dp)) { names.filter { it.first in used }.forEach { (k, n) -> Row(Modifier.clickable { hide(if (k in hidden) hidden - k else hidden + k) }.heightIn(min = 40.dp), verticalAlignment = Alignment.CenterVertically) { Box(Modifier.size(11.dp).background(if (k in hidden) Color.Transparent else Color(ROLES[k]!!), CircleShape).border(1.5.dp, Color(ROLES[k]!!), CircleShape)); Spacer(Modifier.width(6.dp)); Text(n, style = MaterialTheme.typography.labelMedium, color = if (k in hidden) soft else LocalContentColor.current) } } }
        val u = up
        if (u != null) Column { Text(tr("أرسل إلى الطابعة ${(u * 100).toInt()}%", "Sending to the printer ${(u * 100).toInt()}%")); Spacer(Modifier.height(8.dp)); LinearProgressIndicator({ u }, Modifier.fillMaxWidth()) }
        else { val on = m?.link == Moonraker.Link.ONLINE; val free = on && !m!!.s.active && m.s.klippy == "ready"
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) { Button({ ask = true }, Modifier.weight(1f).height(54.dp), enabled = free) { Text(tr("إرسال وطباعة", "Send and print")) }; OutlinedButton({ go(false) }, Modifier.height(54.dp), enabled = on) { Text(tr("إرسال", "Send")) }; FilledTonalIconButton({ save.launch(r.name) }, Modifier.size(54.dp)) { Icon(Icons.Rounded.Save, tr("حفظ في الجوال", "Save on the phone")) } }
            if (!free) Text(if (!on) tr("الطابعة غير متصلة، يمكنك حفظ الملف.", "The printer is not connected. You can save the file.") else if (m!!.s.active) tr("الطابعة تطبع الآن. أرسل الملف واطبعه لاحقاً.", "The printer is busy. Send the file and print it later.") else tr("الطابعة غير جاهزة.", "The printer is not ready."), color = soft, style = MaterialTheme.typography.bodySmall) }
    }
    if (ask) { val mine = m!!.p.preset; val wrong = mine.isNotEmpty() && mine != p.machine!!.model
        Ask(tr("بدء الطباعة؟", "Start printing?"), (if (wrong) tr("انتبه: قُطّع الملف لطابعة ${p.machine!!.model} وليس $mine.\n", "Careful: this was sliced for ${p.machine!!.model}, not $mine.\n") else "") + tr("على ${m.p.name}، بفتيل ${nice(p.filament)}. تأكد أن السرير فارغ ونظيف.", "On ${m.p.name}, with ${nice(p.filament)}. Check that the bed is empty and clean."), tr("ابدأ الطباعة", "Start printing"), no = { ask = false }) { go(true) } }
}
private fun warning(t: String) = if (!arabic) t else when { "floating" in t.lowercase() || "cantilever" in t.lowercase() -> "في القطعة أجزاء معلقة في الهواء. فعّل الدعامات أو غيّر الوضعية."; "outside the bed" in t -> "جزء من مسار الطباعة خارج السرير."; else -> t }

@Composable fun MachinePicker(no: () -> Unit, on: (Presets.Machine) -> Unit) { val names = remember { Presets.machines.map { it.name } }; Picker(tr("نوع الطابعة ومقاس الفوهة", "Printer model and nozzle"), names, "", no = no) { on(Presets.machine(it)!!) } }
@Composable private fun MachineSetup(p: Plate, app: TabaqaApp) { var ask by remember { mutableStateOf(false) }
    Column(Modifier.fillMaxSize().padding(28.dp), Arrangement.Center) { Text(tr("ما نوع طابعتك؟", "Which printer do you have?"), style = MaterialTheme.typography.headlineSmall); Spacer(Modifier.height(8.dp)); Text(tr("يحتاجه التقطيع ليعرف مقاس السرير وأفضل السرعات. في القائمة ${Presets.machines.size} طابعة.", "Slicing needs it for the bed size and speeds. There are ${Presets.machines.size} printers to choose from."), color = soft); Spacer(Modifier.height(20.dp))
        Button({ ask = true }, Modifier.height(52.dp)) { Text(tr("اختيار الطابعة", "Choose the printer")) } }
    if (ask) MachinePicker({ ask = false }) { m -> p.choose(m); app.store.printers.firstOrNull { it.id == app.store.current }?.let { if (it.preset.isEmpty()) { app.store.put(it.copy(preset = m.model)) } } }
}
