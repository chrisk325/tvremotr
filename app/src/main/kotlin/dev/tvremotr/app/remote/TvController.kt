package dev.tvremotr.app.remote

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.Uri
import android.os.SystemClock
import dev.tvremotr.app.data.DiscoveredTv
import dev.tvremotr.app.data.MediaSink
import dev.tvremotr.app.data.SavedTv
import dev.tvremotr.app.data.TvStore
import dev.tvremotr.app.data.TypingMode
import dev.tvremotr.protocol.CaptureAction
import dev.tvremotr.protocol.CaptureState
import dev.tvremotr.protocol.Feature
import dev.tvremotr.protocol.KeyDirection
import dev.tvremotr.protocol.MediaCommand
import dev.tvremotr.protocol.MediaKind
import dev.tvremotr.protocol.NotPairedException
import dev.tvremotr.protocol.PhoneMessage
import dev.tvremotr.protocol.RemoteLink
import dev.tvremotr.protocol.TvApp
import dev.tvremotr.protocol.TvHungUpException
import dev.tvremotr.protocol.TvIdentityChangedException
import dev.tvremotr.protocol.TvKey
import dev.tvremotr.protocol.TvMessage
import dev.tvremotr.protocol.TvSocketOpener
import dev.tvremotr.protocol.TvTextField
import java.io.IOException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.channels.BufferOverflow
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull

enum class LinkStatus {
    Disconnected,
    Connecting,
    Connected,

    /** Couldn't reach the TV; still retrying. */
    Unreachable,

    /** The TV has forgotten this phone. */
    NeedsPairing,

    /** The TV answered with a different key than the one it was paired with. */
    IdentityChanged,
}

data class TvVolume(val level: Int, val max: Int, val muted: Boolean)

data class RemoteState(
    val tv: SavedTv? = null,
    val status: LinkStatus = LinkStatus.Disconnected,
    val isOn: Boolean = true,
    val volume: TvVolume? = null,
    val currentApp: String? = null,
    val textField: TvTextField? = null,
    val voiceSupported: Boolean = false,
    /** Whether the TV can say which apps it has, and its answer once it was asked. */
    val canListApps: Boolean = false,
    val installedApps: List<TvApp>? = null,
    val canCapture: Boolean = false,
    val nowPlaying: NowPlaying? = null,
    /** Whether the TV can show this phone's screen. */
    val canCast: Boolean = false,
    val capture: CaptureProgress = CaptureProgress(),
)

/** What's playing on the TV. */
data class NowPlaying(
    val media: TvMessage.NowPlaying,
    /** When [media] was true, in elapsed realtime. */
    val asOf: Long,
    val artwork: Bitmap? = null,
) {
    /** How far along it is at [now], given that it kept playing since the TV's last word. */
    fun positionAt(now: Long): Long {
        val moved = if (media.isPlaying) now - asOf else 0
        return (media.positionMs + moved).coerceIn(0, maxOf(media.durationMs, 0))
    }
}

data class CaptureProgress(
    val state: CaptureState = CaptureState.Idle,
    /** When the recording started, in elapsed realtime. */
    val since: Long = 0,
    /** How much of a file has arrived, from 0 to 1, while one is being received. */
    val received: Float? = null,
)

sealed interface CaptureEvent {
    data class Saved(val kind: MediaKind, val uri: Uri) : CaptureEvent
    data object NotSaved : CaptureEvent
    data object Denied : CaptureEvent
    data object Failed : CaptureEvent
}

sealed interface VoiceState {
    data object Idle : VoiceState
    data object Starting : VoiceState
    /** [text] is what was understood so far, when the phone does the listening. */
    data class Listening(val level: Float, val text: String = "") : VoiceState
}

enum class VoiceProblem {
    /** The TV doesn't take audio from phones; its own search screen will have opened instead. */
    TvUnsupported,
    Microphone,
}

/**
 * Keeps the connection to the active TV alive and turns button presses into messages.
 * Everything here runs on [scope]'s (main) dispatcher.
 */
class TvController(
    private val scope: CoroutineScope,
    private val store: TvStore,
    private val opener: TvSocketOpener,
    private val openMedia: (MediaKind) -> MediaSink,
    private val discover: () -> Flow<List<DiscoveredTv>>,
) : KeySender {
    private val _state = MutableStateFlow(RemoteState())
    val state: StateFlow<RemoteState> = _state.asStateFlow()

    private val _voice = MutableStateFlow<VoiceState>(VoiceState.Idle)
    val voice: StateFlow<VoiceState> = _voice.asStateFlow()

    /** Fires when the TV wants a keyboard for the field that was just focused. */
    private val _keyboardRequests =
        MutableSharedFlow<Unit>(extraBufferCapacity = 1, onBufferOverflow = BufferOverflow.DROP_OLDEST)
    val keyboardRequests: SharedFlow<Unit> = _keyboardRequests.asSharedFlow()

    private val _captureEvents = MutableSharedFlow<CaptureEvent>(extraBufferCapacity = 4)
    val captureEvents: SharedFlow<CaptureEvent> = _captureEvents.asSharedFlow()

    private var connection: Job? = null

    /** The link being served. Messages from any other link are leftovers and get ignored. */
    private var currentLink: RemoteLink? = null

    /** [currentLink] once the TV is ready for commands. */
    private var link: RemoteLink? = null
    private var failures = 0
    private var hangUps = 0
    private val retryNow = Channel<Unit>(Channel.CONFLATED)

    private var imeCounter = 0
    private var fieldCounter = 0

    private var voiceJob: Job? = null
    private var recording: Job? = null
    private var voiceReady: CompletableDeferred<Int>? = null

    /** Makes [tv] the active TV without connecting yet; quick settings can start the app unseen. */
    fun restore(tv: SavedTv) {
        _state.value = RemoteState(tv = tv)
    }

    /** Makes [tv] the active TV and connects to it. */
    fun select(tv: SavedTv) {
        disconnect()
        store.lastTvId = tv.id
        _state.value = RemoteState(tv = tv)
        connect()
    }

    /** Connects to the active TV unless that's already happening. */
    fun connect() {
        val tv = _state.value.tv ?: return
        if (connection?.isActive == true) {
            retryNow.trySend(Unit)
            return
        }
        failures = 0
        hangUps = 0
        connection = scope.launch { stayConnected(tv.id) }
    }

    fun disconnect() {
        connection?.cancel()
        connection = null
        currentLink = null
        link = null
        stopVoice()
        _state.update { it.copy(status = LinkStatus.Disconnected, textField = null, capture = CaptureProgress(), nowPlaying = null) }
    }

    /** Drops the active TV, e.g. after it was removed. */
    fun clear() {
        disconnect()
        _state.value = RemoteState()
    }

    /** Picks up changes to the active TV's saved details, such as its name. */
    fun refreshTv() = _state.update { state ->
        state.copy(tv = store.tvs.value.firstOrNull { it.id == state.tv?.id } ?: state.tv)
    }

    override fun press(key: TvKey) = send(PhoneMessage.key(key, KeyDirection.Press))
    override fun holdStart(key: TvKey) = send(PhoneMessage.key(key, KeyDirection.HoldStart))
    override fun holdEnd(key: TvKey) = send(PhoneMessage.key(key, KeyDirection.HoldEnd))
    fun media(command: MediaCommand, positionMs: Long = 0) {
        send(PhoneMessage.media(command, positionMs))
        val playing = _state.value.nowPlaying ?: return
        if (command != MediaCommand.Seek) return
        // Stay where the finger let go until the TV confirms, rather than jumping back.
        val moved = playing.copy(media = playing.media.copy(positionMs = positionMs), asOf = SystemClock.elapsedRealtime())
        _state.update { it.copy(nowPlaying = moved) }
    }

    /** Takes screenshots and controls recordings; results arrive in [captureEvents]. */
    fun capture(action: CaptureAction) {
        if (action == CaptureAction.FetchRecording) {
            _state.update { it.copy(capture = it.capture.copy(received = 0f)) }
        }
        send(PhoneMessage.capture(action))
    }

    /** Asks for the TV's apps, which arrive in [RemoteState.installedApps]. */
    fun requestApps() {
        if (_state.value.canListApps) send(PhoneMessage.requestApps())
    }

    fun launch(link: String) = send(PhoneMessage.launch(link))

    /** Brings the TV's focused field from [old] to [new]. */
    fun type(old: String, new: String) {
        val edit = textEdit(old, new)
        repeat(edit.deletions) { press(TvKey.Delete) }
        if (edit.insertion.isEmpty()) return
        val imeSupported = (link?.features ?: 0) and Feature.IME != 0
        if (imeSupported && store.settings.value.typingMode == TypingMode.Text) {
            send(PhoneMessage.insertText(edit.insertion, imeCounter, fieldCounter))
        } else {
            edit.insertion.forEach { char -> TvKey.forChar(char)?.let(::press) }
        }
    }

    /**
     * Streams the microphone to the TV's assistant until [finishVoice]. The caller must hold the
     * microphone permission.
     */
    fun startVoice(onProblem: (VoiceProblem) -> Unit) {
        val link = link ?: return connect()
        if (voiceJob?.isActive == true) return
        voiceJob = scope.launch {
            _voice.value = VoiceState.Starting
            try {
                val ready = CompletableDeferred<Int>().also { voiceReady = it }
                press(TvKey.Search)
                val session = withTimeoutOrNull(VOICE_START_TIMEOUT_MS) { ready.await() }
                if (session == null) {
                    onProblem(VoiceProblem.TvUnsupported)
                    return@launch
                }
                link.send(PhoneMessage.voiceBegin(session))
                try {
                    coroutineScope {
                        val recorder = launch {
                            VoiceRecorder.record(
                                onChunk = { link.send(PhoneMessage.voicePayload(session, it)) },
                                onLevel = { _voice.value = VoiceState.Listening(it) },
                            )
                        }
                        recording = recorder
                        withTimeoutOrNull(VOICE_MAX_MS) { recorder.join() }
                        recorder.cancel()
                    }
                } finally {
                    link.send(PhoneMessage.voiceEnd(session))
                }
            } catch (e: IOException) {
                onProblem(VoiceProblem.Microphone)
            } finally {
                voiceReady = null
                recording = null
                _voice.value = VoiceState.Idle
            }
        }
    }

    /** Ends the recording and lets the TV process what was said. */
    fun finishVoice() {
        recording?.cancel() ?: stopVoice()
    }

    private fun stopVoice() {
        voiceJob?.cancel()
    }

    private fun send(message: ByteArray) {
        val link = link
        if (link != null) link.send(message) else connect()
    }

    private suspend fun stayConnected(tvId: String) {
        while (true) {
            val tv = store.tvs.value.firstOrNull { it.id == tvId } ?: return
            _state.update { it.copy(tv = tv, status = statusWhileConnecting()) }
            try {
                val opened = RemoteLink.open(opener, tv.host, tv.fingerprint, tv.port)
                currentLink = opened
                imeCounter = 0
                fieldCounter = 0
                val media = IncomingMedia(
                    openMedia,
                    onProgress = { scope.launch { ifCurrent(opened) { onMediaProgress(it) } } },
                    onDone = { kind, uri -> scope.launch { ifCurrent(opened) { onMediaDone(opened, kind, uri) } } },
                )
                try {
                    opened.run { message ->
                        if (!media.handle(message)) scope.launch { ifCurrent(opened) { onMessage(opened, tvId, message) } }
                    }
                } finally {
                    media.abort()
                    opened.close()
                    if (currentLink === opened) {
                        currentLink = null
                        link = null
                        stopVoice()
                    }
                }
            } catch (e: IOException) {
                // Cancelling closes the socket, which fails the read. That isn't news about the TV.
                currentCoroutineContext().ensureActive()
                when (e) {
                    is NotPairedException -> return stop(LinkStatus.NeedsPairing)
                    is TvIdentityChangedException -> return stop(LinkStatus.IdentityChanged)
                    // Once can be a TV that's still starting up. Every time means it doesn't want us.
                    is TvHungUpException -> if (++hangUps >= MAX_HANG_UPS) return stop(LinkStatus.NeedsPairing)
                }
                failures++
                _state.update { it.copy(status = statusWhileConnecting(), textField = null, capture = CaptureProgress(), nowPlaying = null) }
                waitBeforeRetry(tv)
            }
        }
    }

    /** Gives up until the user does something about it. */
    private fun stop(reason: LinkStatus) = _state.update { it.copy(status = reason, textField = null) }

    /** Stays on "unreachable" while retrying, instead of flickering between the two. */
    private fun statusWhileConnecting() = if (failures < 2) LinkStatus.Connecting else LinkStatus.Unreachable

    /** Waits with increasing delays, cutting it short if the TV shows up at another address. */
    private suspend fun waitBeforeRetry(tv: SavedTv) {
        val delayMs = (RETRY_BASE_MS shl minOf(failures - 1, 5)).coerceAtMost(RETRY_MAX_MS)
        coroutineScope {
            val search = launch {
                discover().collect { found ->
                    val moved = found.firstOrNull { it.id == tv.id && it.host != tv.host } ?: return@collect
                    store.updateTv(tv.id) { it.copy(host = moved.host) }
                    retryNow.trySend(Unit)
                }
            }
            withTimeoutOrNull(delayMs) { retryNow.receive() }
            search.cancel()
        }
    }

    private inline fun ifCurrent(from: RemoteLink, block: () -> Unit) {
        if (currentLink === from) block()
    }

    private fun onMediaProgress(received: Float) =
        _state.update { it.copy(capture = it.capture.copy(received = received)) }

    private fun onMediaDone(from: RemoteLink, kind: MediaKind, uri: Uri?) {
        _state.update { it.copy(capture = it.capture.copy(received = null)) }
        // Only now may the TV delete its copy.
        if (uri != null && kind == MediaKind.Video) from.send(PhoneMessage.capture(CaptureAction.ConfirmRecording))
        _captureEvents.tryEmit(if (uri != null) CaptureEvent.Saved(kind, uri) else CaptureEvent.NotSaved)
    }

    private fun onCaptureStatus(from: RemoteLink, message: TvMessage.Capture) {
        when (message.state) {
            CaptureState.Denied -> _captureEvents.tryEmit(CaptureEvent.Denied)
            CaptureState.Failed -> _captureEvents.tryEmit(CaptureEvent.Failed)
            CaptureState.Ready -> {
                val alreadyFetching = _state.value.capture.run { state == CaptureState.Ready && received != null }
                if (alreadyFetching) return
                from.send(PhoneMessage.capture(CaptureAction.FetchRecording))
                _state.update { it.copy(capture = CaptureProgress(CaptureState.Ready, received = 0f)) }
            }
            else -> {
                val since = SystemClock.elapsedRealtime() - message.seconds * 1_000L
                _state.update { it.copy(capture = it.capture.copy(state = message.state, since = since)) }
            }
        }
    }

    private fun onMessage(from: RemoteLink, tvId: String, message: TvMessage) {
        when (message) {
            is TvMessage.Started -> {
                link = from
                failures = 0
                hangUps = 0
                store.updateTv(tvId) { it.copy(fingerprint = from.tvFingerprint) }
                _state.update {
                    it.copy(
                        tv = store.tvs.value.firstOrNull { tv -> tv.id == tvId } ?: it.tv,
                        status = LinkStatus.Connected,
                        isOn = message.isOn,
                        voiceSupported = from.features and Feature.VOICE != 0,
                        canCapture = from.features and Feature.SCREEN_CAPTURE != 0,
                        canCast = from.features and Feature.CAST != 0,
                        canListApps = from.features and Feature.APP_LIST != 0,
                    )
                }
            }
            is TvMessage.Volume -> _state.update {
                it.copy(volume = TvVolume(message.level, message.max, message.muted))
            }
            is TvMessage.NowPlaying -> _state.update {
                it.copy(nowPlaying = NowPlaying(message, SystemClock.elapsedRealtime(), it.nowPlaying?.artwork))
            }
            is TvMessage.NothingPlaying -> _state.update { it.copy(nowPlaying = null) }
            is TvMessage.Artwork -> scope.launch {
                val image = withContext(Dispatchers.Default) {
                    BitmapFactory.decodeByteArray(message.image, 0, message.image.size)
                }
                ifCurrent(from) { _state.update { it.copy(nowPlaying = it.nowPlaying?.copy(artwork = image)) } }
            }
            is TvMessage.Capture -> onCaptureStatus(from, message)
            is TvMessage.AppList -> _state.update { it.copy(installedApps = message.apps) }
            is TvMessage.AppFocus -> {
                store.noteAppSeen(message.packageName)
                imeCounter = message.imeCounter
                fieldCounter = message.field?.counter ?: 0
                _state.update {
                    it.copy(currentApp = message.packageName.ifEmpty { it.currentApp }, textField = message.field)
                }
            }
            is TvMessage.ShowKeyboard -> {
                message.field?.let { fieldCounter = it.counter }
                _state.update { it.copy(textField = message.field ?: it.textField) }
                _keyboardRequests.tryEmit(Unit)
            }
            is TvMessage.ImeCounters -> {
                if (imeCounter == 0) imeCounter = message.imeCounter
                if (fieldCounter == 0) fieldCounter = message.fieldCounter
            }
            is TvMessage.VoiceBegin -> voiceReady?.complete(message.sessionId)
            is TvMessage.VoiceEnd -> finishVoice()
            else -> Unit
        }
    }

    private companion object {
        const val MAX_HANG_UPS = 3
        const val RETRY_BASE_MS = 500L
        const val RETRY_MAX_MS = 8_000L
        const val VOICE_START_TIMEOUT_MS = 2_000L
        const val VOICE_MAX_MS = 15_000L
    }
}
