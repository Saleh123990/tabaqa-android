package app.tabaqa

import android.app.*
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.graphics.drawable.Icon
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.os.PowerManager
import androidx.compose.runtime.*
import org.json.JSONArray
import org.json.JSONObject
import java.util.Calendar
import java.util.Locale
import kotlin.math.roundToInt

var arabic by mutableStateOf(Locale.getDefault().language == "ar")
fun tr(ar: String, en: String) = if (arabic) ar else en

/** 2:05 hours, or minutes when shorter. */
fun time(sec: Double?): String {
    if (sec == null) return "–"
    val m = (sec / 60).roundToInt()
    return when { m < 1 -> tr("أقل من دقيقة", "under a minute"); m < 60 -> "$m ${tr("د", "min")}"; else -> "${m / 60} ${tr("س", "h")} ${m % 60} ${tr("د", "min")}" }
}
fun clock(inSec: Double): String { val c = Calendar.getInstance().apply { add(Calendar.SECOND, inSec.toInt()) }; val h = c.get(Calendar.HOUR); return "%d:%02d %s".format(Locale.US, if (h == 0) 12 else h, c.get(Calendar.MINUTE), if (c.get(Calendar.AM_PM) == 0) tr("ص", "am") else tr("م", "pm")) }
fun n1(v: Double) = String.format(Locale.US, "%.1f", v)

class Store(c: Context) {
    private val p = c.getSharedPreferences("tabaqa", Context.MODE_PRIVATE)
    var printers by mutableStateOf(JSONArray(p.getString("printers", "[]")).objects().map { Printer.of(it) }); private set
    var current by mutableStateOf(p.getString("current", "") ?: ""); private set
    var slicer: JSONObject get() = JSONObject(p.getString("slicer", "{}")!!); set(v) { p.edit().putString("slicer", v.toString()).apply() }
    var language: String get() = p.getString("language", "") ?: ""; set(v) { p.edit().putString("language", v).apply(); arabic = if (v.isEmpty()) Locale.getDefault().language == "ar" else v == "ar" }
    private var _follow by mutableStateOf(p.getBoolean("follow", true))
    var follow: Boolean get() = _follow; set(v) { _follow = v; p.edit().putBoolean("follow", v).apply() }
    private var _lapse by mutableStateOf(p.getBoolean("lapse", false))
    var lapse: Boolean get() = _lapse; set(v) { _lapse = v; p.edit().putBoolean("lapse", v).apply() }
    var widget: JSONObject get() = JSONObject(p.getString("widget", "{}")!!); set(v) { p.edit().putString("widget", v.toString()).apply() }
    /** The user's own settings for a filament on a printer: "printer|filament" to {process, changes}. */
    var favourites: JSONObject get() = JSONObject(p.getString("favourites", "{}")!!); set(v) { p.edit().putString("favourites", v.toString()).apply() }
    private var _theme by mutableStateOf(p.getString("theme", "") ?: "")
    /** "" follows the phone, or "light" or "dark". */
    var theme: String get() = _theme; set(v) { _theme = v; p.edit().putString("theme", v).apply() }
    private var _wallpaper by mutableStateOf(p.getBoolean("wallpaper", false))
    /** Material You: colours from the phone's wallpaper, Android 12 and later. */
    var wallpaper: Boolean get() = _wallpaper; set(v) { _wallpaper = v; p.edit().putBoolean("wallpaper", v).apply() }
    private var _black by mutableStateOf(p.getBoolean("black", false))
    var black: Boolean get() = _black; set(v) { _black = v; p.edit().putBoolean("black", v).apply() }
    init { language = language }
    fun put(x: Printer) { save(if (printers.any { it.id == x.id }) printers.map { if (it.id == x.id) x else it } else printers + x); if (current.isEmpty()) use(x.id) }
    fun drop(id: String) { save(printers.filter { it.id != id }); if (current == id) use(printers.firstOrNull()?.id ?: "") }
    fun use(id: String) { current = id; p.edit().putString("current", id).apply() }
    private fun save(l: List<Printer>) { printers = l; p.edit().putString("printers", JSONArray(l.map { it.json() }).toString()).apply() }
}

class TabaqaApp : Application() {
    lateinit var store: Store
    val lapse by lazy { Lapse(this) }
    val screen by lazy { ScreenSetup(this) }
    var link by mutableStateOf<Moonraker?>(null); private set
    private var users = 0 // the screen and the notification service both keep the connection open
    private val ui = Handler(Looper.getMainLooper())

    override fun onCreate() {
        super.onCreate(); store = Store(this)
        getSystemService(NotificationManager::class.java).apply {
            createNotificationChannel(NotificationChannel("progress", tr("تقدم الطباعة", "Print progress"), NotificationManager.IMPORTANCE_LOW))
            createNotificationChannel(NotificationChannel("events", tr("انتهت أو توقفت الطباعة", "Print finished or stopped"), NotificationManager.IMPORTANCE_HIGH))
        }
    }

    fun hold() { users++; ui.removeCallbacksAndMessages(null); connect() }
    fun release() { users--; if (users == 0) ui.postDelayed({ if (users == 0) { link?.close(); link = null } }, 4000) }
    fun connect() {
        val p = store.printers.firstOrNull { it.id == store.current }
        if (link?.p == p && link != null) return
        link?.close(); link = null
        if (p != null && users > 0) link = Moonraker(p).also { m -> m.changed = { a, b -> event(m, a, b) }; m.open() }
    }

    private fun event(m: Moonraker, a: Status, b: Status) {
        Widget.keep(this, m); lapse.tick(m)
        if (b.active && (store.follow || store.lapse) && MonitorService.on == null) try { startForegroundService(Intent(this, MonitorService::class.java)) } catch (_: Exception) {}
        MonitorService.on?.refresh(m)
        if (a.state.isEmpty() || a.file != b.file || !store.follow) return
        val f = b.file.substringAfterLast('/').removeSuffix(".gcode")
        if (a.paused && b.printing) getSystemService(NotificationManager::class.java).cancel(2) // "paused" is over
        when {
            a.active && b.state == "complete" -> tell(tr("اكتملت الطباعة", "Print finished"), tr("خلال ${time(b.total)}: $f", "In ${time(b.total)}: $f"))
            a.active && b.state == "error" -> tell(tr("توقفت الطباعة بسبب خطأ", "The print stopped with an error"), b.message.ifEmpty { f })
            a.printing && b.paused -> tell(if (b.filament == false) tr("انتهى الفتيل، الطباعة متوقفة", "Out of filament, print paused") else tr("الطباعة متوقفة مؤقتاً", "Print paused"), f)
            a.active && b.klippy == "shutdown" && a.klippy == "ready" -> tell(tr("الطابعة أوقفت نفسها", "The printer shut down"), b.message)
        }
    }

    fun intent(): PendingIntent = PendingIntent.getActivity(this, 0, Intent(this, MainActivity::class.java), PendingIntent.FLAG_IMMUTABLE)
    private fun tell(title: String, text: String) = getSystemService(NotificationManager::class.java).notify(2, Notification.Builder(this, "events").setSmallIcon(R.drawable.icon_flat).setContentTitle(title).setContentText(text).setStyle(Notification.BigTextStyle().bigText(text)).setContentIntent(intent()).setAutoCancel(true).build())
}

/** Keeps the connection while something prints, and shows how far it is. */
class MonitorService : Service() {
    private val app get() = application as TabaqaApp
    private var wake: PowerManager.WakeLock? = null
    private var last = ""; private var idle: Runnable? = null
    private val ui = Handler(Looper.getMainLooper())

    override fun onBind(i: Intent?): IBinder? = null
    override fun onCreate() {
        super.onCreate(); on = this; app.hold()
        startForeground(1, build(app.link), ServiceInfo.FOREGROUND_SERVICE_TYPE_CONNECTED_DEVICE)
        wake = getSystemService(PowerManager::class.java).newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "tabaqa:print").apply { acquire(48 * 3600_000L) }
    }
    override fun onStartCommand(i: Intent?, f: Int, id: Int): Int { app.link?.let { refresh(it) }; return START_NOT_STICKY }
    override fun onDestroy() { on = null; ui.removeCallbacksAndMessages(null); wake?.release(); app.release(); super.onDestroy() }

    fun refresh(m: Moonraker) {
        val s = m.s
        if (app.lapse.busy) return
        if (!s.active && s.state.isNotEmpty() || !app.store.follow && !app.store.lapse) { stopForeground(STOP_FOREGROUND_REMOVE); stopSelf(); return }
        val key = "${s.state} ${(s.progress * 100).toInt()} ${s.layer} ${m.left()?.div(60)?.toInt()}"
        if (key != last) { last = key; getSystemService(NotificationManager::class.java).notify(1, build(m)) }
    }
    private fun build(m: Moonraker?): Notification {
        val s = m?.s ?: Status(); val pc = (s.progress * 100).toInt(); val left = m?.left()
        val title = if (s.paused) tr("متوقفة مؤقتاً عند $pc%", "Paused at $pc%") else if (left != null) tr("$pc%، باقي ${time(left)}", "$pc%, ${time(left)} left") else "$pc%"
        val text = s.file.substringAfterLast('/').removeSuffix(".gcode") + if (left != null && s.printing) tr("، تنتهي ${clock(left)}", ", done at ${clock(left)}") else ""
        return Notification.Builder(this, "progress").setSmallIcon(R.drawable.icon_flat).setContentTitle(title).setContentText(text).setProgress(100, pc, false).setOngoing(true).setOnlyAlertOnce(true).setContentIntent(app.intent())
            .apply { m?.thumb?.let { setLargeIcon(Icon.createWithBitmap(it)) } }.build()
    }
    companion object { var on: MonitorService? = null }
}
