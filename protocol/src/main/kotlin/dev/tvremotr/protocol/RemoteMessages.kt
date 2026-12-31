package dev.tvremotr.protocol

/** Capability bits exchanged in the configure message. */
object Feature {
    const val PING = 1 shl 0
    const val KEY = 1 shl 1
    const val IME = 1 shl 2
    const val VOICE = 1 shl 3
    const val POWER = 1 shl 5
    const val VOLUME = 1 shl 6
    const val APP_LINK = 1 shl 9

    /** Our own addition, only offered by the receiver app: the TV can list its installed apps. */
    const val APP_LIST = 1 shl 20

    /** Also ours: the TV can send screenshots and recordings of its screen. */
    const val SCREEN_CAPTURE = 1 shl 21

    /** Ours as well: the TV can show the phone's screen. */
    const val CAST = 1 shl 22

    /** And this: the TV says what it's playing. */
    const val NOW_PLAYING = 1 shl 23
    const val ALL = PING or KEY or IME or VOICE or POWER or VOLUME or APP_LINK or APP_LIST or
        SCREEN_CAPTURE or CAST or NOW_PLAYING
}

enum class KeyDirection(val wire: Int) { HoldStart(1), HoldEnd(2), Press(3) }

/** The text field currently focused on the TV. */
data class TvTextField(val counter: Int, val value: String, val label: String)

/** An app installed on the TV. */
data class TvApp(val packageName: String, val name: String)

/** Field numbers of our own messages, far away from the ones Google uses. */
internal const val APP_LIST_REQUEST = 1000
internal const val APP_LIST_REPLY = 1001
internal const val CAPTURE_REQUEST = 1002
internal const val CAPTURE_STATUS = 1003
internal const val MEDIA_START = 1004
internal const val MEDIA_CHUNK = 1005
internal const val MEDIA_END = 1006
internal const val NOW_PLAYING = 1007
internal const val ARTWORK = 1008
internal const val MEDIA_COMMAND = 1009

/** What a phone can ask of the TV's screen. */
enum class CaptureAction(val wire: Int) {
    Screenshot(1),
    StartRecording(2),
    StopRecording(3),

    /** Asks for the finished recording. The TV keeps it until [ConfirmRecording]. */
    FetchRecording(4),
    ConfirmRecording(5),
}

enum class CaptureState(val wire: Int) {
    Idle(0),

    /** The TV is showing Android's "allow screen capture?" question. */
    Asking(1),
    Recording(2),

    /** A recording is finished and waits to be fetched. */
    Ready(3),

    /** The last request failed because someone said no on the TV. */
    Denied(4),
    Failed(5),
}

/** What a phone can do with whatever is playing on the TV. */
enum class MediaCommand(val wire: Int) { PlayPause(1), Previous(2), Next(3), Seek(4) }

enum class MediaKind(val wire: Int) { Image(1), Video(2) }

/** Messages the TV sends on the remote port. */
sealed interface TvMessage {
    data class Configure(val features: Int, val model: String, val vendor: String) : TvMessage
    data object SetActive : TvMessage
    data class Ping(val value: Int) : TvMessage
    data class Started(val isOn: Boolean) : TvMessage
    data class Volume(val level: Int, val max: Int, val muted: Boolean) : TvMessage
    data class AppFocus(val packageName: String, val imeCounter: Int, val field: TvTextField?) : TvMessage
    data class ShowKeyboard(val field: TvTextField?) : TvMessage
    data class ImeCounters(val imeCounter: Int, val fieldCounter: Int) : TvMessage
    data class VoiceBegin(val sessionId: Int) : TvMessage
    data class VoiceEnd(val sessionId: Int) : TvMessage
    data class AppList(val apps: List<TvApp>) : TvMessage
    data class Capture(val state: CaptureState, val seconds: Int) : TvMessage
    data class MediaStart(val kind: MediaKind, val size: Int) : TvMessage
    class MediaChunk(val data: ByteArray) : TvMessage
    data object MediaEnd : TvMessage
    /** [durationMs] is 0 when unknown, and so is [positionMs] then. */
    data class NowPlaying(
        val title: String,
        val artist: String,
        val app: String,
        val isPlaying: Boolean,
        val positionMs: Long,
        val durationMs: Long,
        val canSeek: Boolean,
    ) : TvMessage
    data object NothingPlaying : TvMessage

    /** An encoded picture for what's playing; empty when there is none. */
    class Artwork(val image: ByteArray) : TvMessage
    data object Error : TvMessage
    data object Unknown : TvMessage

    companion object {
        fun parse(data: ByteArray): TvMessage {
            val msg = ProtoMessage.parse(data)
            msg.message(1)?.let { cfg ->
                val info = cfg.message(2)
                return Configure(cfg.int(1), info?.string(1).orEmpty(), info?.string(2).orEmpty())
            }
            if (msg.has(2)) return SetActive
            if (msg.has(3)) return Error
            msg.message(8)?.let { return Ping(it.int(1)) }
            msg.message(20)?.let { inject ->
                val app = inject.message(1)
                return AppFocus(app?.string(12).orEmpty(), app?.int(1) ?: 0, inject.message(2)?.toField())
            }
            msg.message(21)?.let { return ImeCounters(it.int(1), it.int(2)) }
            msg.message(22)?.let { return ShowKeyboard(it.message(2)?.toField()) }
            msg.message(30)?.let { return VoiceBegin(it.int(1)) }
            msg.message(32)?.let { return VoiceEnd(it.int(1)) }
            msg.message(40)?.let { return Started(it.bool(1)) }
            msg.message(50)?.let { return Volume(it.int(7), it.int(6), it.bool(8)) }
            msg.message(APP_LIST_REPLY)?.let { list ->
                return AppList(list.messages(1).map { TvApp(it.string(1), it.string(2)) })
            }
            msg.message(NOW_PLAYING)?.let {
                if (it.string(1).isEmpty()) return NothingPlaying
                return NowPlaying(it.string(1), it.string(2), it.string(3), it.bool(4), it.long(5), it.long(6), it.bool(7))
            }
            msg.bytes(ARTWORK)?.let { return Artwork(it) }
            msg.message(CAPTURE_STATUS)?.let { status ->
                val state = CaptureState.entries.firstOrNull { it.wire == status.int(1) } ?: CaptureState.Failed
                return Capture(state, status.int(2))
            }
            msg.message(MEDIA_START)?.let { start ->
                val kind = MediaKind.entries.firstOrNull { it.wire == start.int(1) } ?: return Unknown
                return MediaStart(kind, start.int(2))
            }
            msg.bytes(MEDIA_CHUNK)?.let { return MediaChunk(it) }
            if (msg.has(MEDIA_END)) return MediaEnd
            return Unknown
        }

        private fun ProtoMessage.toField() = TvTextField(int(1), string(2), string(6))
    }
}

/** Messages the phone sends on the remote port. */
object PhoneMessage {
    fun configure(features: Int): ByteArray = build {
        message(1) {
            int(1, features)
            message(2) {
                int(3, 1)
                string(4, "1")
                string(5, "atvremote")
                string(6, "1.0.0")
            }
        }
    }

    fun setActive(features: Int): ByteArray = build { message(2) { int(1, features) } }

    fun pong(value: Int): ByteArray = build { message(9) { int(1, value) } }

    fun key(key: TvKey, direction: KeyDirection): ByteArray = build {
        message(10) {
            int(1, key.code)
            int(2, direction.wire)
        }
    }

    /** Inserts [text] at the cursor of the focused field and leaves the cursor after it. */
    fun insertText(text: String, imeCounter: Int, fieldCounter: Int): ByteArray = build {
        message(21) {
            int(1, imeCounter)
            int(2, fieldCounter)
            message(3) {
                int(1, 1)
                message(2) {
                    int(1, text.length)
                    int(2, text.length)
                    string(3, text)
                }
            }
        }
    }

    fun voiceBegin(sessionId: Int): ByteArray = build { message(30) { int(1, sessionId) } }

    fun voicePayload(sessionId: Int, samples: ByteArray): ByteArray = build {
        message(31) {
            int(1, sessionId)
            bytes(2, samples)
        }
    }

    fun voiceEnd(sessionId: Int): ByteArray = build { message(32) { int(1, sessionId) } }

    fun capture(action: CaptureAction): ByteArray = build { message(CAPTURE_REQUEST) { int(1, action.wire) } }

    fun media(command: MediaCommand, positionMs: Long = 0): ByteArray = build {
        message(MEDIA_COMMAND) {
            int(1, command.wire)
            long(2, positionMs)
        }
    }

    fun requestApps(): ByteArray = build { message(APP_LIST_REQUEST) {} }

    /** Opens a deep link, or an app by package name when [link] has no scheme. */
    fun launch(link: String): ByteArray = build {
        message(90) { string(1, if (':' in link) link else "market://launch?id=$link") }
    }

    private fun build(block: ProtoWriter.() -> Unit) = ProtoWriter().apply(block).toByteArray()
}

/** Messages a TV sends on the remote port; the counterparts of [TvMessage]. */
object TvReply {
    fun configure(features: Int, model: String, vendor: String): ByteArray = build {
        message(1) {
            int(1, features)
            message(2) {
                string(1, model)
                string(2, vendor)
            }
        }
    }

    fun setActive(): ByteArray = build { message(2) {} }
    fun ping(value: Int): ByteArray = build { message(8) { int(1, value) } }
    fun started(isOn: Boolean): ByteArray = build { message(40) { int(1, if (isOn) 1 else 0) } }

    fun volume(level: Int, max: Int, muted: Boolean): ByteArray = build {
        message(50) {
            int(6, max)
            int(7, level)
            int(8, if (muted) 1 else 0)
        }
    }

    /** Null when nothing is playing. */
    fun nowPlaying(playing: TvMessage.NowPlaying?): ByteArray = build {
        message(NOW_PLAYING) {
            if (playing == null) return@message
            string(1, playing.title)
            string(2, playing.artist)
            string(3, playing.app)
            int(4, if (playing.isPlaying) 1 else 0)
            long(5, playing.positionMs)
            long(6, playing.durationMs)
            int(7, if (playing.canSeek) 1 else 0)
        }
    }

    fun artwork(image: ByteArray): ByteArray = build { bytes(ARTWORK, image) }

    fun capture(state: CaptureState, seconds: Int = 0): ByteArray = build {
        message(CAPTURE_STATUS) {
            int(1, state.wire)
            int(2, seconds)
        }
    }

    fun mediaStart(kind: MediaKind, size: Int): ByteArray = build {
        message(MEDIA_START) {
            int(1, kind.wire)
            int(2, size)
        }
    }

    fun mediaChunk(data: ByteArray): ByteArray = build { bytes(MEDIA_CHUNK, data) }
    fun mediaEnd(): ByteArray = build { message(MEDIA_END) {} }

    fun appList(apps: List<TvApp>): ByteArray = build {
        message(APP_LIST_REPLY) {
            for (app in apps) message(1) {
                string(1, app.packageName)
                string(2, app.name)
            }
        }
    }

    fun appFocus(packageName: String): ByteArray = build {
        message(20) { message(1) { int(1, 1); string(12, packageName) } }
    }

    fun showKeyboard(field: TvTextField): ByteArray = build {
        message(22) {
            message(2) {
                int(1, field.counter)
                string(2, field.value)
                string(6, field.label)
            }
        }
    }

    private fun build(block: ProtoWriter.() -> Unit) = ProtoWriter().apply(block).toByteArray()
}
