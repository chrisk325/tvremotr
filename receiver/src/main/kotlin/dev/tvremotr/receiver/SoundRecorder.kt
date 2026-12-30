package dev.tvremotr.receiver

import android.annotation.SuppressLint
import android.annotation.TargetApi
import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioPlaybackCaptureConfiguration
import android.media.AudioRecord
import android.media.MediaCodec
import android.media.MediaCodecInfo
import android.media.MediaExtractor
import android.media.MediaFormat
import android.media.MediaMuxer
import android.media.projection.MediaProjection
import java.io.DataInputStream
import java.io.DataOutputStream
import java.io.EOFException
import java.io.File
import java.io.IOException
import java.nio.ByteBuffer
import kotlin.concurrent.thread

/**
 * Records what other apps play, next to the video rather than into it: if anything about the sound
 * fails, the video is still fine. [mergeInto] puts the two together afterwards. The caller must
 * hold the audio permission.
 */
@TargetApi(29)
class SoundRecorder(private val file: File) {
    private var worker: Thread? = null

    @Volatile
    private var stopping = false

    @Volatile
    private var format: MediaFormat? = null

    /** Returns false when this device can't record sound. */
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
        worker = thread(name = "sound-recorder") {
            try {
                DataOutputStream(file.outputStream().buffered()).use { encode(record, encoder, it) }
            } catch (_: Exception) {
                // What was recorded so far is still good.
            } finally {
                runCatching { record.stop() }
                record.release()
                encoder.release()
            }
        }
        return true
    }

    /** Stops recording without waiting; [mergeInto] or [discard] has to follow. */
    fun stop() {
        stopping = true
    }

    fun discard() {
        stop()
        thread {
            worker?.join(JOIN_MS)
            file.delete()
        }
    }

    /**
     * Writes [video] with the sound added to [output]. [videoStart] is when the first frame was
     * drawn, in System.nanoTime. Blocks; returns false if there's no usable sound.
     */
    fun mergeInto(output: File, video: File, videoStart: Long): Boolean {
        stop()
        worker?.join(JOIN_MS)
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

    private fun encode(record: AudioRecord, encoder: MediaCodec, out: DataOutputStream) {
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
                drain(encoder, info, out)
            }
            if (input < 0) break
            encoder.getInputBuffer(input)!!.apply { clear() }.put(pcm, 0, count)
            encoder.queueInputBuffer(input, 0, count, time / 1_000, 0)
        }
    }

    private fun drain(encoder: MediaCodec, info: MediaCodec.BufferInfo, out: DataOutputStream) {
        while (true) {
            val index = encoder.dequeueOutputBuffer(info, 0)
            if (index == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED) {
                format = encoder.outputFormat
                continue
            }
            if (index < 0) return
            // The configuration is part of the format already.
            if (info.size > 0 && info.flags and MediaCodec.BUFFER_FLAG_CODEC_CONFIG == 0) {
                val data = ByteArray(info.size)
                encoder.getOutputBuffer(index)!!.apply { position(info.offset) }.get(data)
                out.writeLong(info.presentationTimeUs)
                out.writeInt(data.size)
                out.write(data)
            }
            encoder.releaseOutputBuffer(index, false)
        }
    }

    private companion object {
        const val RATE = 48_000
        const val CHANNELS = 2
        const val FRAME_BYTES = 2 * CHANNELS
        const val CHUNK_BYTES = 1_024 * FRAME_BYTES // One AAC frame.
        const val MAX_VIDEO_SAMPLE = 4 * 1024 * 1024
        const val JOIN_MS = 3_000L
    }
}
