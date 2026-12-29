package app.tabaqa

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import android.os.Handler
import android.os.Looper
import android.os.ParcelFileDescriptor
import android.system.Os
import android.system.OsConstants
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import kotlinx.coroutines.*
import okhttp3.*
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.MediaType.Companion.toMediaType
import okio.BufferedSink
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.io.IOException
import java.net.Inet4Address
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.Socket
import java.security.MessageDigest
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import javax.net.SocketFactory

data class Printer(val id: String, val name: String, val host: String, val port: Int = 7125, val key: String = "", val small: Boolean = true, val preset: String = "", val away: String = "") { // away: the relay on the home computer, reached over Tailscale
    fun json() = JSONObject().put("id", id).put("name", name).put("host", host).put("port", port).put("key", key).put("small", small).put("preset", preset).put("away", away)
    companion object { fun of(j: JSONObject) = Printer(j.getString("id"), j.getString("name"), j.getString("host"), j.optInt("port", 7125), j.optString("key"), j.optBoolean("small", true), j.optString("preset"), j.optString("away")) }
}

/** Asks for small network packets: some printers' Wi-Fi loses every big one, and then nothing but short replies gets through. */
internal object SmallPackets : SocketFactory() {
    override fun createSocket() = Socket().apply {
        bind(null) // makes the real socket, so the option is there before connecting
        try { ParcelFileDescriptor.fromSocket(this).use { Os.setsockoptInt(it.fileDescriptor, OsConstants.IPPROTO_TCP, 2 /* TCP_MAXSEG */, 400) } } catch (_: Exception) {}
    }
    override fun createSocket(h: String, p: Int) = createSocket().apply { connect(InetSocketAddress(h, p)) }
    override fun createSocket(h: String, p: Int, l: InetAddress?, lp: Int) = createSocket(h, p)
    override fun createSocket(h: InetAddress, p: Int) = createSocket().apply { connect(InetSocketAddress(h, p)) }
    override fun createSocket(h: InetAddress, p: Int, l: InetAddress?, lp: Int) = createSocket(h, p)
}

/** What the screens show, taken from Klipper's status objects. */
data class Status(
    val klippy: String = "", val message: String = "", val state: String = "", val file: String = "", val progress: Float = 0f, val elapsed: Double = 0.0, val total: Double = 0.0,
    val layer: Int = 0, val layers: Int = 0, val z: Double = 0.0, val nozzle: Double? = null, val nozzleTarget: Double = 0.0, val bed: Double? = null, val bedTarget: Double = 0.0,
    val speed: Double = 1.0, val flow: Double = 1.0, val fan: Double? = null, val zOffset: Double = 0.0, val homed: String = "", val filament: Boolean? = null, val used: Double = 0.0,
    val objects: List<String> = emptyList(), val excluded: List<String> = emptyList(), val current: String = "",
) {
    val printing get() = state == "printing"
    val paused get() = state == "paused"
    val active get() = printing || paused
}

data class GFile(val path: String, val size: Long, val modified: Double)
data class Meta(val seconds: Double?, val grams: Double?, val layers: Int?, val thumb: String?)
data class Sample(val nozzle: Float, val bed: Float)

class Moonraker(val p: Printer) {
    enum class Link { CONNECTING, ONLINE, OFFLINE }
    var link by mutableStateOf(Link.CONNECTING); private set
    var error by mutableStateOf(""); private set
    var s by mutableStateOf(Status()); private set
    var meta by mutableStateOf<Meta?>(null); private set
    var thumb by mutableStateOf<Bitmap?>(null); private set
    var macros by mutableStateOf<List<String>>(emptyList()); private set
    val history = mutableStateListOf<Sample>()
    val console = mutableStateListOf<String>()
    var changed: ((Status, Status) -> Unit)? = null // old, new

    val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val ui = Handler(Looper.getMainLooper())
    val http: OkHttpClient = OkHttpClient.Builder().connectTimeout(6, TimeUnit.SECONDS).readTimeout(20, TimeUnit.SECONDS).writeTimeout(60, TimeUnit.SECONDS)
        .pingInterval(15, TimeUnit.SECONDS).apply { if (p.small) socketFactory(SmallPackets) }.build()
    private var ws: WebSocket? = null
    private var closed = false
    private var tries = 0
    private val ids = AtomicInteger()
    private val waiting = HashMap<Int, CompletableDeferred<Any?>>()
    private val raw = JSONObject()
    private var metaFor = ""

    /** Connected through the home computer instead of directly. */
    var remote by mutableStateOf(false); private set
    private val awayHost = p.away.substringBefore(':'); private val awayPort = p.away.substringAfter(':', "").toIntOrNull() ?: 7125
    private fun url(path: String) = if (remote) "http://$awayHost:$awayPort$path" else "http://${p.host}:${p.port}$path"
    private fun request(url: String) = Request.Builder().url(url).apply { if (p.key.isNotEmpty()) header("X-Api-Key", p.key) }

    fun open() {
        if (closed) return
        if (url("/").toHttpUrlOrNull() == null) { link = Link.OFFLINE; error = tr("عنوان الطابعة غير صحيح", "The printer address is not valid"); return }
        link = if (tries == 0) Link.CONNECTING else link
        remote = p.away.isNotEmpty() && tries % 2 == 1 // at home first, then through the home computer, and so on
        ws = (if (p.away.isEmpty()) http else http.newBuilder().connectTimeout(if (remote) 6 else 3, TimeUnit.SECONDS).build()).newWebSocket(request(url("/websocket")).build(), object : WebSocketListener() {
            override fun onOpen(webSocket: WebSocket, response: Response) { ui.post { if (webSocket === ws) scope.launch { begin() } } }
            override fun onMessage(webSocket: WebSocket, text: String) { val j = JSONObject(text); ui.post { if (webSocket === ws) message(j) } }
            override fun onFailure(webSocket: WebSocket, t: Throwable, response: Response?) { ui.post { lost(webSocket, if (response?.code == 401) tr("الطابعة تطلب مفتاح API", "The printer asks for an API key") else "") } }
            override fun onClosed(webSocket: WebSocket, code: Int, reason: String) { ui.post { lost(webSocket, "") } }
        })
    }

    private fun lost(w: WebSocket, why: String) {
        if (w !== ws || closed) return
        val first = p.away.isNotEmpty() && tries == 0
        ws = null; link = if (first) Link.CONNECTING else Link.OFFLINE; error = why
        waiting.values.forEach { it.completeExceptionally(IOException("offline")) }; waiting.clear()
        val wait = if (first) 50L else minOf(30_000L, 1500L shl minOf(if (p.away.isEmpty()) tries else tries / 2, 5)); tries++
        ui.postDelayed({ if (ws == null) open() }, wait)
    }

    fun retry() { if (link != Link.ONLINE) { tries = 0; val old = ws; ws = null; old?.cancel(); open() } }
    fun close() { closed = true; ws?.close(1000, null); scope.cancel(); ui.removeCallbacksAndMessages(null) }

    suspend fun call(method: String, params: JSONObject = JSONObject(), timeout: Long = 20_000): Any? {
        val w = ws ?: throw IOException(tr("الطابعة غير متصلة", "The printer is not connected"))
        val id = ids.incrementAndGet(); val d = CompletableDeferred<Any?>(); waiting[id] = d
        w.send(JSONObject().put("jsonrpc", "2.0").put("method", method).put("params", params).put("id", id).toString())
        return try { withTimeout(timeout) { d.await() } } catch (e: TimeoutCancellationException) { throw IOException(tr("الطابعة لم ترد", "The printer did not answer")) } finally { waiting.remove(id) }
    }

    private suspend fun begin() {
        try {
            val id = JSONObject().put("client_name", "Tabaqa").put("version", BuildConfig.VERSION_NAME).put("type", "mobile").put("url", "https://localhost")
            if (p.key.isNotEmpty()) id.put("api_key", p.key)
            call("server.connection.identify", id)
            link = Link.ONLINE; tries = 0; error = ""
            subscribe()
        } catch (e: IOException) { error = e.message ?: ""; ws?.cancel() }
    }

    private suspend fun subscribe() {
        val info = call("server.info") as JSONObject
        if (!info.optBoolean("klippy_connected") || info.optString("klippy_state") != "ready") {
            val more = try { (call("printer.info") as JSONObject).optString("state_message") } catch (_: IOException) { "" }
            update(JSONObject().put("webhooks", JSONObject().put("state", info.optString("klippy_state", "disconnected")).put("state_message", more)))
            scope.launch { delay(4000); if (link == Link.ONLINE && s.klippy != "ready") try { subscribe() } catch (_: IOException) {} }
            return
        }
        val have = (call("printer.objects.list") as JSONObject).getJSONArray("objects").strings()
        macros = have.filter { it.startsWith("gcode_macro ") }.map { it.removePrefix("gcode_macro ") }.filter { !it.startsWith("_") }.sorted()
        val want = listOf("webhooks", "print_stats", "virtual_sdcard", "display_status", "extruder", "heater_bed", "gcode_move", "toolhead", "exclude_object", "fan", "output_pin fan0", "gcode_macro PRINTER_PARAM")
        val objects = JSONObject(); (want.filter { it in have } + have.filter { it.startsWith("filament_") }).forEach { objects.put(it, JSONObject.NULL) }
        val now = call("printer.objects.subscribe", JSONObject().put("objects", objects)) as JSONObject
        raw.keys().asSequence().toList().forEach { raw.remove(it) }
        update(now.getJSONObject("status"))
        try {
            val t = call("server.temperature_store") as JSONObject
            fun list(k: String) = t.obj(k)?.optJSONArray("temperatures")
            val a = list("extruder"); val b = list("heater_bed"); val n = maxOf(a?.length() ?: 0, b?.length() ?: 0)
            history.clear()
            for (i in maxOf(0, n - 600) until n step 2) history.add(Sample(a?.optDouble(i, 0.0)?.toFloat() ?: 0f, b?.optDouble(i, 0.0)?.toFloat() ?: 0f))
        } catch (_: IOException) {}
    }

    private fun message(j: JSONObject) {
        if (j.has("id")) {
            val d = waiting[j.optInt("id")] ?: return
            val e = j.obj("error")
            if (e != null) d.completeExceptionally(IOException(e.optString("message"))) else d.complete(j.opt("result"))
            return
        }
        val a = j.optJSONArray("params")
        when (j.optString("method")) {
            "notify_status_update" -> a?.optJSONObject(0)?.let { update(it) }
            "notify_gcode_response" -> a?.optString(0)?.let { log(it) }
            "notify_klippy_ready" -> scope.launch { try { subscribe() } catch (_: IOException) {} }
            "notify_klippy_shutdown", "notify_klippy_disconnected" -> scope.launch { try { subscribe() } catch (_: IOException) {} }
        }
    }

    private fun log(t: String) { console.add(t); while (console.size > 300) console.removeAt(0) }

    private fun update(d: JSONObject) {
        d.keys().forEach { k -> val n = d.optJSONObject(k) ?: return@forEach; val o = raw.optJSONObject(k) ?: JSONObject().also { raw.put(k, it) }; n.keys().forEach { o.put(it, n.get(it)) } }
        fun o(k: String) = raw.optJSONObject(k)
        val ps = o("print_stats"); val sd = o("virtual_sdcard"); val gm = o("gcode_move"); val ex = o("exclude_object"); val info = ps?.obj("info")
        val sensors = raw.keys().asSequence().filter { it.startsWith("filament_") }.mapNotNull { raw.optJSONObject(it) }.filter { it.optBoolean("enabled", true) && it.has("filament_detected") }.toList()
        val elapsed = ps?.num("print_duration") ?: 0.0
        val file = ps?.optString("filename") ?: ""
        val old = s
        s = Status(
            klippy = o("webhooks")?.optString("state") ?: "", message = o("webhooks")?.optString("state_message") ?: "",
            state = ps?.optString("state") ?: "", file = file, progress = (sd?.num("progress") ?: o("display_status")?.num("progress") ?: 0.0).toFloat().coerceIn(0f, 1f), elapsed = elapsed, total = ps?.num("total_duration") ?: 0.0,
            layer = info?.num("current_layer")?.toInt() ?: sd?.num("layer")?.toInt() ?: 0, layers = info?.num("total_layer")?.toInt() ?: sd?.num("layer_count")?.toInt() ?: 0,
            z = gm?.optJSONArray("gcode_position")?.optDouble(2, 0.0) ?: 0.0, nozzle = o("extruder")?.num("temperature"), nozzleTarget = o("extruder")?.num("target") ?: 0.0,
            bed = o("heater_bed")?.num("temperature"), bedTarget = o("heater_bed")?.num("target") ?: 0.0, speed = gm?.num("speed_factor") ?: 1.0, flow = gm?.num("extrude_factor") ?: 1.0,
            fan = o("fan")?.num("speed") ?: o("output_pin fan0")?.num("value")?.let { v -> val low = (o("gcode_macro PRINTER_PARAM")?.num("fan0_min") ?: 0.0) / 255; if (v < .004) 0.0 else if (low in .001.. .99) ((v - low) / (1 - low)).coerceIn(0.0, 1.0) else v }, // Creality lifts 1..100% to fan0_min..255 zOffset = gm?.optJSONArray("homing_origin")?.optDouble(2, 0.0) ?: 0.0, homed = o("toolhead")?.optString("homed_axes") ?: "",
            filament = if (sensors.isEmpty()) null else sensors.all { it.optBoolean("filament_detected") }, used = ps?.num("filament_used") ?: 0.0,
            objects = ex?.optJSONArray("objects")?.objects()?.map { it.optString("name") } ?: emptyList(), excluded = ex?.optJSONArray("excluded_objects")?.strings() ?: emptyList(), current = ex?.optString("current_object")?.takeIf { it != "null" } ?: "",
        )
        if (d.has("extruder") || d.has("heater_bed")) { history.add(Sample(s.nozzle?.toFloat() ?: 0f, s.bed?.toFloat() ?: 0f)); while (history.size > 900) history.removeAt(0) }
        if (file != metaFor) { metaFor = file; meta = null; thumb = null; if (file.isNotEmpty()) scope.launch { try { val m = meta(file); val b = m.thumb?.let { picture(it) }; if (metaFor == file) { meta = m; thumb = b } } catch (_: IOException) {} } }
        if (old != s) changed?.invoke(old, s)
    }

    /** Seconds left: the slicer's estimate at first, what this print really takes as it goes on. */
    fun left(): Double? {
        val g = s.progress.toDouble(); val e = meta?.seconds
        val byFile = if (g > 0.02 && s.elapsed > 60) s.elapsed / g - s.elapsed else null
        val bySlicer = e?.let { maxOf(0.0, it - s.elapsed) }
        return if (byFile == null) bySlicer else if (bySlicer == null) byFile else byFile * g + bySlicer * (1 - g)
    }

    // --- commands
    suspend fun gcode(line: String) { log("> $line"); call("printer.gcode.script", JSONObject().put("script", line), 180_000) }
    suspend fun heat(heater: String, t: Int) = gcode("SET_HEATER_TEMPERATURE HEATER=$heater TARGET=$t")
    suspend fun move(axis: String, mm: Double) = gcode("SAVE_GCODE_STATE NAME=tabaqa_move\nG91\nG1 $axis$mm F${if (axis == "Z") 600 else 6000}\nRESTORE_GCODE_STATE NAME=tabaqa_move")
    suspend fun start(file: String) { call("printer.print.start", JSONObject().put("filename", file), 180_000) }

    // --- files
    private suspend fun <T> io(f: () -> T): T = withContext(Dispatchers.IO) { f() }
    private fun get(path: String): JSONObject = http.newCall(request(url(path)).build()).execute().use { r -> val t = r.body!!.string(); if (!r.isSuccessful) throw IOException("HTTP ${r.code}"); JSONObject(t) }
    private fun enc(path: String) = path.split("/").joinToString("/") { java.net.URLEncoder.encode(it, "UTF-8").replace("+", "%20") }
    suspend fun files() = io { get("/server/files/list?root=gcodes").getJSONArray("result").objects().map { GFile(it.getString("path"), it.optLong("size"), it.optDouble("modified")) }.sortedByDescending { it.modified } }
    suspend fun meta(file: String): Meta = io {
        val m = get("/server/files/metadata?filename=" + java.net.URLEncoder.encode(file, "UTF-8")).getJSONObject("result")
        val t = m.optJSONArray("thumbnails")?.objects()?.maxByOrNull { it.optInt("width") }?.optString("relative_path")
        Meta(m.num("estimated_time"), m.num("filament_weight_total"), m.num("layer_count")?.toInt(), t?.let { (file.substringBeforeLast('/', "").let { d -> if (d.isEmpty()) "" else "$d/" }) + it })
    }
    suspend fun picture(path: String): Bitmap? = io { http.newCall(request(url("/server/files/gcodes/" + enc(path))).build()).execute().use { r -> if (r.isSuccessful) r.body!!.bytes().let { BitmapFactory.decodeByteArray(it, 0, it.size) } else null } }
    suspend fun delete(path: String) = io { http.newCall(request(url("/server/files/gcodes/" + enc(path))).delete().build()).execute().use { if (!it.isSuccessful) throw IOException("HTTP ${it.code}") } }

    /** Sends the file and lets the printer compare its checksum. Printing is a separate step. */
    suspend fun upload(f: File, name: String, step: (Float) -> Unit) = io {
        val sum = MessageDigest.getInstance("SHA-256").let { d -> f.inputStream().use { i -> val b = ByteArray(65536); while (true) { val n = i.read(b); if (n < 0) break; d.update(b, 0, n) } }; d.digest().joinToString("") { "%02x".format(it) } }
        val file = object : RequestBody() {
            override fun contentType() = "application/octet-stream".toMediaType()
            override fun contentLength() = f.length()
            override fun writeTo(sink: BufferedSink) { var done = 0L; f.inputStream().use { i -> val b = ByteArray(16384); while (true) { val n = i.read(b); if (n < 0) break; sink.write(b, 0, n); sink.flush(); done += n; step(done.toFloat() / f.length()) } } }
        }
        val body = MultipartBody.Builder().setType(MultipartBody.FORM).addFormDataPart("root", "gcodes").addFormDataPart("checksum", sum).addFormDataPart("print", "false").addFormDataPart("file", name, file).build()
        http.newCall(request(url("/server/files/upload")).post(body).build()).execute().use { r -> if (!r.isSuccessful) throw IOException(tr("رفضت الطابعة الملف", "The printer refused the file") + " (${r.code})") }
    }

    // --- camera
    data class Cam(val name: String, val stream: String, val snapshot: String, val turn: Int, val flipH: Boolean, val flipV: Boolean)
    suspend fun cameras(): List<Cam> = io {
        get("/server/webcams/list").getJSONObject("result").getJSONArray("webcams").objects().filter { it.optBoolean("enabled", true) }.map { Cam(it.optString("name"), it.optString("stream_url"), it.optString("snapshot_url"), it.optInt("rotation"), it.optBoolean("flip_horizontal"), it.optBoolean("flip_vertical")) }
    }

    /** Shows the camera until cancelled. Addresses without a host may be behind the web page or on the camera's own port. */
    suspend fun watch(cam: Cam, frame: (Bitmap) -> Unit) {
        fun full(u: String): List<String> = if (remote) listOf("http://$awayHost:${awayPort + 1}/" + if (u.startsWith("http")) u.substringAfter("://").substringAfter('/', "") else if ('?' in u) "?" + u.substringAfter('?') else "") else if (u.startsWith("http")) listOf(u) else listOf("http://${p.host}:8080/" + (if ('?' in u) "?" + u.substringAfter('?') else ""), "http://${p.host}:4408$u", "http://${p.host}$u", "http://${p.host}:4409$u")
        var good: String? = null
        while (true) {
            for (u in good?.let { listOf(it) } ?: full(cam.stream.ifEmpty { cam.snapshot })) {
                val c = http.newBuilder().readTimeout(12, TimeUnit.SECONDS).build().newCall(Request.Builder().url(u.toHttpUrlOrNull() ?: continue).build())
                try {
                    withContext(Dispatchers.IO) { coroutineScope { val stop = launch { try { awaitCancellation() } finally { c.cancel() } }; runInterruptible { c.execute().use { r -> if (r.isSuccessful) jpegs(r) { b -> good = u; ui.post { frame(b) } } } }; stop.cancel() } }
                } catch (_: IOException) {}
                currentCoroutineContext().ensureActive()
                if (good != null) break
            }
            delay(if (good == null) 8000 else 1000)
        }
    }

    /** Cuts pictures out of the stream by the JPEG start and end marks, whatever the headers between them say. */
    private fun jpegs(r: Response, frame: (Bitmap) -> Unit): Boolean {
        val type = r.header("Content-Type") ?: ""
        if (!type.startsWith("multipart") && !type.startsWith("image/jpeg")) return false
        val i = r.body!!.byteStream().buffered(65536); val out = java.io.ByteArrayOutputStream(65536); var last = 0; var on = false
        while (true) {
            val b = i.read(); if (b < 0) return true
            if (!on) { if (last == 0xFF && b == 0xD8) { on = true; out.reset(); out.write(0xFF); out.write(0xD8) } }
            else { out.write(b); if (last == 0xFF && b == 0xD9) { on = false; val a = out.toByteArray(); BitmapFactory.decodeByteArray(a, 0, a.size)?.let(frame) }; if (out.size() > 8_000_000) { on = false; out.reset() } }
            last = b
        }
    }

    /** One picture from the camera. */
    suspend fun shot(cam: Cam): Bitmap? = withTimeoutOrNull(15_000) { coroutineScope { val got = CompletableDeferred<Bitmap>(); val j = launch { watch(cam) { got.complete(it) } }; try { got.await() } finally { j.cancel() } } }

    companion object {
        class Home(val net: Network, val own: Int, val first: Int, val last: Int, val text: String)
        private fun ip(n: Int) = "${n ushr 24}.${n shr 16 and 255}.${n shr 8 and 255}.${n and 255}"

        /** The Wi-Fi or cable networks, also while a VPN such as Tailscale is on: then the "active" network is the VPN, and the printer is not there. */
        @Suppress("DEPRECATION") fun homes(cm: ConnectivityManager): List<Home> = cm.allNetworks.toList().filter { n -> cm.getNetworkCapabilities(n)?.let { (it.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) || it.hasTransport(NetworkCapabilities.TRANSPORT_ETHERNET)) && !it.hasTransport(NetworkCapabilities.TRANSPORT_VPN) } == true }
            .flatMap { n -> cm.getLinkProperties(n)?.linkAddresses.orEmpty().mapNotNull { a -> val v4 = a.address as? Inet4Address ?: return@mapNotNull null
                val own = v4.address.fold(0) { x, b -> (x shl 8) or (b.toInt() and 255) }; val bits = a.prefixLength.coerceIn(21, 30); val mask = -1 shl (32 - bits) // home networks can be larger than 254 addresses
                Home(n, own, (own and mask) + 1, (own or mask.inv()) - 1, "${ip(own and mask)}/$bits") } }

        /** Looks for Moonraker at every address of the home network, nearest first. [fresh]: also for Creality printers that do not have it yet. */
        suspend fun scan(cm: ConnectivityManager, step: (Float) -> Unit, fresh: Boolean = false, found: (Printer) -> Unit) = withContext(Dispatchers.IO.limitedParallelism(160)) {
            val all = homes(cm).flatMap { h -> (h.first..h.last).sortedBy { kotlin.math.abs(it - h.own) }.map { h to it } }; val done = AtomicInteger()
            coroutineScope { all.forEach { (h, n) -> launch {
                val name = ask(h.net, ip(n), fresh); val d = done.incrementAndGet()
                if (name != null || d % 16 == 0) withContext(Dispatchers.Main) { step(d.toFloat() / all.size); if (name != null) found(Printer("", name, ip(n))) }
            } } }
        }
        /** The printer's name if Moonraker answers at this address. */
        private fun ask(net: Network, host: String, fresh: Boolean): String? = try {
            SmallPackets.createSocket().use { k -> try { net.bindSocket(k) } catch (_: IOException) {} // some VPNs forbid it, but still leave home addresses alone
                k.connect(InetSocketAddress(host, 7125), 2500); k.soTimeout = 6000
                k.getOutputStream().write("GET /printer/info HTTP/1.1\r\nHost: $host\r\nConnection: close\r\n\r\n".toByteArray())
                val t = String(k.getInputStream().readBytes().let { if (it.size > 20_000) it.copyOf(20_000) else it })
                when { "\"hostname\"" in t -> Regex("\"hostname\":\\s*\"([^\"]*)\"").find(t)?.groupValues?.get(1)?.ifEmpty { null } ?: "Klipper"; "klippy" in t.lowercase() || t.startsWith("HTTP/1.1 401") -> "Klipper"; else -> null } }
        } catch (e: java.net.ConnectException) { if (fresh && "refused" in (e.message ?: "").lowercase()) creality(net, host) else null } catch (_: IOException) { null } // refused: something is there, without Moonraker
        /** Creality's own page, on every printer of theirs that has Klipper inside. */
        private fun creality(net: Network, host: String): String? = try {
            SmallPackets.createSocket().use { k -> try { net.bindSocket(k) } catch (_: IOException) {}
                k.connect(InetSocketAddress(host, 80), 2500); k.soTimeout = 6000; k.getOutputStream().write("GET / HTTP/1.1\r\nHost: $host\r\nConnection: close\r\n\r\n".toByteArray())
                val b = ByteArray(8192); var n = 0; val i = k.getInputStream(); while (n < b.size) { val d = i.read(b, n, b.size - n); if (d < 0) break; n += d; if ("<title>Creality</title>" in String(b, 0, n)) return "Creality" }; null }
        } catch (_: IOException) { null }
    }
}
