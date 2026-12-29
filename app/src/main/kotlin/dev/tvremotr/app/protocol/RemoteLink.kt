package dev.tvremotr.app.protocol

import java.io.IOException
import java.net.SocketTimeoutException
import javax.net.ssl.SSLException
import javax.net.ssl.SSLSocket
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** The TV doesn't know this phone (any more), so it has to be paired. */
class NotPairedException(cause: Throwable) : IOException("Pairing needed", cause)

/** The TV dropped the connection before saying anything, usually because it rejected this phone. */
class TvHungUpException(cause: Throwable) : IOException("The TV hung up", cause)

/** Something else is answering at the TV's address, or the TV was reset. */
class TvIdentityChangedException : IOException("The TV's identity has changed")

/**
 * A live connection to the remote port. [run] handles the protocol housekeeping (feature
 * negotiation, pings) and hands every message to its callback.
 */
class RemoteLink private constructor(private val socket: SSLSocket) {
    private val outbox = Channel<ByteArray>(Channel.UNLIMITED)

    val tvFingerprint: String = socket.tvCertificate.keyFingerprint()

    /** Features both sides support. Meaningful once the TV has sent its configuration. */
    @Volatile
    var features: Int = Feature.ALL
        private set

    /** Queues [message] for sending. Never blocks. */
    fun send(message: ByteArray) {
        outbox.trySend(message)
    }

    /** Pumps messages until the connection ends, which always surfaces as an exception. */
    suspend fun run(onMessage: (TvMessage) -> Unit): Nothing = coroutineScope {
        // A blocking read ignores cancellation; closing the socket is what unblocks it.
        launch(Dispatchers.IO) {
            try {
                awaitCancellation()
            } finally {
                close()
            }
        }
        launch(Dispatchers.IO) {
            val out = socket.outputStream
            for (message in outbox) {
                out.write(frame(message))
                out.flush()
            }
        }
        withContext(Dispatchers.IO) { readLoop(onMessage) }
    }

    fun close() {
        runCatching { socket.close() }
    }

    private fun readLoop(onMessage: (TvMessage) -> Unit): Nothing {
        val input = socket.inputStream
        var heardFromTv = false
        while (true) {
            val data = try {
                input.readFrame()
            } catch (e: SSLException) {
                // With TLS 1.3 the TV's rejection of our certificate only shows up on first read.
                throw if (heardFromTv) e else NotPairedException(e)
            } catch (e: SocketTimeoutException) {
                throw e
            } catch (e: IOException) {
                throw if (heardFromTv) e else TvHungUpException(e)
            }
            heardFromTv = true
            val message = TvMessage.parse(data)
            when (message) {
                is TvMessage.Configure -> {
                    features = Feature.ALL and message.features
                    send(PhoneMessage.configure(features))
                }
                TvMessage.SetActive -> send(PhoneMessage.setActive(features))
                is TvMessage.Ping -> send(PhoneMessage.pong(message.value))
                else -> Unit
            }
            onMessage(message)
        }
    }

    companion object {
        /** The TV pings every 5 seconds, so three missed pings mean the link is dead. */
        private const val READ_TIMEOUT_MS = 16_000

        /** Connects, checking the TV against [knownFingerprint] when there is one. */
        suspend fun open(
            opener: TvSocketOpener,
            host: String,
            knownFingerprint: String?,
            port: Int = REMOTE_PORT,
        ): RemoteLink = withContext(Dispatchers.IO) {
            val socket = try {
                opener.open(host, port, READ_TIMEOUT_MS)
            } catch (e: SSLException) {
                throw NotPairedException(e)
            }
            val link = RemoteLink(socket)
            if (knownFingerprint != null && knownFingerprint != link.tvFingerprint) {
                link.close()
                throw TvIdentityChangedException()
            }
            // Connecting can't be interrupted, so catch a cancellation that arrived meanwhile.
            if (!isActive) link.close()
            link
        }
    }
}
