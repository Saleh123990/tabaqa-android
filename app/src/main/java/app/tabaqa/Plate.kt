package app.tabaqa

import android.content.Context
import android.net.Uri
import android.provider.OpenableColumns
import androidx.compose.runtime.*
import kotlinx.coroutines.*
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.io.RandomAccessFile
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.FloatBuffer
import java.nio.channels.FileChannel
import kotlin.math.*

val IDENTITY = floatArrayOf(1f, 0f, 0f, 0f, 1f, 0f, 0f, 0f, 1f) // 3×3, row by row
fun mul(a: FloatArray, b: FloatArray) = FloatArray(9) { i -> (0..2).sumOf { (a[i / 3 * 3 + it] * b[it * 3 + i % 3]).toDouble() }.toFloat() }
fun turn(axis: Int, deg: Float): FloatArray { val c = cos(Math.toRadians(deg.toDouble())).toFloat(); val s = sin(Math.toRadians(deg.toDouble())).toFloat(); return when (axis) { 0 -> floatArrayOf(1f, 0f, 0f, 0f, c, -s, 0f, s, c); 1 -> floatArrayOf(c, 0f, s, 0f, 1f, 0f, -s, 0f, c); else -> floatArrayOf(c, -s, 0f, s, c, 0f, 0f, 0f, 1f) } }

/** The turn that brings direction n to point straight down. */
fun faceDown(n: FloatArray): FloatArray {
    val (x, y, z) = n; val c = -z
    if (c > 0.99999f) return IDENTITY
    if (c < -0.99999f) return turn(0, 180f)
    val ax = -y; val ay = x; val k = 1f / (1f + c) // axis = n × (0,0,-1), not normalised
    return floatArrayOf(c + ax * ax * k, ax * ay * k, ay, ax * ay * k, c + ay * ay * k, -ax, -ay, ax, c)
}

/** Triangles of one part, as the engine wrote them: centred, standing on z = 0. */
class Mesh(val file: String, val part: Int, val name: String, val data: FloatBuffer, val count: Int, val manifold: Boolean)

class Item(val mesh: Mesh) {
    val id = ++last
    var m by mutableStateOf(IDENTITY)
    var x by mutableFloatStateOf(0f)
    var y by mutableFloatStateOf(0f)
    /** min x,y,z and max x,y,z of the turned part, before it is moved to its place. */
    val box by derivedStateOf {
        val m = m; val b = floatArrayOf(1e9f, 1e9f, 1e9f, -1e9f, -1e9f, -1e9f); val d = mesh.data
        for (i in 0 until mesh.count) { val x = d.get(i * 3); val y = d.get(i * 3 + 1); val z = d.get(i * 3 + 2)
            for (a in 0..2) { val v = m[a * 3] * x + m[a * 3 + 1] * y + m[a * 3 + 2] * z; if (v < b[a]) b[a] = v; if (v > b[a + 3]) b[a + 3] = v } }
        b
    }
    val size get() = box.let { floatArrayOf(it[3] - it[0], it[4] - it[1], it[5] - it[2]) }
    /** What to add to a turned corner to put it where it belongs. */
    val shift get() = box.let { floatArrayOf(x - (it[0] + it[3]) / 2, y - (it[1] + it[4]) / 2, -it[2]) }
    companion object { private var last = 0 }
}

class Preview(f: File) {
    val z: FloatArray; val first: IntArray; val count: IntArray; val data: ByteBuffer; val total: Int
    init {
        val b = RandomAccessFile(f, "r").use { it.channel.map(FileChannel.MapMode.READ_ONLY, 0, it.length()) }.order(ByteOrder.LITTLE_ENDIAN)
        require(b.int == 0x31565250) { "bad preview" }
        val n = b.int; total = b.int; z = FloatArray(n); first = IntArray(n); count = IntArray(n)
        for (i in 0 until n) { z[i] = b.float; first[i] = b.int; count[i] = b.int }
        data = b.slice().order(ByteOrder.LITTLE_ENDIAN)
    }
}

class Result(val seconds: Double, val grams: Double, val metres: Double, val layers: Int, val warnings: List<String>, val gcode: File, val preview: Preview, val name: String)

/** Everything on the slicing screen. */
class Plate(private val c: Context, private val store: Store, private val scope: CoroutineScope) {
    val items = mutableStateListOf<Item>()
    var selected by mutableStateOf<Item?>(null)
    var busy by mutableStateOf<String?>(null)
    var percent by mutableIntStateOf(0)
    var error by mutableStateOf<String?>(null)
    var result by mutableStateOf<Result?>(null)
    var ready by mutableStateOf(false); private set
    var machine by mutableStateOf<Presets.Machine?>(null); private set
    var process by mutableStateOf(""); private set
    var filament by mutableStateOf(""); private set
    var base by mutableStateOf(Triple(JSONObject(), JSONObject(), JSONObject())); private set // machine, process, filament
    val changes = mutableStateMapOf<String, String>()
    var bed by mutableStateOf(floatArrayOf(0f, 0f, 220f, 220f)); private set
    var round by mutableStateOf(false); private set
    var height by mutableFloatStateOf(240f); private set
    var picture: ((Int) -> ByteArray?)? = null // set by the 3D view
    @Volatile private var cancelled = false
    private val dir = File(c.filesDir, "models").apply { mkdirs() }

    init {
        scope.launch {
            withContext(Dispatchers.IO) { Presets.start(c); Engine.start(c); dir.listFiles()?.forEach { it.delete() } }
            val s = store.slicer
            s.optJSONObject("changes")?.let { o -> o.keys().forEach { changes[it] = o.getString(it) } }
            Presets.machine(s.optString("machine"))?.let { choose(it, s.optString("process"), s.optString("filament")) }
            ready = true
        }
    }

    private fun save() { store.slicer = JSONObject().put("machine", machine?.name ?: "").put("process", process).put("filament", filament).put("changes", JSONObject(changes.toMap())) }

    fun choose(m: Presets.Machine, p: String = "", f: String = "") {
        val mine = p.isEmpty(); machine = m
        process = p.takeIf { it in m.process } ?: m.defProcess.takeIf { it in m.process } ?: m.process.firstOrNull { "Standard" in it } ?: m.process.first()
        filament = f.takeIf { it in m.filament } ?: m.defFilament.takeIf { it in m.filament } ?: m.filament.firstOrNull { "PLA" in it } ?: m.filament.first()
        reload(); if (mine) useFavourite()
    }
    fun choose(process: String = this.process, filament: String = this.filament) {
        val other = filament != this.filament
        if (other) changes.keys.filter { base.third.has(it) }.forEach { changes.remove(it) } // the heat you chose for PLA is not for PETG
        this.process = process; this.filament = filament; reload(); if (other) useFavourite()
    }

    // --- the user's own settings for each filament
    private val key get() = "${machine?.name}|$filament"
    private var saved by mutableStateOf(store.favourites)
    val favourite: JSONObject? get() = saved.optJSONObject(key)
    val favouriteOn: Boolean get() = favourite?.let { f -> f.optString("process") == process && f.getJSONObject("changes").let { c -> c.length() == changes.size && changes.all { (k, v) -> c.optString(k) == v } } } == true
    fun keepFavourite() { saved = JSONObject(saved.toString()).put(key, JSONObject().put("process", process).put("changes", JSONObject(changes.toMap()))); store.favourites = saved }
    fun dropFavourite() { saved = JSONObject(saved.toString()).apply { remove(key) }; store.favourites = saved }
    fun useFavourite() { val f = favourite ?: return; f.optString("process").let { if (it in machine!!.process) process = it }
        changes.clear(); f.getJSONObject("changes").let { c -> c.keys().forEach { changes[it] = c.getString(it) } }; reload() }

    private fun reload() {
        val m = machine ?: return
        base = Triple(Presets.full("machine", m.vendor, m.name), Presets.full("process", m.vendor, process), Presets.full("filament", m.vendor, filament))
        val pts = base.first.optJSONArray("printable_area")?.strings()?.map { it.split("x").map { v -> v.toFloat() } } ?: emptyList()
        val old = bed
        if (pts.size > 2) bed = floatArrayOf(pts.minOf { it[0] }, pts.minOf { it[1] }, pts.maxOf { it[0] }, pts.maxOf { it[1] })
        round = pts.size > 8
        height = Presets.value(base.first, "printable_height")?.toFloatOrNull() ?: 250f
        if (!old.contentEquals(bed)) items.forEach { it.x += (bed[0] + bed[2] - old[0] - old[2]) / 2; it.y += (bed[1] + bed[3] - old[1] - old[3]) / 2 }
        result = null; save()
    }

    fun value(key: String) = changes[key] ?: base.second.let { Presets.value(it, key) } ?: Presets.value(base.third, key) ?: Presets.value(base.first, key)
    fun original(key: String) = Presets.value(base.second, key) ?: Presets.value(base.third, key) ?: Presets.value(base.first, key)
    fun set(key: String, v: String?) { if (v == null || v == original(key)) changes.remove(key) else changes[key] = v; result = null; save() }
    fun touched() { result = null }

    fun outside(i: Item): Boolean {
        val s = i.size
        if (s[2] > height + 0.01f) return true
        val e = 0.01f
        return i.x - s[0] / 2 < bed[0] - e || i.x + s[0] / 2 > bed[2] + e || i.y - s[1] / 2 < bed[1] - e || i.y + s[1] / 2 > bed[3] + e
    }

    private fun job(text: String, block: suspend () -> Unit) {
        if (busy != null) return
        busy = text; percent = 0; error = null
        scope.launch { try { block() } catch (e: CancellationException) { throw e } catch (e: OutOfMemoryError) { error = tr("القطعة أكبر من ذاكرة الجوال", "The part is too big for this phone's memory") } catch (e: Exception) { error = e.message ?: e.toString() } finally { busy = null } }
    }

    fun open(u: Uri) = job(tr("أفتح الملف", "Opening the file")) {
        val meshes = withContext(Dispatchers.IO) {
            val name = c.contentResolver.query(u, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { if (it.moveToFirst()) it.getString(0) else null } ?: u.lastPathSegment?.substringAfterLast('/') ?: "model.stl"
            val ext = name.substringAfterLast('.', "").lowercase()
            if (ext !in listOf("stl", "3mf", "obj")) throw Exception(tr("أفتح ملفات STL و3MF وOBJ فقط", "Only STL, 3MF and OBJ files open here"))
            val stem = "${System.currentTimeMillis()}"; val f = File(dir, "$stem.$ext")
            (c.contentResolver.openInputStream(u) ?: throw Exception(tr("تعذرت قراءة الملف", "The file cannot be read"))).use { i -> f.outputStream().use { i.copyTo(it) } }
            read(f, File(dir, "$stem.mesh"), name.substringBeforeLast('.'))
        }
        add(meshes)
    }

    private fun read(f: File, out: File, name: String): List<Mesh> {
        val j = Engine.load(JSONObject().put("path", f.path).put("mesh", out.path)); val parts = j.getJSONArray("parts").objects()
        val all = RandomAccessFile(out, "r").use { it.channel.map(FileChannel.MapMode.READ_ONLY, 0, it.length()) }.order(ByteOrder.LITTLE_ENDIAN).asFloatBuffer()
        return parts.mapIndexed { i, p ->
            all.position(p.getInt("offset") * 3); val d = all.slice(); d.limit(p.getInt("count") * 3)
            Mesh(f.path, i, if (parts.size == 1) name else p.optString("name").ifEmpty { "$name ${i + 1}" }, d, p.getInt("count"), p.getBoolean("manifold"))
        }.filter { it.count > 0 }
    }

    private suspend fun add(meshes: List<Mesh>) {
        val new = meshes.map { Item(it).apply { x = (bed[0] + bed[2]) / 2; y = (bed[1] + bed[3]) / 2 } }
        withContext(Dispatchers.Default) { new.forEach { it.box } }
        items.addAll(new); selected = new.lastOrNull(); result = null
        if (items.size > 1 && machine != null) arrangeNow()
    }

    private fun request() = JSONObject().apply {
        val m = machine!!; val d = File(c.cacheDir, "slice").apply { mkdirs() }
        listOf("machine" to base.first, "process" to base.second, "filament" to base.third).forEach { (k, p) ->
            val o = JSONObject(p.toString())
            changes.forEach { (key, v) -> if (o.has(key) || k == "process" && !base.first.has(key) && !base.third.has(key)) Presets.set(o, key, v) }
            File(d, "$k.json").writeText(o.toString()); put(k, File(d, "$k.json").path)
        }
        put("items", JSONArray(items.map { i -> JSONObject().put("path", i.mesh.file).put("part", i.mesh.part).put("name", i.mesh.name).put("matrix", JSONArray(i.m.map { it.toDouble() })).put("x", i.x.toDouble()).put("y", i.y.toDouble()) }))
        put("model", m.name)
    }

    private suspend fun arrangeNow() {
        val q = request(); val list = items.toList()
        val r = withContext(Dispatchers.Default) { Engine.arrange(q) }
        r.getJSONArray("items").objects().forEachIndexed { n, o -> val i = list[n]; if (o.optDouble("turn") != 0.0) i.m = mul(turn(2, Math.toDegrees(o.getDouble("turn")).toFloat()), i.m); i.x = o.getDouble("x").toFloat(); i.y = o.getDouble("y").toFloat() }
        result = null
        if (!r.getBoolean("fits")) error = tr("القطع أكثر مما يسعه السرير", "Not everything fits on the bed")
    }
    fun arrange() { if (machine != null && items.isNotEmpty()) job(tr("أرتب القطع", "Arranging")) { arrangeNow() } }
    fun orient(i: Item) = job(tr("أبحث عن أفضل وضعية", "Finding the best side")) {
        val r = withContext(Dispatchers.Default) { Engine.orient(JSONObject().put("path", i.mesh.file).put("part", i.mesh.part)) }.getJSONArray("matrix")
        val k = scale(i); i.m = FloatArray(9) { (r.getDouble(it) * k).toFloat() }; result = null
    }
    fun scale(i: Item) = sqrt(i.m[0] * i.m[0] + i.m[3] * i.m[3] + i.m[6] * i.m[6])
    fun rescale(i: Item, k: Float) { val f = k / scale(i); if (f.isFinite() && f > 0) { i.m = FloatArray(9) { n -> i.m[n] * f }; result = null } }
    fun copy(i: Item) { val n = Item(i.mesh).apply { m = i.m; x = i.x; y = i.y }; items.add(n); selected = n; result = null; arrange() }
    fun remove(i: Item) { items.remove(i); selected = null; result = null }

    fun slice() = job(tr("أبدأ التقطيع", "Starting")) {
        val d = File(c.cacheDir, "slice"); val name = items.first().mesh.name.replace(Regex("[^\\p{L}\\p{N}._-]+"), "_").take(60)
        val out = File(d, "plate.gcode"); val prv = File(d, "plate-${System.currentTimeMillis()}.prv")
        val q = request().put("gcode", out.path).put("preview", prv.path)
        d.listFiles { f -> f.name.endsWith(".prv") }?.forEach { it.delete() }
        picture?.invoke(512)?.let { File(d, "thumb").writeBytes(it); q.put("thumb", File(d, "thumb").path).put("thumb_size", 512) }
        cancelled = false
        val r = withContext(Dispatchers.Default) { Engine.slice(q) { p, t -> scope.launch(Dispatchers.Main) { if (p >= 0 && busy != null) { percent = maxOf(percent, p); busy = stage(t) } }; !cancelled } }
        if (r.optBoolean("cancelled")) return@job
        result = Result(r.getDouble("seconds"), r.getDouble("grams"), r.getDouble("metres"), r.getInt("layers"), r.getJSONArray("warnings").strings(), out, withContext(Dispatchers.IO) { Preview(prv) }, "$name.gcode")
    }
    fun cancel() { cancelled = true }

    private fun stage(t: String) = if (!arabic) t else when {
        "wall" in t || "perimeter" in t.lowercase() -> "أرسم الجدران"; "infill" in t.lowercase() -> "أحسب الحشو"; "support" in t.lowercase() -> "أبني الدعامات"
        "skirt" in t.lowercase() || "brim" in t.lowercase() -> "أرسم الحافة"; "G-code" in t || "gcode" in t.lowercase() -> "أكتب ملف الطباعة"; else -> "أقطّع"
    }
}
