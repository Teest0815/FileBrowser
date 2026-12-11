package com.teest.filebrowser

import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.fillMaxWidth
import kotlinx.coroutines.isActive
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.foundation.Image
import android.graphics.Bitmap
import android.content.Context
import android.opengl.GLES20
import android.opengl.GLSurfaceView
import android.opengl.Matrix
import android.view.MotionEvent
import android.view.ScaleGestureDetector
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalLifecycleOwner
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.FloatBuffer
import java.nio.channels.FileChannel
import java.nio.file.StandardOpenOption
import javax.microedition.khronos.egl.EGLConfig
import javax.microedition.khronos.opengles.GL10
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.sqrt

// ───────────────────────── Model + parser ─────────────────────────

/** Triangle soup, centred on the origin and scaled to a radius of ~1. 9 floats per triangle. */
class StlModel(val triangles: Int, val pos: FloatBuffer, val nrm: FloatBuffer, val dims: FloatArray)

private const val MAX_TRIANGLES = 2_000_000

private fun directFloats(count: Int): FloatBuffer =
    ByteBuffer.allocateDirect(count * 4).order(ByteOrder.nativeOrder()).asFloatBuffer()

private class FloatList {
    var data = FloatArray(1 shl 16)
    var size = 0
    fun add(v: Float) {
        if (size == data.size) data = data.copyOf(size * 2)
        data[size++] = v
    }
}

/** Reads binary and ASCII STL files. Throws if the file is empty, broken or too large. */
fun parseStl(file: File): StlModel {
    val size = file.length()
    val pos: FloatBuffer
    val n: Int
    FileChannel.open(file.toPath(), StandardOpenOption.READ).use { ch ->
        val map = ch.map(FileChannel.MapMode.READ_ONLY, 0, size).order(ByteOrder.LITTLE_ENDIAN)
        val binary = size >= 84 && (84L + 50L * (map.getInt(80).toLong() and 0xFFFFFFFFL) == size)
        if (binary) {
            n = map.getInt(80)
            if (n > MAX_TRIANGLES) throw IllegalStateException("Modell zu groß ($n Dreiecke)")
            pos = directFloats(n * 9)
            for (i in 0 until n) {
                val base = 84 + 50 * i + 12 // skip the stored normal
                for (j in 0 until 9) pos.put(i * 9 + j, map.getFloat(base + 4 * j))
            }
        } else {
            val list = FloatList()
            file.bufferedReader().useLines { lines ->
                for (line in lines) {
                    val t = line.trim()
                    if (t.startsWith("vertex")) {
                        val parts = t.split(Regex("\\s+"))
                        if (parts.size >= 4) {
                            list.add(parts[1].toFloat()); list.add(parts[2].toFloat()); list.add(parts[3].toFloat())
                        }
                    }
                }
            }
            n = list.size / 9
            if (n > MAX_TRIANGLES) throw IllegalStateException("Modell zu groß ($n Dreiecke)")
            pos = directFloats(n * 9)
            pos.put(list.data, 0, n * 9)
        }
    }
    if (n == 0) throw IllegalStateException("Keine Dreiecke in der Datei gefunden")

    // bounding box -> centre + scale to radius ~1
    val mn = floatArrayOf(Float.MAX_VALUE, Float.MAX_VALUE, Float.MAX_VALUE)
    val mx = floatArrayOf(-Float.MAX_VALUE, -Float.MAX_VALUE, -Float.MAX_VALUE)
    for (i in 0 until n * 3) for (a in 0..2) {
        val v = pos.get(i * 3 + a)
        if (v < mn[a]) mn[a] = v
        if (v > mx[a]) mx[a] = v
    }
    val dims = floatArrayOf(mx[0] - mn[0], mx[1] - mn[1], mx[2] - mn[2])
    val extent = max(max(dims[0], dims[1]), max(dims[2], 1e-6f))
    val s = 2f / extent
    val c = floatArrayOf((mn[0] + mx[0]) / 2, (mn[1] + mx[1]) / 2, (mn[2] + mx[2]) / 2)
    for (i in 0 until n * 3) for (a in 0..2) pos.put(i * 3 + a, (pos.get(i * 3 + a) - c[a]) * s)

    // flat normals from the geometry (stored normals in STL files are often wrong)
    val nrm = directFloats(n * 9)
    for (t in 0 until n) {
        val o = t * 9
        val ux = pos.get(o + 3) - pos.get(o); val uy = pos.get(o + 4) - pos.get(o + 1); val uz = pos.get(o + 5) - pos.get(o + 2)
        val vx = pos.get(o + 6) - pos.get(o); val vy = pos.get(o + 7) - pos.get(o + 1); val vz = pos.get(o + 8) - pos.get(o + 2)
        var nx = uy * vz - uz * vy; var ny = uz * vx - ux * vz; var nz = ux * vy - uy * vx
        val len = sqrt(nx * nx + ny * ny + nz * nz)
        if (len > 1e-12f) { nx /= len; ny /= len; nz /= len } else { nx = 0f; ny = 0f; nz = 1f }
        for (k in 0..2) { nrm.put(o + k * 3, nx); nrm.put(o + k * 3 + 1, ny); nrm.put(o + k * 3 + 2, nz) }
    }
    pos.position(0); nrm.position(0)
    return StlModel(n, pos, nrm, dims)
}

// ───────────────────────── OpenGL ─────────────────────────

private class StlRenderer(private val model: StlModel, private val bg: Int) : GLSurfaceView.Renderer {
    @Volatile var rotX = 25f
    @Volatile var rotY = 30f
    @Volatile var zoom = 1f
    private var aspect = 1f
    private var program = 0
    private var posVbo = 0
    private var nrmVbo = 0
    private var uMvp = 0; private var uLight = 0; private var uColor = 0
    private var aPos = 0; private var aNrm = 0

    private fun shader(type: Int, src: String): Int {
        val s = GLES20.glCreateShader(type)
        GLES20.glShaderSource(s, src); GLES20.glCompileShader(s)
        return s
    }

    override fun onSurfaceCreated(gl: GL10?, config: EGLConfig?) {
        val r = ((bg shr 16) and 0xFF) / 255f; val g = ((bg shr 8) and 0xFF) / 255f; val b = (bg and 0xFF) / 255f
        GLES20.glClearColor(r, g, b, 1f)
        GLES20.glEnable(GLES20.GL_DEPTH_TEST)
        val vs = shader(GLES20.GL_VERTEX_SHADER, """
            uniform mat4 uMvp;
            attribute vec3 aPos;
            attribute vec3 aNrm;
            varying vec3 vN;
            void main() { vN = aNrm; gl_Position = uMvp * vec4(aPos, 1.0); }
        """.trimIndent())
        val fs = shader(GLES20.GL_FRAGMENT_SHADER, """
            precision mediump float;
            uniform vec3 uLight;
            uniform vec3 uColor;
            varying vec3 vN;
            void main() {
                float d = abs(dot(normalize(vN), uLight));
                gl_FragColor = vec4(uColor * (0.25 + 0.75 * d), 1.0);
            }
        """.trimIndent())
        program = GLES20.glCreateProgram()
        GLES20.glAttachShader(program, vs); GLES20.glAttachShader(program, fs)
        GLES20.glLinkProgram(program)
        uMvp = GLES20.glGetUniformLocation(program, "uMvp")
        uLight = GLES20.glGetUniformLocation(program, "uLight")
        uColor = GLES20.glGetUniformLocation(program, "uColor")
        aPos = GLES20.glGetAttribLocation(program, "aPos")
        aNrm = GLES20.glGetAttribLocation(program, "aNrm")

        val ids = IntArray(2)
        GLES20.glGenBuffers(2, ids, 0)
        posVbo = ids[0]; nrmVbo = ids[1]
        model.pos.position(0); model.nrm.position(0)
        GLES20.glBindBuffer(GLES20.GL_ARRAY_BUFFER, posVbo)
        GLES20.glBufferData(GLES20.GL_ARRAY_BUFFER, model.pos.capacity() * 4, model.pos, GLES20.GL_STATIC_DRAW)
        GLES20.glBindBuffer(GLES20.GL_ARRAY_BUFFER, nrmVbo)
        GLES20.glBufferData(GLES20.GL_ARRAY_BUFFER, model.nrm.capacity() * 4, model.nrm, GLES20.GL_STATIC_DRAW)
        GLES20.glBindBuffer(GLES20.GL_ARRAY_BUFFER, 0)
    }

    override fun onSurfaceChanged(gl: GL10?, width: Int, height: Int) {
        GLES20.glViewport(0, 0, width, height)
        aspect = width.toFloat() / max(height, 1)
    }

    override fun onDrawFrame(gl: GL10?) {
        GLES20.glClear(GLES20.GL_COLOR_BUFFER_BIT or GLES20.GL_DEPTH_BUFFER_BIT)
        val proj = FloatArray(16); val view = FloatArray(16); val modelM = FloatArray(16)
        val vm = FloatArray(16); val mvp = FloatArray(16)
        Matrix.perspectiveM(proj, 0, 40f, aspect, 0.1f, 50f)
        Matrix.setLookAtM(view, 0, 0f, 0f, 3.2f / zoom, 0f, 0f, 0f, 0f, 1f, 0f)
        Matrix.setIdentityM(modelM, 0)
        Matrix.rotateM(modelM, 0, rotX, 1f, 0f, 0f)
        Matrix.rotateM(modelM, 0, rotY, 0f, 1f, 0f)
        Matrix.rotateM(modelM, 0, -90f, 1f, 0f, 0f) // STL files are Z-up
        Matrix.multiplyMM(vm, 0, view, 0, modelM, 0)
        Matrix.multiplyMM(mvp, 0, proj, 0, vm, 0)

        // light comes from the camera's upper right; bring it into model space for the shader
        val inv = FloatArray(16)
        Matrix.invertM(inv, 0, modelM, 0)
        val l = floatArrayOf(0.4f, 0.6f, 1f, 0f)
        val lm = FloatArray(4)
        Matrix.multiplyMV(lm, 0, inv, 0, l, 0)
        val len = sqrt(lm[0] * lm[0] + lm[1] * lm[1] + lm[2] * lm[2]).let { if (it == 0f) 1f else it }

        GLES20.glUseProgram(program)
        GLES20.glUniformMatrix4fv(uMvp, 1, false, mvp, 0)
        GLES20.glUniform3f(uLight, lm[0] / len, lm[1] / len, lm[2] / len)
        GLES20.glUniform3f(uColor, 0.36f, 0.56f, 0.96f)

        GLES20.glBindBuffer(GLES20.GL_ARRAY_BUFFER, posVbo)
        GLES20.glEnableVertexAttribArray(aPos)
        GLES20.glVertexAttribPointer(aPos, 3, GLES20.GL_FLOAT, false, 0, 0)
        GLES20.glBindBuffer(GLES20.GL_ARRAY_BUFFER, nrmVbo)
        GLES20.glEnableVertexAttribArray(aNrm)
        GLES20.glVertexAttribPointer(aNrm, 3, GLES20.GL_FLOAT, false, 0, 0)
        GLES20.glDrawArrays(GLES20.GL_TRIANGLES, 0, model.triangles * 3)
        GLES20.glDisableVertexAttribArray(aPos)
        GLES20.glDisableVertexAttribArray(aNrm)
        GLES20.glBindBuffer(GLES20.GL_ARRAY_BUFFER, 0)
    }
}

/** One finger rotates, two fingers pinch-zoom. */
private class StlGlView(ctx: Context, model: StlModel, bg: Int) : GLSurfaceView(ctx) {
    private val renderer = StlRenderer(model, bg)
    private var lastX = 0f
    private var lastY = 0f
    private val scaleDetector = ScaleGestureDetector(ctx, object : ScaleGestureDetector.SimpleOnScaleGestureListener() {
        override fun onScale(d: ScaleGestureDetector): Boolean {
            renderer.zoom = (renderer.zoom * d.scaleFactor).coerceIn(0.3f, 12f)
            requestRender()
            return true
        }
    })

    init {
        setEGLContextClientVersion(2)
        preserveEGLContextOnPause = true
        setRenderer(renderer)
        renderMode = RENDERMODE_WHEN_DIRTY
    }

    override fun onTouchEvent(e: MotionEvent): Boolean {
        scaleDetector.onTouchEvent(e)
        when (e.actionMasked) {
            MotionEvent.ACTION_DOWN, MotionEvent.ACTION_POINTER_DOWN, MotionEvent.ACTION_POINTER_UP -> {
                lastX = e.x; lastY = e.y
            }
            MotionEvent.ACTION_MOVE -> {
                if (e.pointerCount == 1 && !scaleDetector.isInProgress) {
                    renderer.rotY += (e.x - lastX) * 0.5f
                    renderer.rotX = (renderer.rotX + (e.y - lastY) * 0.5f).coerceIn(-90f, 90f)
                    requestRender()
                }
                lastX = e.x; lastY = e.y
            }
        }
        return true
    }
}

// ───────────────────────── Screen ─────────────────────────

@Composable
fun StlViewer(state: AppState, file: File) {
    val ctx = LocalContext.current
    val result by produceState<Result<StlModel>?>(null, file) {
        value = withContext(Dispatchers.IO) { runCatching { parseStl(file) } }
    }
    val dark = MaterialTheme.colorScheme.background.luminance() < 0.5f
    val bgInt = if (dark) 0x14181D else 0xEEF1F6
    GlassScaffold(
        containerColor = MaterialTheme.colorScheme.background,
        topBar = {
            BackTopBar(file.name, { state.pop() }) { ViewerMenu(state, file) }
        },
    ) { pad ->
        Box(Modifier.padding(pad).fillMaxSize()) {
            val r = result
            val model = r?.getOrNull()
            when {
                r == null -> AppCircularProgress(Modifier.align(Alignment.Center))
                model == null -> Text("STL konnte nicht geladen werden: ${r.exceptionOrNull()?.message ?: "unbekannter Fehler"}",
                    Modifier.align(Alignment.Center).padding(24.dp))
                else -> {
                    val lifecycle = LocalLifecycleOwner.current.lifecycle
                    val inset = LocalBarInset.current
                    val insetPx = with(androidx.compose.ui.platform.LocalDensity.current) { inset.roundToPx() }
                    val rootGlass = LocalGlassBackdrop.current
                    val menuOpen = (rootGlass?.users ?: 0) > 0
                    var glView by remember { mutableStateOf<StlGlView?>(null) }
                    var snap by remember { mutableStateOf<androidx.compose.ui.graphics.ImageBitmap?>(null) }   // whole view, while a menu is open
                    var strip by remember { mutableStateOf<androidx.compose.ui.graphics.ImageBitmap?>(null) }  // small picture of the part under the top bar
                    // A GL surface is not part of what Compose records for blurring, so pictures of it are taken: a small, frequent one of the
                    // strip under the top bar, and a full one while a menu is open.
                    suspend fun grab(v: StlGlView, w: Int, h: Int, scale: Int): androidx.compose.ui.graphics.ImageBitmap? {
                        if (android.os.Build.VERSION.SDK_INT < 26 || v.width <= 0 || w <= 0 || h <= 0) return null
                        val bmp = Bitmap.createBitmap((w / scale).coerceAtLeast(1), (h / scale).coerceAtLeast(1), Bitmap.Config.ARGB_8888)
                        val ok = kotlin.coroutines.suspendCoroutine<Boolean> { cont ->
                            runCatching {
                                android.view.PixelCopy.request(v, android.graphics.Rect(0, 0, w, h), bmp,
                                    { r -> cont.resumeWith(Result.success(r == android.view.PixelCopy.SUCCESS)) },
                                    android.os.Handler(android.os.Looper.getMainLooper()))
                            }.onFailure { cont.resumeWith(Result.success(false)) }
                        }
                        return if (ok) bmp.asImageBitmap() else null
                    }
                    androidx.compose.runtime.LaunchedEffect(menuOpen, glView) {
                        val v = glView
                        if (!menuOpen) snap = null
                        else if (v != null) snap = grab(v, v.width, v.height, 1)
                    }
                    androidx.compose.runtime.LaunchedEffect(glView, insetPx, menuOpen) {
                        val v = glView ?: return@LaunchedEffect
                        while (isActive && !menuOpen && insetPx > 2) {
                            grab(v, v.width, insetPx, 4)?.let { strip = it }
                            kotlinx.coroutines.delay(120)
                        }
                    }
                    Box(Modifier.fillMaxSize().underBar()) {
                        AndroidView(
                            factory = { c ->
                                StlGlView(c, model, bgInt).also { v ->
                                    glView = v
                                    lifecycle.addObserver(LifecycleEventObserver { _, e ->
                                        if (e == Lifecycle.Event.ON_PAUSE) v.onPause()
                                        if (e == Lifecycle.Event.ON_RESUME) v.onResume()
                                    })
                                }
                            },
                            modifier = Modifier.fillMaxSize(),
                            onRelease = { it.onPause() },
                        )
                        strip?.let { Image(it, null, Modifier.fillMaxWidth().height(inset).align(Alignment.TopStart), contentScale = androidx.compose.ui.layout.ContentScale.FillBounds) }
                        snap?.let { Image(it, null, Modifier.fillMaxSize()) }
                    }
                    Surface(
                        Modifier.align(Alignment.BottomStart).padding(12.dp),
                        shape = androidx.compose.foundation.shape.RoundedCornerShape(12.dp),
                        color = MaterialTheme.colorScheme.surface.copy(alpha = 0.85f),
                    ) {
                        Text(
                            "%,d Dreiecke · %.1f × %.1f × %.1f".format(model.triangles, model.dims[0], model.dims[1], model.dims[2]),
                            Modifier.padding(horizontal = 12.dp, vertical = 8.dp),
                            style = MaterialTheme.typography.bodySmall,
                        )
                    }
                }
            }
        }
    }
}
