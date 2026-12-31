package dev.tvremotr.receiver

import android.content.Intent
import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioManager
import android.media.AudioTrack
import android.media.MediaCodec
import android.media.MediaFormat
import android.view.Surface
import dev.tvremotr.media.SoundCapture
import dev.tvremotr.protocol.CastMessage
import dev.tvremotr.protocol.PhoneChannel
import java.nio.ByteBuffer
import java.util.concurrent.LinkedBlockingDeque
import java.util.concurrent.TimeUnit
import kotlin.concurrent.thread

/**
 * Shows a phone's screen as it comes in. Everything is played as soon as it can be, because on a
 * mirrored screen a delay is worse than a skipped frame. One phone at a time; the newest wins.
 */
class CastPlayer(private val app: ReceiverApp) {
    private val lock = Object()
    private var phone: PhoneChannel? = null
    private var surface: Surface? = null
    private var video: VideoDecoder? = null
    private var sound: SoundPlayer? = null

    /** The shape of the phone's screen, for the activity to follow. Used on the main thread. */
    var onSize: ((width: Int, height: Int) -> Unit)? = null
        set(value) {
            field = value
            value?.invoke(width, height)
        }

    @Volatile
    private var width = 16

    @Volatile
    private var height = 9

    fun handle(message: CastMessage, from: PhoneChannel) {
        when (message) {
            is CastMessage.VideoSize -> begin(message, from)
            is CastMessage.Media -> {
                if (from !== phone) return
                try {
                    if (message.isVideo) playVideo(message, from) else playSound(message)
                } catch (_: RuntimeException) {
                    // The surface went away or the decoder gave up; either way there's no picture.
                    if (message.isVideo) stop(from)
                }
            }
        }
    }

    /** Ends the cast of [from], or whichever is running. */
    fun stop(from: PhoneChannel? = phone) {
        val ending = synchronized(lock) {
            if (from == null || from !== phone) return
            phone = null
            release()
            lock.notifyAll()
            from
        }
        ending.hangUp()
        app.main.post {
            if (phone != null) return@post // Another phone took over, and the screen stays.
            // A closing screen takes a while to go; the next cast must not mistake it for its own.
            synchronized(lock) { surface = null }
            CastActivity.close()
        }
    }

    fun onSurface(new: Surface) = synchronized(lock) {
        surface = new
        lock.notifyAll()
    }

    fun onSurfaceGone(old: Surface) = synchronized(lock) {
        if (surface !== old) return@synchronized
        surface = null
        // The decoder must let go of the surface before this returns.
        video?.release()
        video = null
    }

    private fun begin(size: CastMessage.VideoSize, from: PhoneChannel) {
        val isNew = from !== phone
        if (isNew) stop()
        synchronized(lock) {
            phone = from
            video?.release()
            video = null
        }
        width = size.width.coerceAtLeast(1)
        height = size.height.coerceAtLeast(1)
        app.main.post {
            onSize?.invoke(width, height)
            if (!isNew) return@post
            val intent = Intent(app, CastActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            // Prefer the accessibility service: Android lets it open screens from the background.
            (RemoteAccessibilityService.instance ?: app).startActivity(intent)
        }
    }

    private fun playVideo(message: CastMessage.Media, from: PhoneChannel) {
        if (message.isConfig) {
            val target = awaitSurface(from) ?: return stop(from)
            synchronized(lock) {
                if (from !== phone || surface !== target) return
                video?.release()
                video = VideoDecoder(width, height, message.data, target)
            }
        } else {
            video?.decode(message)
        }
    }

    private fun playSound(message: CastMessage.Media) {
        if (message.isConfig) {
            synchronized(lock) {
                sound?.release()
                sound = SoundPlayer(message.data)
            }
        } else {
            sound?.play(message)
        }
    }

    /** The screen takes a moment to open. Null if Android didn't let it. */
    private fun awaitSurface(from: PhoneChannel): Surface? = synchronized(lock) {
        val deadline = System.nanoTime() + SURFACE_TIMEOUT_MS * 1_000_000
        while (surface == null && from === phone) {
            val left = (deadline - System.nanoTime()) / 1_000_000
            if (left <= 0) return null
            lock.wait(left)
        }
        surface
    }

    private fun release() {
        video?.release()
        video = null
        sound?.release()
        sound = null
    }

    private companion object {
        const val SURFACE_TIMEOUT_MS = 10_000L
    }
}

private class VideoDecoder(width: Int, height: Int, config: ByteArray, surface: Surface) {
    private val codec = MediaCodec.createDecoderByType(MediaFormat.MIMETYPE_VIDEO_AVC)

    @Volatile
    private var released = false

    init {
        val format = MediaFormat.createVideoFormat(MediaFormat.MIMETYPE_VIDEO_AVC, width, height)
        format.setByteBuffer("csd-0", ByteBuffer.wrap(config))
        try {
            codec.configure(format, surface, null, 0)
            codec.start()
        } catch (e: RuntimeException) {
            codec.release()
            throw e
        }
        thread(name = "cast-video") { render() }
    }

    fun decode(message: CastMessage.Media) {
        while (!released) {
            val index = codec.dequeueInputBuffer(10_000)
            if (index < 0) continue
            val buffer = codec.getInputBuffer(index) ?: return
            buffer.clear()
            buffer.put(message.data)
            codec.queueInputBuffer(index, 0, message.data.size, message.timeUs, 0)
            return
        }
    }

    private fun render() {
        val info = MediaCodec.BufferInfo()
        try {
            while (!released) {
                var index = codec.dequeueOutputBuffer(info, 20_000)
                if (index < 0) continue
                // After a hiccup, jump to the newest frame instead of replaying the ones missed.
                while (true) {
                    val newer = codec.dequeueOutputBuffer(info, 0)
                    if (newer == MediaCodec.INFO_TRY_AGAIN_LATER) break
                    if (newer < 0) continue
                    codec.releaseOutputBuffer(index, false)
                    index = newer
                }
                codec.releaseOutputBuffer(index, true)
            }
        } catch (_: IllegalStateException) {
            // Released while waiting.
        }
    }

    fun release() {
        if (released) return
        released = true
        runCatching { codec.stop() }
        codec.release()
    }
}

private class SoundPlayer(config: ByteArray) {
    private val packets = LinkedBlockingDeque<CastMessage.Media>()

    @Volatile
    private var released = false

    init {
        thread(name = "cast-sound") { runCatching { play(config) } }
    }

    fun play(message: CastMessage.Media) {
        // Late sound is dropped, or it would stay behind the picture for good.
        if (packets.size > MAX_WAITING) packets.clear()
        packets += message
    }

    fun release() {
        released = true
    }

    private fun play(config: ByteArray) {
        val format = MediaFormat.createAudioFormat(
            MediaFormat.MIMETYPE_AUDIO_AAC, SoundCapture.RATE, SoundCapture.CHANNELS,
        )
        format.setByteBuffer("csd-0", ByteBuffer.wrap(config))
        val codec = MediaCodec.createDecoderByType(MediaFormat.MIMETYPE_AUDIO_AAC)
        var track: AudioTrack? = null
        try {
            codec.configure(format, null, null, 0)
            codec.start()
            track = createTrack().apply { play() }
            val info = MediaCodec.BufferInfo()
            while (!released) {
                val packet = packets.poll(100, TimeUnit.MILLISECONDS)
                if (packet != null) {
                    val index = codec.dequeueInputBuffer(20_000)
                    if (index >= 0) {
                        codec.getInputBuffer(index)!!.apply { clear() }.put(packet.data)
                        codec.queueInputBuffer(index, 0, packet.data.size, packet.timeUs, 0)
                    }
                }
                while (true) {
                    val index = codec.dequeueOutputBuffer(info, 0)
                    if (index == MediaCodec.INFO_TRY_AGAIN_LATER) break
                    if (index < 0) continue
                    val pcm = ByteArray(info.size)
                    codec.getOutputBuffer(index)!!.apply { position(info.offset) }.get(pcm)
                    codec.releaseOutputBuffer(index, false)
                    track.write(pcm, 0, pcm.size)
                }
            }
        } finally {
            codec.release()
            track?.release()
        }
    }

    private fun createTrack(): AudioTrack {
        val minimum = AudioTrack.getMinBufferSize(
            SoundCapture.RATE, AudioFormat.CHANNEL_OUT_STEREO, AudioFormat.ENCODING_PCM_16BIT,
        )
        return AudioTrack(
            AudioAttributes.Builder()
                .setUsage(AudioAttributes.USAGE_MEDIA)
                .setContentType(AudioAttributes.CONTENT_TYPE_MOVIE)
                .build(),
            AudioFormat.Builder()
                .setSampleRate(SoundCapture.RATE)
                .setChannelMask(AudioFormat.CHANNEL_OUT_STEREO)
                .setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                .build(),
            minimum * 2, AudioTrack.MODE_STREAM, AudioManager.AUDIO_SESSION_ID_GENERATE,
        )
    }

    private companion object {
        const val MAX_WAITING = 15 // About 300 ms.
    }
}
