package dev.tvremotr.media

import android.annotation.SuppressLint
import android.annotation.TargetApi
import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioPlaybackCaptureConfiguration
import android.media.AudioRecord
import android.media.MediaCodec
import android.media.MediaCodecInfo
import android.media.MediaFormat
import android.media.projection.MediaProjection
import java.io.IOException
import kotlin.concurrent.thread

/** Captures what other apps play and encodes it as AAC. Callbacks arrive on a thread of its own. */
@TargetApi(29)
class SoundCapture(
    /** Called once, before the first packet. */
    private val onFormat: (MediaFormat) -> Unit,
    /** Gets the time in microseconds of System.nanoTime. An exception ends the capture. */
    private val onPacket: (timeUs: Long, data: ByteArray) -> Unit,
) {
    private var worker: Thread? = null

    @Volatile
    private var stopping = false

    /** Returns false when this device can't capture sound. The caller must hold the audio permission. */
    @SuppressLint("MissingPermission")
    fun start(projection: MediaProjection): Boolean {
        var record: AudioRecord? = null
        var encoder: MediaCodec? = null
        try {
            val sources = AudioPlaybackCaptureConfiguration.Builder(projection)
                .addMatchingUsage(AudioAttributes.USAGE_MEDIA)
                .addMatchingUsage(AudioAttributes.USAGE_GAME)
                .addMatchingUsage(AudioAttributes.USAGE_UNKNOWN)
                .build()
            val pcm = AudioFormat.Builder()
                .setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                .setSampleRate(RATE)
                .setChannelMask(AudioFormat.CHANNEL_IN_STEREO)
                .build()
            val minimum = AudioRecord.getMinBufferSize(RATE, AudioFormat.CHANNEL_IN_STEREO, AudioFormat.ENCODING_PCM_16BIT)
            record = AudioRecord.Builder()
                .setAudioPlaybackCaptureConfig(sources)
                .setAudioFormat(pcm)
                .setBufferSizeInBytes(maxOf(minimum * 4, RATE * FRAME_BYTES / 2))
                .build()
            val aac = MediaFormat.createAudioFormat(MediaFormat.MIMETYPE_AUDIO_AAC, RATE, CHANNELS).apply {
                setInteger(MediaFormat.KEY_AAC_PROFILE, MediaCodecInfo.CodecProfileLevel.AACObjectLC)
                setInteger(MediaFormat.KEY_BIT_RATE, 192_000)
                setInteger(MediaFormat.KEY_MAX_INPUT_SIZE, CHUNK_BYTES)
            }
            encoder = MediaCodec.createEncoderByType(MediaFormat.MIMETYPE_AUDIO_AAC)
            encoder.configure(aac, null, null, MediaCodec.CONFIGURE_FLAG_ENCODE)
            encoder.start()
            record.startRecording()
            if (record.recordingState != AudioRecord.RECORDSTATE_RECORDING) throw IOException("No sound capture")
        } catch (_: Exception) {
            record?.release()
            encoder?.release()
            return false
        }
        worker = thread(name = "sound-capture") {
            try {
                encode(record, encoder)
            } catch (_: Exception) {
                // The sound just ends here; whoever uses it carries on without.
            } finally {
                runCatching { record.stop() }
                record.release()
                encoder.release()
            }
        }
        return true
    }

    /** Asks the capture to end, without waiting for it. */
    fun stop() {
        stopping = true
    }

    /** Waits until no more callbacks can arrive. */
    fun join() {
        worker?.join(JOIN_MS)
    }

    private fun encode(record: AudioRecord, encoder: MediaCodec) {
        val clock = SampleClock(RATE)
        val pcm = ByteArray(CHUNK_BYTES)
        val info = MediaCodec.BufferInfo()
        while (!stopping) {
            val count = record.read(pcm, 0, pcm.size)
            if (count < 0) throw IOException("Sound capture ended")
            if (count == 0) continue
            val time = clock.next(count / FRAME_BYTES, System.nanoTime())
            var input = -1
            while (input < 0 && !stopping) {
                input = encoder.dequeueInputBuffer(10_000)
                drain(encoder, info)
            }
            if (input < 0) break
            encoder.getInputBuffer(input)!!.apply { clear() }.put(pcm, 0, count)
            encoder.queueInputBuffer(input, 0, count, time / 1_000, 0)
        }
    }

    private fun drain(encoder: MediaCodec, info: MediaCodec.BufferInfo) {
        while (true) {
            val index = encoder.dequeueOutputBuffer(info, 0)
            if (index == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED) {
                onFormat(encoder.outputFormat)
                continue
            }
            if (index < 0) return
            // The configuration is part of the format already.
            val data = if (info.size > 0 && info.flags and MediaCodec.BUFFER_FLAG_CODEC_CONFIG == 0) {
                ByteArray(info.size).also { encoder.getOutputBuffer(index)!!.apply { position(info.offset) }.get(it) }
            } else {
                null
            }
            val time = info.presentationTimeUs
            encoder.releaseOutputBuffer(index, false)
            if (data != null) onPacket(time, data)
        }
    }

    companion object {
        const val RATE = 48_000
        const val CHANNELS = 2
        private const val FRAME_BYTES = 2 * CHANNELS
        private const val CHUNK_BYTES = 1_024 * FRAME_BYTES // One AAC frame.
        private const val JOIN_MS = 3_000L
    }
}
