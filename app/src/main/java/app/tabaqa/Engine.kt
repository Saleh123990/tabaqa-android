package app.tabaqa

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.util.zip.ZipFile

class EngineException(message: ByteArray) : RuntimeException(String(message))
interface Step { fun step(percent: Int, text: ByteArray): Boolean }

/** OrcaSlicer's engine, see engine/core/slicer.hpp for the requests. Every call blocks. */
object Engine {
    private external fun init(data: ByteArray, tmp: ByteArray)
    private external fun load(q: ByteArray): ByteArray
    private external fun orient(q: ByteArray): ByteArray
    private external fun arrange(q: ByteArray): ByteArray
    private external fun slice(q: ByteArray, step: Step): ByteArray
    private var ready = false

    @Synchronized fun start(c: Context) {
        if (ready) return
        System.loadLibrary("engine")
        val data = File(c.filesDir, "engine").apply { File(this, "info").mkdirs() }
        c.assets.open("engine/info/nozzle_info.json").use { i -> File(data, "info/nozzle_info.json").outputStream().use { i.copyTo(it) } }
        init(data.path.toByteArray(), c.cacheDir.path.toByteArray())
        ready = true
    }

    fun load(q: JSONObject) = JSONObject(String(load(q.toString().toByteArray())))
    fun orient(q: JSONObject) = JSONObject(String(orient(q.toString().toByteArray())))
    fun arrange(q: JSONObject) = JSONObject(String(arrange(q.toString().toByteArray())))
    fun slice(q: JSONObject, step: (Int, String) -> Boolean) = JSONObject(String(slice(q.toString().toByteArray(), object : Step {
        override fun step(percent: Int, text: ByteArray) = step(percent, String(text))
    })))
}

/** OrcaSlicer's presets (assets/presets.zip, made by tools/presets.py). */
object Presets {
    class Machine(val name: String, val vendor: String, val model: String, val nozzle: String, val process: List<String>, val filament: List<String>, val defProcess: String, val defFilament: String)
    private lateinit var zip: ZipFile
    lateinit var machines: List<Machine>; private set
    private val cache = HashMap<String, JSONObject>()

    @Synchronized fun start(c: Context) {
        if (::machines.isInitialized) return
        val f = File(c.filesDir, "presets-${BuildConfig.VERSION_CODE}.zip")
        if (!f.exists()) {
            c.filesDir.listFiles { x -> x.name.startsWith("presets-") }?.forEach { it.delete() }
            val t = File(f.path + ".tmp"); c.assets.open("presets.zip").use { i -> t.outputStream().use { i.copyTo(it) } }; t.renameTo(f)
        }
        zip = ZipFile(f)
        val j = JSONObject(read("index.json")!!); val names = j.getJSONArray("names").strings()
        machines = j.getJSONArray("printers").objects().map { p ->
            fun list(k: String) = p.getJSONArray(k).let { a -> List(a.length()) { names[a.getInt(it)] } }
            Machine(p.getString("n"), p.getString("v"), p.getString("m"), p.getString("d"), list("p"), list("f"), p.getString("dp"), p.getString("df"))
        }
    }

    private fun read(path: String) = zip.getEntry(path)?.let { e -> zip.getInputStream(e).use { String(it.readBytes()) } }
    fun machine(name: String) = machines.firstOrNull { it.name == name }

    /** A preset with everything it inherits, ready for the engine. */
    @Synchronized fun full(kind: String, vendor: String, name: String): JSONObject = cache.getOrPut("$kind/$vendor/$name") {
        val (v, text) = read("$kind/$vendor/$name")?.let { vendor to it } ?: ("OrcaFilamentLibrary" to read("$kind/OrcaFilamentLibrary/$name")) 
        val own = JSONObject(text ?: error("no preset $kind/$vendor/$name"))
        val parent = own.optString("inherits")
        val out = if (parent.isEmpty()) JSONObject() else JSONObject(full(kind, v, parent).toString())
        own.keys().forEach { out.put(it, own.get(it)) }
        out.remove("inherits"); out.put("from", "system"); out.put("name", name)
        out
    }

    /** Text of a setting: the first value when the preset keeps one per nozzle. */
    fun value(p: JSONObject, key: String): String? = when (val v = p.opt(key)) { null -> null; is JSONArray -> v.optString(0); else -> v.toString() }
    fun set(p: JSONObject, key: String, value: String) {
        val old = p.opt(key)
        p.put(key, if (old is JSONArray) JSONArray().apply { repeat(maxOf(1, old.length())) { put(value) } } else value)
    }
}

fun JSONArray.strings() = List(length()) { getString(it) }
fun JSONArray.objects() = List(length()) { getJSONObject(it) }
fun JSONObject.num(k: String): Double? = optDouble(k).takeIf { !it.isNaN() }
fun JSONObject.obj(k: String): JSONObject? = optJSONObject(k)
