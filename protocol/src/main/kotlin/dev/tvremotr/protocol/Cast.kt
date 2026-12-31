package dev.tvremotr.protocol

import java.io.Closeable
import javax.net.ssl.SSLSocket

/**
 * What a phone sends to show its screen on the TV. It uses a connection of its own, so that key
 * presses never have to queue behind video.
 */
sealed interface CastMessage {
    /** Video in this size follows, starting with its configuration. Sent again when the phone is turned. */
    data class VideoSize(val width: Int, val height: Int) : CastMessage

    /** A piece of H.264 or AAC. [isConfig] marks the decoder's configuration. */
    class Media(val isVideo: Boolean, val isConfig: Boolean, val timeUs: Long, val data: ByteArray) : CastMessage

    companion object {
        internal fun parse(message: ProtoMessage): CastMessage? {
            message.message(VIDEO_SIZE)?.let { return VideoSize(it.int(1), it.int(2)) }
            val isVideo = message.has(VIDEO)
            val media = message.message(if (isVideo) VIDEO else SOUND) ?: return null
            return Media(isVideo, media.bool(1), media.long(2), media.bytes(3) ?: return null)
        }

        internal const val VIDEO_SIZE = 1010
        internal const val VIDEO = 1011
        internal const val SOUND = 1012
    }
}

/** The phone's end of a cast. Sending blocks until the network takes the data. */
class CastLink private constructor(private val socket: SSLSocket) : Closeable {
    fun send(message: CastMessage) = write(
        ProtoWriter().apply {
            when (message) {
                is CastMessage.VideoSize -> message(CastMessage.VIDEO_SIZE) {
                    int(1, message.width)
                    int(2, message.height)
                }
                is CastMessage.Media -> message(if (message.isVideo) CastMessage.VIDEO else CastMessage.SOUND) {
                    int(1, if (message.isConfig) 1 else 0)
                    long(2, message.timeUs)
                    bytes(3, message.data)
                }
            }
        }.toByteArray(),
    )

    /** The TV hangs up on silent connections, and a screen where nothing moves sends no video. */
    fun keepAlive() = write(PhoneMessage.pong(0))

    override fun close() {
        runCatching { socket.close() }
    }

    @Synchronized
    private fun write(message: ByteArray) = socket.outputStream.run {
        write(frame(message))
        flush()
    }

    companion object {
        /** Whatever waits in this buffer is delay the viewer sees. */
        private const val SEND_BUFFER = 128 * 1024

        fun open(opener: TvSocketOpener, host: String, port: Int, knownFingerprint: String?): CastLink {
            val socket = opener.open(host, port, readTimeoutMs = 0)
            if (knownFingerprint != null && socket.tvCertificate.keyFingerprint() != knownFingerprint) {
                socket.close()
                throw TvIdentityChangedException()
            }
            runCatching { socket.sendBufferSize = SEND_BUFFER }
            return CastLink(socket)
        }
    }
}
