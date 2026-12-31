package dev.casttoall.app.screenshare

import android.graphics.SurfaceTexture
import android.opengl.EGL14
import android.opengl.EGLConfig
import android.opengl.EGLContext
import android.opengl.EGLDisplay
import android.opengl.EGLExt
import android.opengl.EGLSurface
import android.opengl.GLES11Ext
import android.opengl.GLES20
import android.os.Handler
import android.os.HandlerThread
import android.view.Surface
import dev.casttoall.app.util.AppLog
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.FloatBuffer
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.locks.LockSupport

/**
 * Re-renders the mirrored display into the H.264 encoder input surface with EGL at a fixed
 * frame rate.
 *
 * MediaProjection only produces buffers when the screen changes, and hardware encoders do not
 * reliably repeat the previous frame (on the test phone a static screen dropped the stream to a
 * few frames per second). Drawing the latest SurfaceTexture frame every 1/[fps] s keeps the
 * H.264 stream at a steady rate for static and moving screens alike.
 *
 * Usage: create with the encoder input surface, [start], hand [inputSurface] to
 * `MediaProjection.createVirtualDisplay`, and call [release] before the encoder is released.
 */
class MirrorRenderer(
    private val width: Int,
    private val height: Int,
    private val fps: Int,
    private val encoderSurface: Surface,
) {
    private val ready = CountDownLatch(1)

    @Volatile
    private var running = false
    private var thread: Thread? = null

    @Volatile
    private var mirrorSurface: Surface? = null

    @Volatile
    private var framesDrawn = 0L

    /** Surface for the virtual display; valid after [start] returns true. */
    val inputSurface: Surface? get() = mirrorSurface

    fun start(): Boolean {
        if (thread != null) return mirrorSurface != null
        running = true
        val t = Thread({ renderLoop() }, "ScreenShareGL")
        thread = t
        t.start()
        val finished = try {
            ready.await(3, TimeUnit.SECONDS)
        } catch (_: InterruptedException) {
            false
        }
        if (!finished || mirrorSurface == null) {
            AppLog.w("ScreenShare", "mirror renderer failed to start")
            release()
            return false
        }
        return true
    }

    fun release() {
        running = false
        val t = thread
        thread = null
        t?.let { runCatching { it.join(1500) } }
        if (t != null && t.isAlive) AppLog.w("ScreenShare", "mirror renderer thread still stopping")
    }

    private fun renderLoop() {
        var display: EGLDisplay = EGL14.EGL_NO_DISPLAY
        var context: EGLContext = EGL14.EGL_NO_CONTEXT
        var windowSurface: EGLSurface = EGL14.EGL_NO_SURFACE
        var surfaceTexture: SurfaceTexture? = null
        var surface: Surface? = null
        var callbackThread: HandlerThread? = null
        var program = 0
        try {
            display = EGL14.eglGetDisplay(EGL14.EGL_DEFAULT_DISPLAY)
            check(display != EGL14.EGL_NO_DISPLAY) { "no EGL display" }
            val version = IntArray(2)
            check(EGL14.eglInitialize(display, version, 0, version, 1)) { "eglInitialize failed" }
            val configAttrs = intArrayOf(
                EGL14.EGL_RENDERABLE_TYPE, EGL14.EGL_OPENGL_ES2_BIT,
                EGL14.EGL_SURFACE_TYPE, EGL14.EGL_WINDOW_BIT,
                EGL14.EGL_RED_SIZE, 8,
                EGL14.EGL_GREEN_SIZE, 8,
                EGL14.EGL_BLUE_SIZE, 8,
                EGL14.EGL_ALPHA_SIZE, 8,
                EGL14.EGL_NONE,
            )
            val configs = arrayOfNulls<EGLConfig>(1)
            val configCount = IntArray(1)
            check(
                EGL14.eglChooseConfig(display, configAttrs, 0, configs, 0, 1, configCount, 0) &&
                    configCount[0] > 0 && configs[0] != null,
            ) { "eglChooseConfig failed" }
            val config = configs[0]!!
            context = EGL14.eglCreateContext(
                display,
                config,
                EGL14.EGL_NO_CONTEXT,
                intArrayOf(EGL14.EGL_CONTEXT_CLIENT_VERSION, 2, EGL14.EGL_NONE),
                0,
            )
            check(context != EGL14.EGL_NO_CONTEXT) { "eglCreateContext failed" }
            windowSurface = EGL14.eglCreateWindowSurface(
                display,
                config,
                encoderSurface,
                intArrayOf(EGL14.EGL_NONE),
                0,
            )
            check(windowSurface != EGL14.EGL_NO_SURFACE) { "eglCreateWindowSurface failed" }
            check(EGL14.eglMakeCurrent(display, windowSurface, windowSurface, context)) { "eglMakeCurrent failed" }
            EGL14.eglSwapInterval(display, 0)

            val texIds = IntArray(1)
            GLES20.glGenTextures(1, texIds, 0)
            val texId = texIds[0]
            GLES20.glBindTexture(GLES11Ext.GL_TEXTURE_EXTERNAL_OES, texId)
            GLES20.glTexParameteri(
                GLES11Ext.GL_TEXTURE_EXTERNAL_OES,
                GLES20.GL_TEXTURE_MIN_FILTER,
                GLES20.GL_LINEAR,
            )
            GLES20.glTexParameteri(
                GLES11Ext.GL_TEXTURE_EXTERNAL_OES,
                GLES20.GL_TEXTURE_MAG_FILTER,
                GLES20.GL_LINEAR,
            )
            GLES20.glTexParameteri(
                GLES11Ext.GL_TEXTURE_EXTERNAL_OES,
                GLES20.GL_TEXTURE_WRAP_S,
                GLES20.GL_CLAMP_TO_EDGE,
            )
            GLES20.glTexParameteri(
                GLES11Ext.GL_TEXTURE_EXTERNAL_OES,
                GLES20.GL_TEXTURE_WRAP_T,
                GLES20.GL_CLAMP_TO_EDGE,
            )

            val st = SurfaceTexture(texId)
            st.setDefaultBufferSize(width, height)
            val mirror = Surface(st)
            surfaceTexture = st
            surface = mirror
            mirrorSurface = mirror

            program = buildProgram()
            val aPosition = GLES20.glGetAttribLocation(program, "aPosition")
            val aTexCoord = GLES20.glGetAttribLocation(program, "aTexCoord")
            val uTexMatrix = GLES20.glGetUniformLocation(program, "uTexMatrix")
            val uTexture = GLES20.glGetUniformLocation(program, "uTexture")

            var frameAvailable = false
            callbackThread = HandlerThread("ScreenShareGLFrames").apply { start() }
            val callbackHandler = Handler(callbackThread.looper)
            st.setOnFrameAvailableListener({ frameAvailable = true }, callbackHandler)

            val positions = floatBuffer(floatArrayOf(-1f, -1f, 1f, -1f, -1f, 1f, 1f, 1f))
            val texCoords = floatBuffer(floatArrayOf(0f, 0f, 1f, 0f, 0f, 1f, 1f, 1f))
            val texMatrix = FloatArray(16)
            val periodNs = 1_000_000_000L / fps.coerceAtLeast(1)
            var nextNs = System.nanoTime()
            var lastPtsNs = 0L
            var hasFrame = false
            var drawn = 0L

            ready.countDown()
            while (running) {
                if (frameAvailable) {
                    frameAvailable = false
                    st.updateTexImage()
                    st.getTransformMatrix(texMatrix)
                    hasFrame = true
                }
                GLES20.glViewport(0, 0, width, height)
                GLES20.glClearColor(0f, 0f, 0f, 1f)
                GLES20.glClear(GLES20.GL_COLOR_BUFFER_BIT)
                if (hasFrame) {
                    GLES20.glUseProgram(program)
                    GLES20.glActiveTexture(GLES20.GL_TEXTURE0)
                    GLES20.glBindTexture(GLES11Ext.GL_TEXTURE_EXTERNAL_OES, texId)
                    GLES20.glUniform1i(uTexture, 0)
                    GLES20.glUniformMatrix4fv(uTexMatrix, 1, false, texMatrix, 0)
                    GLES20.glEnableVertexAttribArray(aPosition)
                    GLES20.glVertexAttribPointer(aPosition, 2, GLES20.GL_FLOAT, false, 0, positions)
                    GLES20.glEnableVertexAttribArray(aTexCoord)
                    GLES20.glVertexAttribPointer(aTexCoord, 2, GLES20.GL_FLOAT, false, 0, texCoords)
                    GLES20.glDrawArrays(GLES20.GL_TRIANGLE_STRIP, 0, 4)
                    GLES20.glDisableVertexAttribArray(aPosition)
                    GLES20.glDisableVertexAttribArray(aTexCoord)
                }
                val nowNs = System.nanoTime()
                val ptsNs = maxOf(nowNs, lastPtsNs + 1_000_000L)
                lastPtsNs = ptsNs
                EGLExt.eglPresentationTimeANDROID(display, windowSurface, ptsNs)
                if (!EGL14.eglSwapBuffers(display, windowSurface)) {
                    AppLog.w("ScreenShare", "eglSwapBuffers failed: 0x${Integer.toHexString(EGL14.eglGetError())}")
                    break
                }
                drawn++
                if (drawn % 300 == 0L) {
                    framesDrawn = drawn
                    AppLog.d("ScreenShare", "mirror frames drawn=$drawn")
                }
                nextNs += periodNs
                val now = System.nanoTime()
                if (nextNs < now - periodNs) nextNs = now // fell behind: do not burst
                val sleepNs = nextNs - System.nanoTime()
                if (sleepNs > 0) LockSupport.parkNanos(sleepNs)
            }
            framesDrawn = drawn
        } catch (e: Exception) {
            AppLog.w("ScreenShare", "mirror renderer failed: ${e.javaClass.simpleName}: ${e.message}")
        } finally {
            running = false
            ready.countDown()
            runCatching { callbackThread?.quitSafely() }
            if (program != 0) runCatching { GLES20.glDeleteProgram(program) }
            runCatching {
                if (display != EGL14.EGL_NO_DISPLAY) {
                    EGL14.eglMakeCurrent(
                        display,
                        EGL14.EGL_NO_SURFACE,
                        EGL14.EGL_NO_SURFACE,
                        EGL14.EGL_NO_CONTEXT,
                    )
                    if (windowSurface != EGL14.EGL_NO_SURFACE) EGL14.eglDestroySurface(display, windowSurface)
                    if (context != EGL14.EGL_NO_CONTEXT) EGL14.eglDestroyContext(display, context)
                    EGL14.eglReleaseThread()
                    EGL14.eglTerminate(display)
                }
            }
            runCatching { surfaceTexture?.release() }
            runCatching { surface?.release() }
            mirrorSurface = null
            AppLog.i("ScreenShare", "mirror renderer stopped frames=$framesDrawn")
        }
    }

    private fun buildProgram(): Int {
        val vertex = compileShader(GLES20.GL_VERTEX_SHADER, VERTEX_SHADER)
        val fragment = compileShader(GLES20.GL_FRAGMENT_SHADER, FRAGMENT_SHADER)
        val program = GLES20.glCreateProgram()
        check(program != 0) { "glCreateProgram failed" }
        GLES20.glAttachShader(program, vertex)
        GLES20.glAttachShader(program, fragment)
        GLES20.glLinkProgram(program)
        val status = IntArray(1)
        GLES20.glGetProgramiv(program, GLES20.GL_LINK_STATUS, status, 0)
        GLES20.glDeleteShader(vertex)
        GLES20.glDeleteShader(fragment)
        if (status[0] == 0) {
            val log = GLES20.glGetProgramInfoLog(program)
            GLES20.glDeleteProgram(program)
            throw IllegalStateException("program link failed: $log")
        }
        return program
    }

    private fun compileShader(type: Int, source: String): Int {
        val shader = GLES20.glCreateShader(type)
        check(shader != 0) { "glCreateShader failed" }
        GLES20.glShaderSource(shader, source)
        GLES20.glCompileShader(shader)
        val status = IntArray(1)
        GLES20.glGetShaderiv(shader, GLES20.GL_COMPILE_STATUS, status, 0)
        if (status[0] == 0) {
            val log = GLES20.glGetShaderInfoLog(shader)
            GLES20.glDeleteShader(shader)
            throw IllegalStateException("shader compile failed: $log")
        }
        return shader
    }

    private fun floatBuffer(values: FloatArray): FloatBuffer =
        ByteBuffer.allocateDirect(values.size * 4).order(ByteOrder.nativeOrder()).asFloatBuffer().apply {
            put(values)
            position(0)
        }

    companion object {
        private const val VERTEX_SHADER = """
            uniform mat4 uTexMatrix;
            attribute vec4 aPosition;
            attribute vec2 aTexCoord;
            varying vec2 vTexCoord;
            void main() {
                gl_Position = aPosition;
                vTexCoord = (uTexMatrix * vec4(aTexCoord, 0.0, 1.0)).xy;
            }
        """

        private const val FRAGMENT_SHADER = """
            #extension GL_OES_EGL_image_external : require
            precision mediump float;
            varying vec2 vTexCoord;
            uniform samplerExternalOES uTexture;
            void main() {
                gl_FragColor = texture2D(uTexture, vTexCoord);
            }
        """
    }
}
