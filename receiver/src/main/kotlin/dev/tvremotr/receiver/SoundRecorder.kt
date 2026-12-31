package dev.tvremotr.receiver

import android.annotation.TargetApi
import android.media.MediaCodec
import android.media.MediaExtractor
import android.media.MediaFormat
import android.media.MediaMuxer
import android.media.projection.MediaProjection
import dev.tvremotr.media.SoundCapture
import java.io.DataInputStream
import java.io.DataOutputStream
import java.io.EOFException
import java.io.File
import java.io.IOException
import java.nio.ByteBuffer
import kotlin.concurrent.thread

/**
 * Records what other apps play, next to the video rather than into it: if anything about the sound
 * fails, the video is still fine. [mergeInto] puts the two together afterwards.
 */
@TargetApi(29)
class SoundRecorder(private val file: File) {
    private var out: DataOutputStream? = null

    @Volatile
    private var format: MediaFormat? = null

    private val capture = SoundCapture(
        onFormat = { format = it },
        onPacket = { timeUs, data ->
            out?.run {
                writeLong(timeUs)
                writeInt(data.size)
                write(data)
            }
        },
    )

    /** Returns false when this device can't record sound. The caller must hold the audio permission. */
    fun start(projection: MediaProjection): Boolean = try {
        out = DataOutputStream(file.outputStream().buffered())
        capture.start(projection).also { if (!it) finish() }
    } catch (_: IOException) {
        false
    }

    /** Stops recording without waiting; [mergeInto] or [discard] has to follow. */
    fun stop() = capture.stop()

    fun discard() {
        stop()
        thread {
            finish()
            file.delete()
        }
    }

    private fun finish() {
        capture.join()
        runCatching { out?.close() }
    }

    /**
     * Writes [video] with the sound added to [output]. [videoStart] is when the first frame was
     * drawn, in System.nanoTime. Blocks; returns false if there's no usable sound.
     */
    fun mergeInto(output: File, video: File, videoStart: Long): Boolean {
        stop()
        finish()
        val soundFormat = format
        if (soundFormat == null || videoStart == 0L) return false.also { file.delete() }
        val extractor = MediaExtractor()
        var muxer: MediaMuxer? = null
        return try {
            extractor.setDataSource(video.path)
            val track = (0 until extractor.trackCount).first {
                extractor.getTrackFormat(it).getString(MediaFormat.KEY_MIME).orEmpty().startsWith("video/")
            }
            extractor.selectTrack(track)
            muxer = MediaMuxer(output.path, MediaMuxer.OutputFormat.MUXER_OUTPUT_MPEG_4)
            val videoTrack = muxer.addTrack(extractor.getTrackFormat(track))
            val soundTrack = muxer.addTrack(soundFormat)
            muxer.start()
            DataInputStream(file.inputStream().buffered()).use { sound ->
                interleave(muxer, extractor, videoTrack, sound, soundTrack, videoStart / 1_000)
            }
            muxer.stop()
            true
        } catch (_: Exception) {
            false
        } finally {
            runCatching { muxer?.release() }
            extractor.release()
            file.delete()
        }
    }

    /** Copies both tracks in order of time, which lets players read the file in one go. */
    private fun interleave(
        muxer: MediaMuxer,
        video: MediaExtractor,
        videoTrack: Int,
        sound: DataInputStream,
        soundTrack: Int,
        videoStartUs: Long,
    ) {
        val videoBuffer = ByteBuffer.allocateDirect(MAX_VIDEO_SAMPLE)
        val info = MediaCodec.BufferInfo()
        // The sound starts slightly before the first frame; that part has no picture to go with.
        var packet = nextPacket(sound, videoStartUs)
        while (true) {
            val videoTime = video.sampleTime // Negative at the end.
            val current = packet
            if (current != null && (videoTime < 0 || current.time <= videoTime)) {
                info.set(0, current.data.size, current.time, 0)
                muxer.writeSampleData(soundTrack, ByteBuffer.wrap(current.data), info)
                packet = nextPacket(sound, videoStartUs)
            } else if (videoTime >= 0) {
                val size = video.readSampleData(videoBuffer, 0)
                val isKeyFrame = video.sampleFlags and MediaExtractor.SAMPLE_FLAG_SYNC != 0
                info.set(0, size, videoTime, if (isKeyFrame) MediaCodec.BUFFER_FLAG_KEY_FRAME else 0)
                muxer.writeSampleData(videoTrack, videoBuffer, info)
                video.advance()
            } else {
                return
            }
        }
    }

    private class Packet(val time: Long, val data: ByteArray)

    private fun nextPacket(sound: DataInputStream, startUs: Long): Packet? {
        while (true) {
            try {
                val time = sound.readLong() - startUs
                val data = ByteArray(sound.readInt()).also(sound::readFully)
                if (time >= 0) return Packet(time, data)
            } catch (_: EOFException) {
                return null
            }
        }
    }

    private companion object {
        const val MAX_VIDEO_SAMPLE = 4 * 1024 * 1024
    }
}
