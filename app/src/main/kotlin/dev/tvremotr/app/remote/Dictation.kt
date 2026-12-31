package dev.tvremotr.app.remote

import android.content.Context
import android.content.Intent
import android.os.Bundle
import android.speech.RecognitionListener
import android.speech.RecognizerIntent
import android.speech.SpeechRecognizer

enum class DictationProblem {
    /** This phone has no speech recognition installed. */
    Unavailable,
    NothingHeard,
    NoConnection,
    Failed,
}

/**
 * Turns speech into text with the phone's own speech recognition, for TVs that don't take voice.
 * Use on the main thread; the caller must hold the microphone permission.
 */
class Dictation(
    private val context: Context,
    /** Reports [VoiceState.Idle] when it's over, in whatever way. */
    private val onState: (VoiceState) -> Unit,
    private val onText: (String) -> Unit,
    private val onProblem: (DictationProblem) -> Unit,
) {
    private var recognizer: SpeechRecognizer? = null
    private var heard = ""
    private var level = 0f

    fun start() {
        if (recognizer != null) return
        if (!SpeechRecognizer.isRecognitionAvailable(context)) return onProblem(DictationProblem.Unavailable)
        heard = ""
        level = 0f
        onState(VoiceState.Starting)
        recognizer = SpeechRecognizer.createSpeechRecognizer(context).apply {
            setRecognitionListener(Listener())
            startListening(
                Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH)
                    .putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
                    .putExtra(RecognizerIntent.EXTRA_PARTIAL_RESULTS, true)
                    .putExtra(RecognizerIntent.EXTRA_CALLING_PACKAGE, context.packageName),
            )
        }
    }

    /** Stops listening and uses what was said so far. */
    fun finish() {
        recognizer?.stopListening()
    }

    /** Stops listening and forgets what was said. */
    fun cancel() = close()

    private fun close() {
        val closing = recognizer ?: return
        recognizer = null
        closing.destroy()
        onState(VoiceState.Idle)
    }

    private fun show() = onState(VoiceState.Listening(level, heard))

    private inner class Listener : RecognitionListener {
        override fun onReadyForSpeech(params: Bundle?) = show()

        override fun onRmsChanged(rmsdB: Float) {
            // Roughly -2 for silence to 10 for loud speech.
            level = ((rmsdB + 2) / 12).coerceIn(0f, 1f)
            show()
        }

        override fun onPartialResults(partialResults: Bundle?) {
            heard = partialResults.bestText().ifEmpty { heard }
            show()
        }

        override fun onResults(results: Bundle?) {
            val text = results.bestText().ifEmpty { heard }
            close()
            if (text.isEmpty()) onProblem(DictationProblem.NothingHeard) else onText(text)
        }

        override fun onError(error: Int) {
            // Some phones report "no match" at the end even though they showed text all along.
            val text = heard
            close()
            if (text.isNotEmpty()) return onText(text)
            onProblem(
                when (error) {
                    SpeechRecognizer.ERROR_NO_MATCH, SpeechRecognizer.ERROR_SPEECH_TIMEOUT -> DictationProblem.NothingHeard
                    SpeechRecognizer.ERROR_NETWORK, SpeechRecognizer.ERROR_NETWORK_TIMEOUT -> DictationProblem.NoConnection
                    else -> DictationProblem.Failed
                },
            )
        }

        override fun onBeginningOfSpeech() = Unit
        override fun onBufferReceived(buffer: ByteArray?) = Unit
        override fun onEndOfSpeech() = Unit
        override fun onEvent(eventType: Int, params: Bundle?) = Unit
    }

    private fun Bundle?.bestText() =
        this?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)?.firstOrNull()?.trim().orEmpty()
}
