package app.tabaqa

import android.annotation.SuppressLint
import android.content.Context
import android.opengl.GLES30.*
import android.opengl.GLSurfaceView
import android.opengl.Matrix
import android.view.MotionEvent
import androidx.compose.ui.graphics.Color
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.WeakHashMap
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import javax.microedition.khronos.egl.EGLConfig
import javax.microedition.khronos.opengles.GL10
import kotlin.math.*

/** Colours of the preview, by OrcaSlicer's ExtrusionRole number; the names are in the legend. */
val ROLES = mapOf(2 to 0xFFE8743B, 1 to 0xFFF2B84B, 3 to 0xFF3F6FD8, 4 to 0xFFB0413E, 5 to 0xFF8E5BC0, 6 to 0xFFD94F70, 7 to 0xFF5B6FA8, 8 to 0xFFE58AA3, 9 to 0xFF4C8BD6, 10 to 0xFF6FA3DD, 11 to 0xFFF5F0E0, 12 to 0xFF2FA58E, 13 to 0xFF2FA58E, 14 to 0xFF5BB974, 15 to 0xFF2E8B57, 16 to 0xFF5BB974, 17 to 0xFF9AA5B8, 18 to 0xFF9AA5B8)

@SuppressLint("ViewConstructor")
class View3D(c: Context, val plate: Plate) : GLSurfaceView(c), GLSurfaceView.Renderer {
    private var yaw = -35f; private var pitch = 32f; private var dist = 420f; private var cx = 0f; private var cy = 0f; private var cz = 20f
    @Volatile private var w = 1; @Volatile private var full = 1
    /** Height that the panel below leaves free. The surface itself never changes size: resizing a GLSurfaceView while it draws can lock up the app for good. */
    @Volatile var free = 0
    private val h get() = if (free in 1..full) free else full
    private var bedFor = floatArrayOf()
    @Volatile var layer = Int.MAX_VALUE
    @Volatile var hidden = emptySet<Int>()
    @Volatile var scene = listOf(Color(0xFFE3E8F2), Color(0xFFFBFBFF), Color(0xFFCCD4E6)) // behind the bed, the bed, its lines
    var facePick: ((FloatArray) -> Unit)? = null
    private val proj = FloatArray(16); private val view = FloatArray(16); private val vp = FloatArray(16)

    init { setEGLContextClientVersion(3); setEGLConfigChooser(Multi()); preserveEGLContextOnPause = true; setRenderer(this); renderMode = RENDERMODE_WHEN_DIRTY }

    private class Multi : EGLConfigChooser { // smooth edges when the phone can
        override fun chooseConfig(egl: javax.microedition.khronos.egl.EGL10, d: javax.microedition.khronos.egl.EGLDisplay): EGLConfig {
            for (samples in listOf(4, 0)) { val n = IntArray(1); val r = arrayOfNulls<EGLConfig>(1)
                egl.eglChooseConfig(d, intArrayOf(0x3024, 8, 0x3023, 8, 0x3022, 8, 0x3021, 8, 0x3025, 16, 0x3040, 0x40, 0x3032, if (samples > 0) 1 else 0, 0x3031, samples, 0x3038), r, 1, n)
                if (n[0] > 0) return r[0]!! }
            error("no OpenGL ES 3")
        }
    }

    // --- shaders
    private var pPart = 0; private var pFlat = 0; private var pSeg = 0; private var quad = 0
    private val parts = WeakHashMap<Mesh, Int>(); private var segFor: Preview? = null; private var segBuf = 0; private var segVao = 0; private var bedVao = IntArray(2); private var bedN = IntArray(2); private var bedKey = floatArrayOf()

    private fun program(v: String, f: String): Int {
        fun sh(t: Int, s: String) = glCreateShader(t).also { glShaderSource(it, "#version 300 es\n$s"); glCompileShader(it); val ok = IntArray(1); glGetShaderiv(it, GL_COMPILE_STATUS, ok, 0); check(ok[0] != 0) { glGetShaderInfoLog(it) } }
        return glCreateProgram().also { glAttachShader(it, sh(GL_VERTEX_SHADER, v)); glAttachShader(it, sh(GL_FRAGMENT_SHADER, f)); glLinkProgram(it); val ok = IntArray(1); glGetProgramiv(it, GL_LINK_STATUS, ok, 0); check(ok[0] != 0) { glGetProgramInfoLog(it) } }
    }

    override fun onSurfaceCreated(gl: GL10?, cfg: EGLConfig?) {
        parts.clear(); segFor = null; bedKey = floatArrayOf()
        val light = "float light(vec3 n){return 0.42+0.45*max(dot(n,normalize(vec3(-0.45,-0.6,0.75))),0.0)+0.18*max(dot(n,normalize(vec3(0.8,0.3,0.2))),0.0);}"
        pPart = program("layout(location=0) in vec3 p; uniform mat4 vp; uniform mat3 m; uniform vec3 s; out vec3 w; void main(){w=m*p+s; gl_Position=vp*vec4(w,1.0);}",
            "precision highp float; in vec3 w; uniform vec4 c; uniform float zmax; out vec4 o; $light void main(){vec3 n=normalize(cross(dFdx(w),dFdy(w))); vec3 k=c.rgb; if(w.z>zmax) k=vec3(0.85,0.2,0.2); o=vec4(k*light(n),c.a);}")
        pFlat = program("layout(location=0) in vec3 p; uniform mat4 vp; void main(){gl_Position=vp*vec4(p,1.0);}", "precision mediump float; uniform vec4 c; out vec4 o; void main(){o=c;}")
        // each printed line is a flattened tube: a box with a roof-shaped section, drawn once per segment
        pSeg = program("layout(location=0) in vec3 q; layout(location=1) in vec4 a; layout(location=2) in vec2 k; uniform mat4 vp; uniform float z; uniform float hh; uniform vec4 col[20]; uniform float bright; out vec4 c; out vec3 n;" +
            "void main(){vec2 d=normalize(a.zw-a.xy); vec2 s=vec2(-d.y,d.x); float r=k.x*0.5; vec2 p=mix(a.xy,a.zw,q.x)+s*q.y*r+d*(q.x-0.5)*r; int i=int(k.y+0.5); c=i<20?col[i]:vec4(0.6); c.rgb*=bright; n=normalize(vec3(s*q.y,q.z*0.8+0.2)); gl_Position=c.a<0.5?vec4(2.0,2.0,2.0,1.0):vp*vec4(p,z+(q.z-1.0)*hh*0.5,1.0);}",
            "precision highp float; in vec4 c; in vec3 n; out vec4 o; $light void main(){o=vec4(c.rgb*light(normalize(n)),1.0);}")
        val q = floatArrayOf(0f, -1f, 0f, 1f, -1f, 0f, 0f, 0f, 1f, 1f, 0f, 1f, 0f, 1f, 0f, 1f, 1f, 0f)
        quad = buffer(q)
    }
    private fun direct(f: FloatArray) = ByteBuffer.allocateDirect(f.size * 4).order(ByteOrder.nativeOrder()).asFloatBuffer().apply { put(f); position(0) }
    private fun buffer(f: FloatArray): Int { val b = IntArray(1); glGenBuffers(1, b, 0); glBindBuffer(GL_ARRAY_BUFFER, b[0]); glBufferData(GL_ARRAY_BUFFER, f.size * 4, direct(f), GL_STATIC_DRAW); return b[0] }
    private fun vao(b: Int): Int { val v = IntArray(1); glGenVertexArrays(1, v, 0); glBindVertexArray(v[0]); glBindBuffer(GL_ARRAY_BUFFER, b); glEnableVertexAttribArray(0); glVertexAttribPointer(0, 3, GL_FLOAT, false, 0, 0); glBindVertexArray(0); return v[0] }
    override fun onSurfaceChanged(gl: GL10?, width: Int, height: Int) { w = width; full = height }

    private fun bed() {
        val b = plate.bed; val key = b + (if (plate.round) 1f else 0f); if (key.contentEquals(bedKey)) return; bedKey = key
        val tri = ArrayList<Float>(); val line = ArrayList<Float>(); val x0 = b[0]; val y0 = b[1]; val x1 = b[2]; val y1 = b[3]; val mx = (x0 + x1) / 2; val my = (y0 + y1) / 2; val r = (x1 - x0) / 2
        fun t(vararg v: Float) = v.forEach { tri.add(it) }
        if (plate.round) for (i in 0 until 72) { val a = i * PI.toFloat() / 36; val e = a + PI.toFloat() / 36; t(mx, my, -.05f, mx + r * cos(a), my + r * sin(a), -.05f, mx + r * cos(e), my + r * sin(e), -.05f) }
        else t(x0, y0, -.05f, x1, y0, -.05f, x1, y1, -.05f, x0, y0, -.05f, x1, y1, -.05f, x0, y1, -.05f)
        var v = ceil(x0 / 10) * 10; while (v <= x1) { val s = if (plate.round) sqrt(max(0f, r * r - (v - mx) * (v - mx))) else (y1 - y0) / 2; line += listOf(v, my - s, 0f, v, my + s, 0f); v += 10 }
        v = ceil(y0 / 10) * 10; while (v <= y1) { val s = if (plate.round) sqrt(max(0f, r * r - (v - my) * (v - my))) else r; line += listOf(mx - s, v, 0f, mx + s, v, 0f); v += 10 }
        bedVao[0] = vao(buffer(tri.toFloatArray())); bedN[0] = tri.size / 3; bedVao[1] = vao(buffer(line.toFloatArray())); bedN[1] = line.size / 3
    }

    private fun camera(aspect: Float) {
        val b = plate.bed
        if (!b.contentEquals(bedFor)) { bedFor = b; cx = (b[0] + b[2]) / 2; cy = (b[1] + b[3]) / 2; cz = 15f; dist = max(b[2] - b[0], b[3] - b[1]) * 2.2f }
        val fov = 38f * (if (aspect < 1) min(1.9f, 0.85f / aspect).coerceAtLeast(1f) else 1f)
        Matrix.perspectiveM(proj, 0, fov, aspect, dist / 60, dist * 8)
        look(yaw, pitch, dist, cx, cy, cz)
    }
    private fun look(yaw: Float, pitch: Float, dist: Float, x: Float, y: Float, z: Float) {
        val a = Math.toRadians(yaw.toDouble()); val e = Math.toRadians(pitch.toDouble())
        Matrix.setLookAtM(view, 0, x + dist * (cos(e) * sin(a)).toFloat(), y - dist * (cos(e) * cos(a)).toFloat(), z + dist * sin(e).toFloat(), x, y, z, 0f, 0f, 1f)
        Matrix.multiplyMM(vp, 0, proj, 0, view, 0)
    }

    override fun onDrawFrame(gl: GL10?) {
        val h = h; glViewport(0, full - h, w, h); val (back, plane, lines) = scene; glClearColor(back.red, back.green, back.blue, 1f)
        glClear(GL_COLOR_BUFFER_BIT or GL_DEPTH_BUFFER_BIT); glEnable(GL_DEPTH_TEST); glDisable(GL_CULL_FACE)
        bed(); camera(w.toFloat() / h)
        glUseProgram(pFlat); glUniformMatrix4fv(glGetUniformLocation(pFlat, "vp"), 1, false, vp, 0); val c = glGetUniformLocation(pFlat, "c")
        glUniform4f(c, plane.red, plane.green, plane.blue, 1f)
        glEnable(GL_POLYGON_OFFSET_FILL); glPolygonOffset(2f, 2f); glBindVertexArray(bedVao[0]); glDrawArrays(GL_TRIANGLES, 0, bedN[0]); glDisable(GL_POLYGON_OFFSET_FILL)
        glUniform4f(c, lines.red, lines.green, lines.blue, 1f)
        glBindVertexArray(bedVao[1]); glDrawArrays(GL_LINES, 0, bedN[1])
        val r = plate.result
        if (r != null) segments(r.preview) else parts(false)
        glBindVertexArray(0)
    }

    private fun parts(thumb: Boolean) {
        glUseProgram(pPart); glUniformMatrix4fv(glGetUniformLocation(pPart, "vp"), 1, false, vp, 0); glUniform1f(glGetUniformLocation(pPart, "zmax"), if (thumb) 1e9f else plate.height)
        for (i in plate.items.toList()) {
            val v = parts.getOrPut(i.mesh) { val b = IntArray(1); glGenBuffers(1, b, 0); glBindBuffer(GL_ARRAY_BUFFER, b[0]); val d = i.mesh.data.duplicate(); d.position(0); glBufferData(GL_ARRAY_BUFFER, i.mesh.count * 12, d, GL_STATIC_DRAW); vao(b[0]) }
            glUniformMatrix3fv(glGetUniformLocation(pPart, "m"), 1, true, i.m, 0); val s = i.shift; glUniform3f(glGetUniformLocation(pPart, "s"), s[0], s[1], s[2])
            val c = glGetUniformLocation(pPart, "c")
            when { thumb -> glUniform4f(c, .95f, .72f, .22f, 1f); plate.outside(i) -> glUniform4f(c, .88f, .27f, .27f, 1f); i === plate.selected -> glUniform4f(c, .96f, .71f, .16f, 1f); else -> glUniform4f(c, .43f, .52f, .80f, 1f) }
            glBindVertexArray(v); glDrawArrays(GL_TRIANGLES, 0, i.mesh.count)
        }
    }

    private fun segments(p: Preview) {
        if (segFor !== p) {
            if (segBuf != 0) glDeleteBuffers(1, intArrayOf(segBuf), 0)
            val b = IntArray(1); glGenBuffers(1, b, 0); segBuf = b[0]; glBindBuffer(GL_ARRAY_BUFFER, segBuf); val d = p.data.duplicate(); d.position(0); glBufferData(GL_ARRAY_BUFFER, p.total * 24, d, GL_STATIC_DRAW)
            val v = IntArray(1); glGenVertexArrays(1, v, 0); segVao = v[0]; segFor = p; layer = Int.MAX_VALUE
        }
        glUseProgram(pSeg); glUniformMatrix4fv(glGetUniformLocation(pSeg, "vp"), 1, false, vp, 0)
        val col = FloatArray(80) { .6f }; for ((k, c) in ROLES) { col[k * 4] = (c shr 16 and 255) / 255f; col[k * 4 + 1] = (c shr 8 and 255) / 255f; col[k * 4 + 2] = (c and 255) / 255f; col[k * 4 + 3] = if (k in hidden) 0f else 1f }
        glUniform4fv(glGetUniformLocation(pSeg, "col"), 20, col, 0)
        glBindVertexArray(segVao)
        glBindBuffer(GL_ARRAY_BUFFER, quad); glEnableVertexAttribArray(0); glVertexAttribPointer(0, 3, GL_FLOAT, false, 0, 0)
        glBindBuffer(GL_ARRAY_BUFFER, segBuf); glEnableVertexAttribArray(1); glEnableVertexAttribArray(2); glVertexAttribDivisor(1, 1); glVertexAttribDivisor(2, 1)
        val uz = glGetUniformLocation(pSeg, "z"); val uh = glGetUniformLocation(pSeg, "hh"); val ub = glGetUniformLocation(pSeg, "bright"); val top = min(layer, p.z.size - 1)
        for (i in 0..top) {
            glVertexAttribPointer(1, 4, GL_FLOAT, false, 24, p.first[i] * 24); glVertexAttribPointer(2, 2, GL_FLOAT, false, 24, p.first[i] * 24 + 16)
            glUniform1f(uz, p.z[i]); glUniform1f(uh, 2 * (p.z[i] - (if (i > 0) p.z[i - 1] else 0f))); glUniform1f(ub, if (i == top || top == p.z.size - 1) 1f else .72f)
            glDrawArraysInstanced(GL_TRIANGLE_STRIP, 0, 6, p.count[i])
        }
    }

    /** The parts on a clear background, n×n RGBA, first row on top: the picture the printer shows. */
    fun picture(n: Int): ByteArray? {
        var out: ByteArray? = null; val done = CountDownLatch(1)
        queueEvent {
            val f = IntArray(1); val t = IntArray(2)
            try {
                glGenFramebuffers(1, f, 0); glBindFramebuffer(GL_FRAMEBUFFER, f[0]); glGenRenderbuffers(2, t, 0)
                glBindRenderbuffer(GL_RENDERBUFFER, t[0]); glRenderbufferStorage(GL_RENDERBUFFER, GL_RGBA8, n, n); glFramebufferRenderbuffer(GL_FRAMEBUFFER, GL_COLOR_ATTACHMENT0, GL_RENDERBUFFER, t[0])
                glBindRenderbuffer(GL_RENDERBUFFER, t[1]); glRenderbufferStorage(GL_RENDERBUFFER, GL_DEPTH_COMPONENT24, n, n); glFramebufferRenderbuffer(GL_FRAMEBUFFER, GL_DEPTH_ATTACHMENT, GL_RENDERBUFFER, t[1])
                glViewport(0, 0, n, n); glClearColor(0f, 0f, 0f, 0f); glClear(GL_COLOR_BUFFER_BIT or GL_DEPTH_BUFFER_BIT); glEnable(GL_DEPTH_TEST)
                val l = plate.items.toList(); val x0 = l.minOf { it.x - it.size[0] / 2 }; val x1 = l.maxOf { it.x + it.size[0] / 2 }; val y0 = l.minOf { it.y - it.size[1] / 2 }; val y1 = l.maxOf { it.y + it.size[1] / 2 }; val z = l.maxOf { it.size[2] }
                val r = sqrt((x1 - x0) * (x1 - x0) + (y1 - y0) * (y1 - y0) + z * z) / 2; val d = r / sin(Math.toRadians(15.0)).toFloat() * 1.02f
                Matrix.perspectiveM(proj, 0, 30f, 1f, d / 20, d * 3); look(-35f, 28f, d, (x0 + x1) / 2, (y0 + y1) / 2, z / 2)
                parts(true)
                val b = ByteBuffer.allocateDirect(n * n * 4); glReadPixels(0, 0, n, n, GL_RGBA, GL_UNSIGNED_BYTE, b)
                out = ByteArray(n * n * 4).also { a -> for (y in 0 until n) { b.position((n - 1 - y) * n * 4); b.get(a, y * n * 4, n * 4) } }
            } finally { glBindFramebuffer(GL_FRAMEBUFFER, 0); glDeleteFramebuffers(1, f, 0); glDeleteRenderbuffers(2, t, 0); done.countDown() }
        }
        done.await(3, TimeUnit.SECONDS); requestRender(); return out
    }

    // --- touch
    private fun ray(x: Float, y: Float): Pair<FloatArray, FloatArray> {
        val inv = FloatArray(16); Matrix.invertM(inv, 0, vp, 0); val nx = 2 * x / w - 1; val ny = 1 - 2 * y / h
        fun un(z: Float): FloatArray { val r = FloatArray(4); Matrix.multiplyMV(r, 0, inv, 0, floatArrayOf(nx, ny, z, 1f), 0); return floatArrayOf(r[0] / r[3], r[1] / r[3], r[2] / r[3]) }
        val a = un(-1f); val b = un(1f); val d = FloatArray(3) { b[it] - a[it] }; val l = sqrt(d[0] * d[0] + d[1] * d[1] + d[2] * d[2]); return a to FloatArray(3) { d[it] / l }
    }
    private fun ground(x: Float, y: Float): FloatArray? { val (o, d) = ray(x, y); if (abs(d[2]) < 1e-4f) return null; val t = -o[2] / d[2]; return if (t < 0) null else floatArrayOf(o[0] + d[0] * t, o[1] + d[1] * t) }

    /** The part under the finger, and the direction its touched face looks. */
    private fun pick(x: Float, y: Float): Pair<Item, FloatArray>? {
        val (o, d) = ray(x, y); var best = Float.MAX_VALUE; var hit: Pair<Item, FloatArray>? = null
        for (i in plate.items) {
            val s = i.size; val lo = floatArrayOf(i.x - s[0] / 2, i.y - s[1] / 2, 0f); val hi = floatArrayOf(i.x + s[0] / 2, i.y + s[1] / 2, s[2]); var t0 = 0f; var t1 = Float.MAX_VALUE
            for (a in 0..2) { val u = (lo[a] - .1f - o[a]) / d[a]; val v = (hi[a] + .1f - o[a]) / d[a]; t0 = max(t0, min(u, v)); t1 = min(t1, max(u, v)) }
            if (t0 > t1) continue
            val m = i.m; val k = i.shift; val q = i.mesh.data; val p = FloatArray(9)
            for (t in 0 until i.mesh.count / 3) {
                for (v in 0..2) { val a = q.get(t * 9 + v * 3); val b = q.get(t * 9 + v * 3 + 1); val c = q.get(t * 9 + v * 3 + 2); for (r in 0..2) p[v * 3 + r] = m[r * 3] * a + m[r * 3 + 1] * b + m[r * 3 + 2] * c + k[r] }
                val ex = p[3] - p[0]; val ey = p[4] - p[1]; val ez = p[5] - p[2]; val fx = p[6] - p[0]; val fy = p[7] - p[1]; val fz = p[8] - p[2]
                val hx = d[1] * fz - d[2] * fy; val hy = d[2] * fx - d[0] * fz; val hz = d[0] * fy - d[1] * fx; val det = ex * hx + ey * hy + ez * hz; if (abs(det) < 1e-9f) continue
                val sx = o[0] - p[0]; val sy = o[1] - p[1]; val sz = o[2] - p[2]; val u = (sx * hx + sy * hy + sz * hz) / det; if (u < 0 || u > 1) continue
                val gx = sy * ez - sz * ey; val gy = sz * ex - sx * ez; val gz = sx * ey - sy * ex; val v = (d[0] * gx + d[1] * gy + d[2] * gz) / det; if (v < 0 || u + v > 1) continue
                val dist = (fx * gx + fy * gy + fz * gz) / det
                if (dist > 0 && dist < best) { best = dist; var nx = ey * fz - ez * fy; var ny = ez * fx - ex * fz; var nz = ex * fy - ey * fx; val l = sqrt(nx * nx + ny * ny + nz * nz); if (l > 0) { if (nx * d[0] + ny * d[1] + nz * d[2] > 0) { nx = -nx; ny = -ny; nz = -nz }; hit = i to floatArrayOf(nx / l, ny / l, nz / l) } }
            }
        }
        return hit
    }

    private var px = 0f; private var py = 0f; private var sx = 0f; private var sy = 0f; private var gap = 0f; private var moved = false; private var drag: Item? = null; private var grab = floatArrayOf(0f, 0f); private var fingers = 0
    @SuppressLint("ClickableViewAccessibility")
    override fun onTouchEvent(e: MotionEvent): Boolean {
        val n = e.pointerCount; val x = (0 until n).sumOf { e.getX(it).toDouble() }.toFloat() / n; val y = (0 until n).sumOf { e.getY(it).toDouble() }.toFloat() / n
        val g = if (n > 1) hypot(e.getX(0) - e.getX(1), e.getY(0) - e.getY(1)) else 0f
        when (e.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                parent.requestDisallowInterceptTouchEvent(true); sx = x; sy = y; moved = false; drag = null
                val sel = plate.selected
                if (sel != null && plate.result == null && plate.busy == null && facePick == null && pick(x, y)?.first === sel) { drag = sel; ground(x, y)?.let { grab = floatArrayOf(sel.x - it[0], sel.y - it[1]) } }
            }
            MotionEvent.ACTION_POINTER_DOWN, MotionEvent.ACTION_POINTER_UP -> { moved = true; drag = null; fingers = -1 }
            MotionEvent.ACTION_MOVE -> {
                if (!moved && hypot(x - sx, y - sy) > 8 * resources.displayMetrics.density) moved = true
                if (moved && fingers == n) {
                    val d = drag
                    if (n == 1 && d != null) ground(x, y)?.let { d.x = (it[0] + grab[0]).coerceIn(plate.bed[0], plate.bed[2]); d.y = (it[1] + grab[1]).coerceIn(plate.bed[1], plate.bed[3]) }
                    else if (n == 1) { yaw -= (x - px) * .35f / resources.displayMetrics.density * 1.3f; pitch = (pitch + (y - py) * .3f / resources.displayMetrics.density * 1.3f).coerceIn(-15f, 89f) }
                    else { if (gap > 0 && g > 0) dist = (dist * gap / g).coerceIn(15f, 3000f)
                        val k = dist / h * .85f; val a = Math.toRadians(yaw.toDouble()); val dx = (x - px) * k; val dy = (y - py) * k; val s = sin(Math.toRadians(pitch.toDouble())).toFloat()
                        cx += (-dx * cos(a) - dy * s * sin(a)).toFloat(); cy += (-dx * sin(a) + dy * s * cos(a)).toFloat(); cz += dy * (1 - s) }
                    requestRender()
                }
            }
            MotionEvent.ACTION_UP -> if (!moved) { val hit = pick(x, y); val f = facePick; if (f != null) hit?.let { plate.selected = it.first; f(it.second) } else if (plate.result == null) plate.selected = hit?.first; requestRender() }
        }
        px = x; py = y; gap = g; fingers = if (e.actionMasked == MotionEvent.ACTION_POINTER_UP) -1 else n
        return true
    }
    /** Moves close to the parts, leaving room around them. */
    fun near() {
        val l = plate.items.toList(); if (l.isEmpty()) return home()
        val x0 = l.minOf { it.x - it.size[0] / 2 }; val x1 = l.maxOf { it.x + it.size[0] / 2 }; val y0 = l.minOf { it.y - it.size[1] / 2 }; val y1 = l.maxOf { it.y + it.size[1] / 2 }; val z = l.maxOf { it.size[2] }
        bedFor = plate.bed; cx = (x0 + x1) / 2; cy = (y0 + y1) / 2; cz = z / 2; dist = max(60f, sqrt((x1 - x0) * (x1 - x0) + (y1 - y0) * (y1 - y0) + z * z) * 2.4f); requestRender()
    }
    fun home() { bedFor = floatArrayOf(); yaw = -35f; pitch = 32f; requestRender() }
}
