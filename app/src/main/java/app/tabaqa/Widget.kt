package app.tabaqa

import android.app.PendingIntent
import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProvider
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.view.View
import android.widget.RemoteViews
import kotlinx.coroutines.*
import org.json.JSONObject

/** Progress on the home screen. While the app follows a print it is told every change; otherwise Android wakes it every half hour, or the user taps refresh. */
class Widget : AppWidgetProvider() {
    override fun onUpdate(c: Context, w: AppWidgetManager, ids: IntArray) { draw(c); fetch(c) }
    override fun onReceive(c: Context, i: Intent) { if (i.action == "refresh") { draw(c, true); fetch(c) } else super.onReceive(c, i) }

    private fun fetch(c: Context) {
        val app = c.applicationContext as TabaqaApp; val p = app.store.printers.firstOrNull { it.id == app.store.current } ?: return
        app.link?.let { if (it.link == Moonraker.Link.ONLINE) { keep(app, it); return } }
        val wait = goAsync()
        CoroutineScope(Dispatchers.Main).launch { val m = Moonraker(p)
            try { m.open(); val ok = withTimeoutOrNull(8000) { while (m.link != Moonraker.Link.ONLINE || m.s.klippy.isEmpty()) delay(100); true }
                if (ok == null) app.store.widget = JSONObject().put("off", true) else { if (m.s.active) withTimeoutOrNull(1000) { while (m.meta == null) delay(50) }; keep(app, m) }
                draw(app)
            } finally { m.close(); wait.finish() } }
    }

    companion object {
        private var last = ""
        /** Remembers what to show, and shows it if it changed. */
        fun keep(app: TabaqaApp, m: Moonraker) { val s = m.s; if (s.klippy.isEmpty()) return; val left = m.left()
            val key = "${m.p.id} ${s.klippy} ${s.state} ${s.file} ${(s.progress * 100).toInt()} ${left?.div(120)?.toInt()}"; if (key == last) return; last = key
            app.store.widget = JSONObject().put("state", if (s.klippy != "ready") "bad" else s.state).put("file", s.file.substringAfterLast('/').removeSuffix(".gcode")).put("part", (s.progress * 100).toInt()).put("at", System.currentTimeMillis()).apply { if (left != null) put("left", left) }
            draw(app) }

        fun draw(c: Context, busy: Boolean = false) {
            val w = AppWidgetManager.getInstance(c); val ids = w.getAppWidgetIds(ComponentName(c, Widget::class.java)); if (ids.isEmpty()) return
            val app = c.applicationContext as TabaqaApp; val p = app.store.printers.firstOrNull { it.id == app.store.current }; val j = app.store.widget; val state = j.optString("state"); val on = state == "printing" || state == "paused"; val at = j.optLong("at"); val left = j.num("left")
            val v = RemoteViews(c.packageName, R.layout.widget)
            v.setInt(R.id.root, "setLayoutDirection", if (arabic) View.LAYOUT_DIRECTION_RTL else View.LAYOUT_DIRECTION_LTR)
            v.setTextViewText(R.id.name, p?.name ?: tr("طبقة", "Tabaqa"))
            v.setTextViewText(R.id.big, when { p == null -> tr("أضف طابعة", "Add a printer"); j.optBoolean("off") -> tr("غير متصلة", "Offline"); on -> "${j.optInt("part")}%"; state == "complete" -> tr("اكتملت", "Finished"); state == "bad" -> tr("غير جاهزة", "Not ready"); state == "error" -> tr("توقفت بخطأ", "Stopped: error"); state.isEmpty() -> "–"; else -> tr("جاهزة", "Ready") })
            val gone = (System.currentTimeMillis() - at) / 1000.0
            v.setTextViewText(R.id.text, when { busy -> tr("أحدّث", "Refreshing"); state == "paused" -> tr("متوقفة مؤقتاً", "Paused"); on && left != null -> tr("باقي ${time(maxOf(0.0, left - gone))}، تنتهي ${clock(maxOf(0.0, left - gone))}", "${time(maxOf(0.0, left - gone))} left, done at ${clock(maxOf(0.0, left - gone))}"); state == "complete" -> j.optString("file"); at > 0 -> tr("آخر تحديث ${clock(-gone)}", "Updated ${clock(-gone)}"); else -> "" })
            v.setTextViewText(R.id.file, j.optString("file")); v.setViewVisibility(R.id.file, if (on) View.VISIBLE else View.GONE)
            v.setProgressBar(R.id.bar, 100, j.optInt("part"), false); v.setViewVisibility(R.id.bar, if (on) View.VISIBLE else View.GONE)
            v.setOnClickPendingIntent(R.id.root, app.intent()); v.setContentDescription(R.id.again, tr("تحديث", "Refresh"))
            v.setOnClickPendingIntent(R.id.again, PendingIntent.getBroadcast(c, 1, Intent(c, Widget::class.java).setAction("refresh").addFlags(Intent.FLAG_RECEIVER_FOREGROUND), PendingIntent.FLAG_IMMUTABLE))
            w.updateAppWidget(ids, v)
        }
    }
}
