package app.tabaqa

import android.app.Notification
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.ContentValues
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Matrix
import android.media.*
import android.net.Uri
import android.os.Environment
import android.provider.MediaStore
import androidx.compose.runtime.*
import kotlinx.coroutines.*
import java.io.File
import java.io.IOException
import kotlin.math.*

/** Timelapse: one camera picture per layer while something prints, joined into a video at the end. The printer itself is never told to do anything. */
class Lapse(private val app: TabaqaApp) {
    private val dir = File(app.filesDir, "lapse").apply { mkdirs() }; private val about = File(dir, "about")
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    var count by mutableIntStateOf(shots().size); private set
    var making by mutableStateOf(false); private set
    /** The service must stay alive for this. */
    val busy get() = making || taking
    private var taking = false; private var last = -1; private var cam: Moonraker.Cam? = null; private var camOf: Moonraker? = null

    private fun shots() = dir.listFiles { f -> f.name.endsWith(".jpg") }.orEmpty().sortedBy { it.name }

    fun tick(m: Moonraker) {
        val s = m.s; if (s.state.isEmpty() || making) return
        val was = if (about.exists()) about.readText() else "" // printer and file the pictures belong to
        val now = m.p.id + "\n" + s.file
        if (count > 0 && !taking && was.substringBefore('\n') == m.p.id && (!s.active || was != now)) return finish(was.substringAfter('\n'))
        if (!app.store.lapse || !s.printing || taking) return
        // a layer each, but no more than about 900 pictures; without layer numbers, every half per cent
        val at = if (s.layers > 0) s.layer / max(1, ceil(s.layers / 900.0).toInt()) else (s.progress * 200).toInt()
        if (at == last || at == 0) return
        taking = true
        scope.launch { try {
            if (camOf !== m || cam == null) { cam = m.cameras().firstOrNull(); camOf = m }
            val b = cam?.let { m.shot(it) }
            if (b != null) { withContext(Dispatchers.IO) { if (was != now) { shots().forEach { it.delete() }; about.writeText(now) }; File(dir, "%05d.jpg".format((shots().lastOrNull()?.name?.take(5)?.toInt() ?: 0) + 1)).outputStream().use { turned(b, cam!!).compress(Bitmap.CompressFormat.JPEG, 88, it) }; count = shots().size }; last = at }
        } catch (_: IOException) {} finally { taking = false; if (!m.s.active) { tick(m); MonitorService.on?.refresh(m) } } } // it may have ended meanwhile
    }
    private fun turned(b: Bitmap, c: Moonraker.Cam) = if (c.turn == 0 && !c.flipH && !c.flipV) b else Bitmap.createBitmap(b, 0, 0, b.width, b.height, Matrix().apply { postScale(if (c.flipH) -1f else 1f, if (c.flipV) -1f else 1f); postRotate(c.turn.toFloat()) }, true)

    private fun finish(file: String) {
        val all = shots(); last = -1
        if (all.size < 10) { all.forEach { it.delete() }; about.delete(); count = 0; return } // too short to be a video
        making = true
        scope.launch { try {
            val name = file.substringAfterLast('/').removeSuffix(".gcode"); val u = withContext(Dispatchers.Default) { save(all, name) }
            all.forEach { it.delete() }; about.delete(); count = 0
            app.getSystemService(NotificationManager::class.java).notify(3, Notification.Builder(app, "progress").setSmallIcon(R.drawable.icon_flat).setContentTitle(tr("التصوير المتتابع جاهز", "The timelapse is ready")).setContentText(name).setAutoCancel(true)
                .setContentIntent(PendingIntent.getActivity(app, 3, Intent(Intent.ACTION_VIEW).setDataAndType(u, "video/mp4").addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_ACTIVITY_NEW_TASK), PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)).build())
        } catch (e: Exception) { android.util.Log.e("tabaqa", "timelapse", e); File(dir, "failed").apply { deleteRecursively(); mkdirs() }.let { d -> all.forEach { it.renameTo(File(d, it.name)) } }; about.delete(); count = 0 } finally { making = false; MonitorService.on?.let { s -> app.link?.let { s.refresh(it) } } } }
    }

    private fun save(all: List<File>, name: String): Uri {
        val tmp = File(app.cacheDir, "lapse.mp4"); movie(all, tmp)
        val r = app.contentResolver; val v = ContentValues().apply { put(MediaStore.Video.Media.DISPLAY_NAME, "$name.mp4"); put(MediaStore.Video.Media.MIME_TYPE, "video/mp4"); put(MediaStore.Video.Media.RELATIVE_PATH, Environment.DIRECTORY_MOVIES + "/Tabaqa"); put(MediaStore.Video.Media.IS_PENDING, 1) }
        val u = r.insert(MediaStore.Video.Media.getContentUri(MediaStore.VOLUME_EXTERNAL_PRIMARY), v) ?: throw IOException("gallery")
        r.openOutputStream(u)!!.use { o -> tmp.inputStream().use { it.copyTo(o) } }; tmp.delete()
        r.update(u, ContentValues().apply { put(MediaStore.Video.Media.IS_PENDING, 0) }, null, null); return u
    }

    /** H.264 in MP4: 30 pictures a second, slower for short prints so that the video lasts about 8 seconds. The last picture stays for 2 seconds. */
    private fun movie(all: List<File>, out: File) {
        val one = BitmapFactory.decodeFile(all[0].path); val k = min(1.0, 1920.0 / max(one.width, one.height)); val w = (one.width * k).toInt() / 16 * 16; val h = (one.height * k).toInt() / 16 * 16
        val fps = (all.size / 8).coerceIn(8, 30); val total = all.size + fps * 2
        val f = MediaFormat.createVideoFormat("video/avc", w, h).apply { setInteger(MediaFormat.KEY_COLOR_FORMAT, MediaCodecInfo.CodecCapabilities.COLOR_FormatYUV420Flexible); setInteger(MediaFormat.KEY_BIT_RATE, (w * h * fps * .18).toInt().coerceIn(1_500_000, 14_000_000)); setInteger(MediaFormat.KEY_FRAME_RATE, fps); setInteger(MediaFormat.KEY_I_FRAME_INTERVAL, 1)
            setInteger(MediaFormat.KEY_COLOR_STANDARD, MediaFormat.COLOR_STANDARD_BT709); setInteger(MediaFormat.KEY_COLOR_RANGE, MediaFormat.COLOR_RANGE_LIMITED); setInteger(MediaFormat.KEY_COLOR_TRANSFER, MediaFormat.COLOR_TRANSFER_SDR_VIDEO) }
        val c = MediaCodec.createEncoderByType("video/avc"); val mux = MediaMuxer(out.path, MediaMuxer.OutputFormat.MUXER_OUTPUT_MPEG_4); var track = -1
        try {
            c.configure(f, null, null, MediaCodec.CONFIGURE_FLAG_ENCODE); c.start()
            val info = MediaCodec.BufferInfo(); var i = 0; var ended = false; val px = IntArray(w * h)
            while (true) {
                if (!ended) { val b = c.dequeueInputBuffer(10_000)
                    if (b >= 0) { val t = i * 1_000_000L / fps
                        if (i == total) { c.queueInputBuffer(b, 0, 0, t, MediaCodec.BUFFER_FLAG_END_OF_STREAM); ended = true }
                        else { if (i < all.size) BitmapFactory.decodeFile(all[i].path)?.let { (if (it.width == w && it.height == h) it else Bitmap.createScaledBitmap(it, w, h, true)).getPixels(px, 0, w, 0, 0, w, h) }
                            yuv(px, w, h, c.getInputImage(b)!!); c.queueInputBuffer(b, 0, w * h * 3 / 2, t, 0); i++ } } }
                var o = c.dequeueOutputBuffer(info, 10_000)
                while (o != MediaCodec.INFO_TRY_AGAIN_LATER) {
                    if (o == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED) { track = mux.addTrack(c.outputFormat); mux.start() }
                    else if (o >= 0) { if (info.size > 0 && info.flags and MediaCodec.BUFFER_FLAG_CODEC_CONFIG == 0) mux.writeSampleData(track, c.getOutputBuffer(o)!!, info); c.releaseOutputBuffer(o, false); if (info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM != 0) { mux.stop(); return } }
                    o = c.dequeueOutputBuffer(info, 0)
                }
            }
        } finally { c.release(); mux.release() }
    }
    private fun yuv(p: IntArray, w: Int, h: Int, im: Image) { // BT.709, limited range
        val (y, u, v) = im.planes; val yb = y.buffer; val ub = u.buffer; val vb = v.buffer
        for (j in 0 until h) for (i in 0 until w) { val c = p[j * w + i]; val r = c shr 16 and 255; val g = c shr 8 and 255; val b = c and 255
            yb.put(j * y.rowStride + i * y.pixelStride, (16 + (47 * r + 157 * g + 16 * b + 128 shr 8)).toByte())
            if (i and 1 == 0 && j and 1 == 0) { val n = j / 2 * u.rowStride + i / 2 * u.pixelStride; val m = j / 2 * v.rowStride + i / 2 * v.pixelStride; ub.put(n, (128 + (-26 * r - 87 * g + 112 * b + 128 shr 8)).toByte()); vb.put(m, (128 + (112 * r - 102 * g - 10 * b + 128 shr 8)).toByte()) } }
    }
}
