package dev.tvremotr.app.cast

import android.hardware.display.DisplayManager
import android.hardware.display.VirtualDisplay
import android.media.MediaCodec
import android.media.MediaCodecInfo
import android.media.MediaFormat
import android.media.projection.MediaProjection
import android.os.Handler
import android.os.Looper
import android.view.Surface
import dev.tvremotr.media.SoundCapture
import dev.tvremotr.protocol.CastLink
import dev.tvremotr.protocol.CastMessage
import java.io.IOException
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import kotlin.math.roundToInt

/** Streams this phone's screen, and its sound where possible, over an open [link]. */
class CastSession(
    private val projection: MediaProjection,
    private val link: CastLink,
    private val withSound: Boolean,
    /** Called on the main thread when the TV ended the cast or the connection was lost. */
    private val onLost: () -> Unit,
) {
    private val main = Handler(Looper.getMainLooper())
    private val keepAlive = Executors.newSingleThreadScheduledExecutor()
    private var display: VirtualDisplay? = null
    private var encoder: ScreenEncoder? = null
    private var sound: SoundCapture? = null
    private var size: Size? = null

    @Volatile
    private var ended = false

    /** Starts streaming a screen of the given size; call again when the phone is turned. */
    fun show(screenWidth: Int, screenHeight: Int, density: Int) {
        val size = Size.fit(screenWidth, screenHeight)
        if (ended || size == this.size) return
        this.size = size
        val previous = encoder
        val encoder = ScreenEncoder(size, ::send).also { this.encoder = it }
        val display = display
        if (display == null) {
            this.display = projection.createVirtualDisplay(
                "TV Remotr cast", size.width, size.height, density,
                DisplayManager.VIRTUAL_DISPLAY_FLAG_AUTO_MIRROR, encoder.surface, null, main,
            )
            keepAlive.scheduleWithFixedDelay({ sending { keepAlive() } }, KEEP_ALIVE_S, KEEP_ALIVE_S, TimeUnit.SECONDS)
            if (withSound) startSound()
        } else {
            // Since Android 14 a projection can only be used for one display, so reshape that one.
            display.resize(size.width, size.height, density)
            display.surface = encoder.surface
        }
        previous?.stop()
        encoder.start()
    }

    fun stop() {
        ended = true
        keepAlive.shutdownNow()
        sound?.stop()
        display?.release()
        encoder?.stop()
        // Closing can wait for the network, which isn't allowed on the main thread.
        Thread(link::close).start()
    }

    private fun startSound() {
        val capture = SoundCapture(
            onFormat = { format ->
                val config = format.getByteBuffer("csd-0") ?: throw IOException("No sound configuration")
                val bytes = ByteArray(config.remaining()).also { config.duplicate().get(it) }
                send(CastMessage.Media(isVideo = false, isConfig = true, timeUs = 0, data = bytes))
            },
            onPacket = { timeUs, data -> send(CastMessage.Media(isVideo = false, isConfig = false, timeUs, data)) },
        )
        if (capture.start(projection)) sound = capture
    }

    private fun send(message: CastMessage) = sending { send(message) }

    private fun sending(block: CastLink.() -> Unit) {
        try {
            link.block()
        } catch (e: IOException) {
            if (!ended) {
                ended = true
                main.post(onLost)
            }
            throw e
        }
    }

    private companion object {
        const val KEEP_ALIVE_S = 4L
    }
}

data class Size(val width: Int, val height: Int) {
    companion object {
        private const val LONGEST = 1920

        /** Every encoder can handle multiples of this. */
        private const val BLOCK = 16

        /** Scales a screen down to full HD at most. */
        fun fit(width: Int, height: Int): Size {
            val scale = minOf(1f, LONGEST.toFloat() / maxOf(width, height))
            fun aligned(length: Int) = ((length * scale / BLOCK).roundToInt() * BLOCK).coerceAtLeast(BLOCK)
            return Size(aligned(width), aligned(height))
        }
    }
}

/** Encodes one screen size. Turning the phone replaces the whole encoder. */
private class ScreenEncoder(private val size: Size, private val send: (CastMessage) -> Unit) {
    private val codec = MediaCodec.createEncoderByType(MediaFormat.MIMETYPE_VIDEO_AVC)
    val surface: Surface

    @Volatile
    private var stopping = false

    init {
        val format = MediaFormat.createVideoFormat(MediaFormat.MIMETYPE_VIDEO_AVC, size.width, size.height).apply {
            setInteger(MediaFormat.KEY_COLOR_FORMAT, MediaCodecInfo.CodecCapabilities.COLOR_FormatSurface)
            setInteger(MediaFormat.KEY_BIT_RATE, 10_000_000)
            setInteger(MediaFormat.KEY_FRAME_RATE, FPS)
            setInteger(MediaFormat.KEY_I_FRAME_INTERVAL, 2)
            setInteger(MediaFormat.KEY_PRIORITY, 0) // Real time.
            // Phones with faster screens would otherwise send more than the TV can show.
            setFloat("max-fps-to-encoder", FPS.toFloat())
            // Sharpens up a picture that stopped moving.
            setLong(MediaFormat.KEY_REPEAT_PREVIOUS_FRAME_AFTER, 100_000)
        }
        try {
            codec.configure(format, null, null, MediaCodec.CONFIGURE_FLAG_ENCODE)
            surface = codec.createInputSurface()
            codec.start()
        } catch (e: RuntimeException) {
            codec.release()
            throw e
        }
    }

    fun start() {
        Thread(::run, "cast-encoder").start()
    }

    fun stop() {
        stopping = true
    }

    private fun run() {
        val info = MediaCodec.BufferInfo()
        try {
            send(CastMessage.VideoSize(size.width, size.height))
            while (!stopping) {
                val index = codec.dequeueOutputBuffer(info, 100_000)
                if (index < 0) continue
                val data = ByteArray(info.size)
                codec.getOutputBuffer(index)!!.apply { position(info.offset) }.get(data)
                val isConfig = info.flags and MediaCodec.BUFFER_FLAG_CODEC_CONFIG != 0
                codec.releaseOutputBuffer(index, false)
                // A slow network holds this up, which makes the encoder skip frames instead of lagging.
                if (data.isNotEmpty() && !stopping) {
                    send(CastMessage.Media(isVideo = true, isConfig, info.presentationTimeUs, data))
                }
            }
        } catch (_: IOException) {
            // Reported by the session.
        } catch (_: IllegalStateException) {
            // The encoder was taken away, for example by a phone call.
        } finally {
            runCatching { codec.stop() }
            codec.release()
            surface.release()
        }
    }

    private companion object {
        const val FPS = 60
    }
}
