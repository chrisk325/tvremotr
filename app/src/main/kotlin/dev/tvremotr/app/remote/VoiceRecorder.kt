package dev.tvremotr.app.remote

import android.annotation.SuppressLint
import android.media.AudioFormat
import android.media.AudioRecord
import android.media.MediaRecorder
import java.io.IOException
import kotlin.math.sqrt
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.isActive
import kotlinx.coroutines.withContext

/** Records microphone audio in the only format TVs accept: 16-bit mono PCM at 8 kHz. */
object VoiceRecorder {
    private const val SAMPLE_RATE = 8_000

    /** TVs reject smaller chunks. This is half a second of audio. */
    private const val CHUNK_BYTES = 8 * 1024
    private const val READ_BYTES = 1024

    /**
     * Records until cancelled. [onChunk] gets audio to send, [onLevel] a loudness from 0 to 1.
     * The caller must hold the microphone permission.
     */
    @SuppressLint("MissingPermission")
    suspend fun record(onChunk: (ByteArray) -> Unit, onLevel: (Float) -> Unit) = withContext(Dispatchers.IO) {
        val minBuffer = AudioRecord.getMinBufferSize(
            SAMPLE_RATE, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT,
        )
        val recorder = AudioRecord(
            MediaRecorder.AudioSource.VOICE_RECOGNITION, SAMPLE_RATE,
            AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT, maxOf(minBuffer, CHUNK_BYTES * 2),
        )
        try {
            if (recorder.state != AudioRecord.STATE_INITIALIZED) throw IOException("The microphone is unavailable")
            recorder.startRecording()
            val chunk = ByteArray(CHUNK_BYTES)
            var filled = 0
            while (currentCoroutineContext().isActive) {
                val read = recorder.read(chunk, filled, minOf(READ_BYTES, CHUNK_BYTES - filled))
                if (read < 0) throw IOException("Recording failed")
                onLevel(loudness(chunk, filled, read))
                filled += read
                if (filled == CHUNK_BYTES) {
                    onChunk(chunk.copyOf())
                    filled = 0
                }
            }
            // Pad what's left with silence so the end of the sentence isn't lost.
            if (filled > 0) {
                chunk.fill(0, filled)
                onChunk(chunk.copyOf())
            }
        } finally {
            runCatching { recorder.stop() }
            recorder.release()
        }
    }

    private fun loudness(data: ByteArray, offset: Int, length: Int): Float {
        if (length < 2) return 0f
        var sum = 0.0
        for (i in offset until offset + length - 1 step 2) {
            val sample = (data[i + 1].toInt() shl 8) or (data[i].toInt() and 0xFF)
            sum += sample.toDouble() * sample
        }
        return (sqrt(sum / (length / 2)) / 6_000).toFloat().coerceIn(0f, 1f)
    }
}
