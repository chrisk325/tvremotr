package dev.tvremotr.receiver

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
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

/**
 * Sits between the screen and the video encoder: straightens each frame on the graphics chip and
 * passes frames on at a steady pace the encoder can keep up with. All graphics work happens on a
 * thread of its own; callbacks arrive on that thread.
 */
class ScreenWarper(private val width: Int, private val height: Int, fps: Int, private val output: Surface) {
    private val thread = HandlerThread("screen-warper").apply { start() }
    private val handler = Handler(thread.looper)

    private var display: EGLDisplay = EGL14.EGL_NO_DISPLAY
    private var context: EGLContext = EGL14.EGL_NO_CONTEXT
    private var window: EGLSurface = EGL14.EGL_NO_SURFACE
    private var program = 0
    private var matrixLocation = 0

    /** OpenGL reads this on every draw, so it must not be garbage collected. */
    private val corners = ByteBuffer.allocateDirect(8 * 4).order(ByteOrder.nativeOrder()).asFloatBuffer()
        .apply { put(floatArrayOf(-1f, -1f, 1f, -1f, -1f, 1f, 1f, 1f)).position(0) }
    private var texture: SurfaceTexture? = null
    private var input: Surface? = null
    private val transform = FloatArray(16)

    private var quad = Quad.WHOLE
    private var running = false
    private val pacer = FramePacer(fps)

    /** When the first frame of the video was drawn, in System.nanoTime, or 0 before that. */
    @Volatile
    var firstFrame = 0L
        private set
    private val draw = Runnable { drawFrame() }

    /** Prepares everything and hands over the surface the screen should be mirrored to. */
    fun open(onReady: (Surface) -> Unit, onError: () -> Unit) = handler.post {
        try {
            setUpEgl()
            setUpProgram()
            val ids = IntArray(1)
            GLES20.glGenTextures(1, ids, 0)
            GLES20.glBindTexture(GLES11Ext.GL_TEXTURE_EXTERNAL_OES, ids[0])
            for ((name, value) in listOf(
                GLES20.GL_TEXTURE_MIN_FILTER to GLES20.GL_LINEAR,
                GLES20.GL_TEXTURE_MAG_FILTER to GLES20.GL_LINEAR,
                GLES20.GL_TEXTURE_WRAP_S to GLES20.GL_CLAMP_TO_EDGE,
                GLES20.GL_TEXTURE_WRAP_T to GLES20.GL_CLAMP_TO_EDGE,
            )) GLES20.glTexParameteri(GLES11Ext.GL_TEXTURE_EXTERNAL_OES, name, value)
            val texture = SurfaceTexture(ids[0]).also { this.texture = it }
            texture.setDefaultBufferSize(width, height)
            texture.setOnFrameAvailableListener({ onFrame() }, handler)
            onReady(Surface(texture).also { input = it })
        } catch (_: RuntimeException) {
            onError()
        }
    }

    /**
     * Measures how the picture is bent while the screen shows plain white. Reports null when no
     * clear shape appears in time.
     */
    fun measure(onMeasured: (Quad?) -> Unit) {
        var previous: Quad? = null
        var attempts = 0
        fun attempt() {
            val current = readWhiteArea()
            val settled = current != null && previous?.isCloseTo(current) == true
            when {
                settled -> onMeasured(current)
                ++attempts >= MAX_MEASUREMENTS -> onMeasured(null)
                else -> {
                    previous = current
                    handler.postDelayed(::attempt, 100)
                }
            }
        }
        handler.post(::attempt)
    }

    /** Starts sending frames to the encoder, straightening the picture inside [quad]. */
    fun start(quad: Quad) = handler.post {
        this.quad = quad
        running = true
        drawFrame()
    }

    /** Stops for good. Returns once nothing touches the encoder's surface any more. */
    fun close() {
        val done = CountDownLatch(1)
        handler.post {
            running = false
            handler.removeCallbacksAndMessages(null)
            input?.release()
            texture?.release()
            tearDownEgl()
            done.countDown()
        }
        thread.quitSafely()
        done.await(2, TimeUnit.SECONDS)
    }

    private fun onFrame() {
        if (!running) return
        val wait = pacer.waitTime(System.nanoTime())
        handler.removeCallbacks(draw)
        // A skipped frame must still be fetched later, or the screen stops sending new ones.
        if (wait <= 0) drawFrame() else handler.postDelayed(draw, wait / 1_000_000)
    }

    private fun drawFrame() {
        if (!running) return
        val texture = texture ?: return
        val start = System.nanoTime()
        texture.updateTexImage()
        render(quad)
        EGLExt.eglPresentationTimeANDROID(display, window, start)
        // Blocks while the encoder is still busy with earlier frames.
        EGL14.eglSwapBuffers(display, window)
        if (firstFrame == 0L) firstFrame = start
        pacer.onFrame(start, System.nanoTime())
        // Repeats the picture now and then while nothing on the screen moves.
        handler.removeCallbacks(draw)
        handler.postDelayed(draw, IDLE_REPEAT_MS)
    }

    private fun render(quad: Quad) {
        checkNotNull(texture).getTransformMatrix(transform)
        val rows = samplingMatrix(quad, transform)
        // OpenGL wants the matrix by columns.
        val columns = FloatArray(9) { rows[it % 3 * 3 + it / 3] }
        GLES20.glViewport(0, 0, width, height)
        GLES20.glUniformMatrix3fv(matrixLocation, 1, false, columns, 0)
        GLES20.glDrawArrays(GLES20.GL_TRIANGLE_STRIP, 0, 4)
    }

    /** Draws the frame as captured and looks for the white area. Nothing is sent to the encoder. */
    private fun readWhiteArea(): Quad? {
        val texture = texture ?: return null
        texture.updateTexImage()
        if (texture.timestamp == 0L) return null // Nothing captured yet.
        render(Quad.WHOLE)
        val pixels = ByteBuffer.allocateDirect(width * height * 4).order(ByteOrder.nativeOrder())
        GLES20.glReadPixels(0, 0, width, height, GLES20.GL_RGBA, GLES20.GL_UNSIGNED_BYTE, pixels)
        return Quad.find(width, height) { x, y ->
            // The first row in memory is the bottom one.
            val at = ((height - 1 - y) * width + x) * 4
            (0..2).all { pixels.get(at + it).toInt() and 0xFF > 128 }
        }
    }

    private fun setUpEgl() {
        display = EGL14.eglGetDisplay(EGL14.EGL_DEFAULT_DISPLAY)
        val version = IntArray(2)
        check(EGL14.eglInitialize(display, version, 0, version, 1))
        val attributes = intArrayOf(
            EGL14.EGL_RED_SIZE, 8, EGL14.EGL_GREEN_SIZE, 8, EGL14.EGL_BLUE_SIZE, 8, EGL14.EGL_ALPHA_SIZE, 8,
            EGL14.EGL_RENDERABLE_TYPE, EGL14.EGL_OPENGL_ES2_BIT,
            EGL_RECORDABLE_ANDROID, 1,
            EGL14.EGL_NONE,
        )
        val configs = arrayOfNulls<EGLConfig>(1)
        val count = IntArray(1)
        check(EGL14.eglChooseConfig(display, attributes, 0, configs, 0, 1, count, 0) && count[0] > 0)
        val contextAttributes = intArrayOf(EGL14.EGL_CONTEXT_CLIENT_VERSION, 2, EGL14.EGL_NONE)
        context = EGL14.eglCreateContext(display, configs[0], EGL14.EGL_NO_CONTEXT, contextAttributes, 0)
        window = EGL14.eglCreateWindowSurface(display, configs[0], output, intArrayOf(EGL14.EGL_NONE), 0)
        check(EGL14.eglMakeCurrent(display, window, window, context))
    }

    private fun setUpProgram() {
        program = GLES20.glCreateProgram()
        for ((type, source) in listOf(
            GLES20.GL_VERTEX_SHADER to VERTEX_SHADER,
            GLES20.GL_FRAGMENT_SHADER to FRAGMENT_SHADER,
        )) {
            val shader = GLES20.glCreateShader(type)
            GLES20.glShaderSource(shader, source)
            GLES20.glCompileShader(shader)
            GLES20.glAttachShader(program, shader)
        }
        GLES20.glLinkProgram(program)
        val linked = IntArray(1)
        GLES20.glGetProgramiv(program, GLES20.GL_LINK_STATUS, linked, 0)
        check(linked[0] == GLES20.GL_TRUE)
        GLES20.glUseProgram(program)
        matrixLocation = GLES20.glGetUniformLocation(program, "matrix")

        val position = GLES20.glGetAttribLocation(program, "position")
        GLES20.glEnableVertexAttribArray(position)
        GLES20.glVertexAttribPointer(position, 2, GLES20.GL_FLOAT, false, 0, corners)
    }

    private fun tearDownEgl() {
        if (display == EGL14.EGL_NO_DISPLAY) return
        EGL14.eglMakeCurrent(display, EGL14.EGL_NO_SURFACE, EGL14.EGL_NO_SURFACE, EGL14.EGL_NO_CONTEXT)
        if (window != EGL14.EGL_NO_SURFACE) EGL14.eglDestroySurface(display, window)
        if (context != EGL14.EGL_NO_CONTEXT) EGL14.eglDestroyContext(display, context)
        EGL14.eglReleaseThread()
    }

    private companion object {
        const val EGL_RECORDABLE_ANDROID = 0x3142
        const val IDLE_REPEAT_MS = 250L
        const val MAX_MEASUREMENTS = 20

        const val VERTEX_SHADER = """
            attribute vec2 position;
            uniform mat3 matrix;
            varying vec3 source;
            void main() {
                gl_Position = vec4(position, 0.0, 1.0);
                source = matrix * vec3((position.x + 1.0) / 2.0, (1.0 - position.y) / 2.0, 1.0);
            }
        """

        const val FRAGMENT_SHADER = """
            #extension GL_OES_EGL_image_external : require
            #ifdef GL_FRAGMENT_PRECISION_HIGH
            precision highp float;
            #else
            precision mediump float;
            #endif
            varying vec3 source;
            uniform samplerExternalOES screen;
            void main() {
                gl_FragColor = texture2D(screen, source.xy / source.z);
            }
        """
    }
}
