package dev.tvremotr.protocol

import java.io.Closeable
import java.io.IOException
import java.io.InputStream
import java.security.MessageDigest
import java.security.SecureRandom
import java.security.cert.CertificateException
import java.security.cert.X509Certificate
import java.util.concurrent.CopyOnWriteArraySet
import java.util.concurrent.RejectedExecutionException
import java.util.concurrent.ScheduledThreadPoolExecutor
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicReference
import javax.net.ssl.SSLContext
import javax.net.ssl.SSLServerSocket
import javax.net.ssl.SSLSocket
import javax.net.ssl.X509TrustManager
import kotlin.concurrent.thread

/** One connected phone. */
interface PhoneChannel {
    /** Queues [message]. Never blocks. */
    fun send(message: ByteArray)

    /** Sends [message] and waits until it's on its way, so large files don't pile up in memory. */
    fun sendAndWait(message: ByteArray)

    fun hangUp()
}

/**
 * Sends a file in pieces small enough to let other messages through in between. Blocks, also while
 * another file is on its way to the same phone, because their pieces can't be told apart.
 */
fun PhoneChannel.sendMedia(kind: MediaKind, size: Int, content: InputStream) = synchronized(this) {
    sendAndWait(TvReply.mediaStart(kind, size))
    val buffer = ByteArray(MEDIA_CHUNK_SIZE)
    while (true) {
        val count = content.read(buffer)
        if (count < 0) break
        if (count > 0) sendAndWait(TvReply.mediaChunk(buffer.copyOf(count)))
    }
    sendAndWait(TvReply.mediaEnd())
}

private const val MEDIA_CHUNK_SIZE = 128 * 1024

/** The device a [TvServer] controls. Called from background threads. */
interface TvBackend {
    val features: Int
    val model: String
    val vendor: String

    fun isPaired(phone: X509Certificate): Boolean

    /** A phone wants to pair: show [code] until [onPairingEnded]. */
    fun onPairingStarted(code: String, phoneName: String)

    /** [phone] is set if it proved to know the code and must be remembered. */
    fun onPairingEnded(phone: X509Certificate?)

    /** Messages describing the current state, sent to each phone as it connects. */
    fun currentState(): List<ByteArray>

    /** Everything that can be launched. May take a while. */
    fun installedApps(): List<TvApp>

    fun onKey(code: Int, direction: KeyDirection)
    fun onText(text: String)
    fun onLaunch(link: String)
    fun onCapture(action: CaptureAction, phone: PhoneChannel)

    fun onMediaCommand(command: MediaCommand, positionMs: Long)

    /** Part of a phone's screen being shown here. Blocking slows the phone down, as it should. */
    fun onCast(message: CastMessage, phone: PhoneChannel)
    fun onPhoneLeft(phone: PhoneChannel)
}

/** The TV's side of the protocol, for devices that lack Google's own remote service. */
class TvServer(
    private val identity: Identity,
    private val backend: TvBackend,
    private val pairingPort: Int = PAIRING_PORT,
    private val remotePort: Int = REMOTE_PORT,
) : Closeable {
    private val servers = mutableListOf<SSLServerSocket>()
    private val phones = CopyOnWriteArraySet<Phone>()
    private val currentPairing = AtomicReference<SSLSocket>()

    val localPairingPort get() = servers[0].localPort
    val localRemotePort get() = servers[1].localPort

    /** Starts listening. Throws when the ports are taken, e.g. by Google's remote service. */
    @Synchronized
    fun start() {
        try {
            listen(pairingPort, accept = { true }, ::pair)
            listen(remotePort, accept = backend::isPaired, ::serve)
        } catch (e: IOException) {
            close()
            throw e
        }
    }

    /** Sends [message] to every connected phone. Never blocks. */
    fun broadcast(message: ByteArray) = phones.forEach { it.send(message) }

    /** Hangs up on everyone, e.g. after their pairing was revoked. */
    fun disconnectPhones() = phones.forEach { it.close() }

    @Synchronized
    override fun close() {
        servers.forEach { runCatching { it.close() } }
        servers.clear()
        currentPairing.getAndSet(null)?.let { runCatching { it.close() } }
        disconnectPhones()
    }

    private fun listen(port: Int, accept: (X509Certificate) -> Boolean, handle: (SSLSocket) -> Unit) {
        val context = SSLContext.getInstance("TLS")
        context.init(arrayOf(IdentityKeyManager(identity)), arrayOf(PhoneTrust(accept)), null)
        val server = context.serverSocketFactory.createServerSocket(port) as SSLServerSocket
        servers += server
        server.needClientAuth = true
        thread(isDaemon = true, name = "remote-$port") {
            while (true) {
                val socket = try {
                    server.accept() as SSLSocket
                } catch (_: IOException) {
                    if (server.isClosed) break else continue
                }
                thread(isDaemon = true) {
                    try {
                        socket.tcpNoDelay = true
                        socket.soTimeout = HANDSHAKE_TIMEOUT_MS
                        socket.startHandshake()
                        handle(socket)
                    } catch (_: IOException) {
                        // The phone left, misbehaved or isn't paired; all of those just end the connection.
                    } finally {
                        runCatching { socket.close() }
                    }
                }
            }
        }
    }

    private fun pair(socket: SSLSocket) {
        // The newest attempt wins, so a phone that vanished can't block the next one.
        currentPairing.getAndSet(socket)?.let { runCatching { it.close() } }
        val phone = socket.phoneCertificate
        val request = socket.receive().message(10) ?: throw IOException("Expected a pairing request")
        socket.send(PairingMessage.requestAck())
        if (!socket.receive().has(20)) throw IOException("Expected options")
        socket.send(PairingMessage.tvOptions())
        if (!socket.receive().has(30)) throw IOException("Expected a configuration")

        val nonce = ByteArray(2).also { SecureRandom().nextBytes(it) }
        val secret = pairingHash(phone, identity.certificate, nonce)
        val code = (byteArrayOf(secret[0]) + nonce).joinToString("") { "%02X".format(it) }
        var paired: X509Certificate? = null
        backend.onPairingStarted(code, request.string(2))
        try {
            socket.send(PairingMessage.configurationAck())
            socket.soTimeout = CODE_ENTRY_TIMEOUT_MS
            val answer = socket.receive().message(40)?.bytes(1)
            // One guess per code: a wrong answer ends the session and the next one gets a new code.
            if (answer != null && MessageDigest.isEqual(answer, secret)) {
                paired = phone
            } else {
                socket.send(PairingMessage.badSecret())
            }
        } finally {
            // A superseded attempt must not take the newer attempt's code off the screen.
            if (currentPairing.compareAndSet(socket, null) || paired != null) backend.onPairingEnded(paired)
        }
        if (paired != null) socket.send(PairingMessage.secretAck(secret))
    }

    private fun serve(socket: SSLSocket) {
        val phone = Phone(socket)
        socket.soTimeout = IDLE_TIMEOUT_MS
        try {
            phone.send(TvReply.configure(backend.features, backend.model, backend.vendor))
            while (true) handle(phone, socket.receive())
        } finally {
            phones -= phone
            phone.close()
            backend.onPhoneLeft(phone)
        }
    }

    private fun handle(phone: Phone, message: ProtoMessage) {
        if (message.has(1)) phone.send(TvReply.setActive())
        if (message.has(2)) {
            phones += phone
            phone.send(TvReply.started(isOn = true))
            backend.currentState().forEach(phone::send)
            phone.startPinging()
        }
        CastMessage.parse(message)?.let {
            backend.onCast(it, phone)
            return
        }
        // Collecting names can be slow, and must not hold up key presses.
        if (message.has(APP_LIST_REQUEST)) {
            thread(isDaemon = true) { phone.send(TvReply.appList(backend.installedApps())) }
        }
        message.message(10)?.let { key ->
            val direction = KeyDirection.entries.firstOrNull { it.wire == key.int(2) } ?: KeyDirection.Press
            backend.onKey(key.int(1), direction)
        }
        message.message(21)?.message(3)?.message(2)?.string(3)?.let { if (it.isNotEmpty()) backend.onText(it) }
        message.message(MEDIA_COMMAND)?.let { request ->
            MediaCommand.entries.firstOrNull { it.wire == request.int(1) }?.let { backend.onMediaCommand(it, request.long(2)) }
        }
        message.message(CAPTURE_REQUEST)?.let { request ->
            CaptureAction.entries.firstOrNull { it.wire == request.int(1) }?.let { backend.onCapture(it, phone) }
        }
        message.message(90)?.string(1)?.let { if (it.isNotEmpty()) backend.onLaunch(it) }
    }

    /** Writes happen on the phone's own thread, so a stalled phone can't hold anyone else up. */
    private class Phone(private val socket: SSLSocket) : PhoneChannel, Closeable {
        private val writer = ScheduledThreadPoolExecutor(1) { Thread(it, "remote-writer").apply { isDaemon = true } }
        private var pings = 0

        override fun send(message: ByteArray) {
            try {
                writer.execute { write(message) }
            } catch (_: RejectedExecutionException) {
                // Already closed.
            }
        }

        override fun sendAndWait(message: ByteArray) {
            try {
                // The limit also covers tasks that closing the connection threw away.
                writer.submit { socket.send(message) }.get(STALLED_MS, TimeUnit.MILLISECONDS)
            } catch (e: Exception) {
                runCatching { socket.close() }
                throw IOException("The phone went away", e)
            }
        }

        override fun hangUp() = close()

        fun startPinging() {
            writer.scheduleWithFixedDelay({ write(TvReply.ping(++pings)) }, PING_MS, PING_MS, TimeUnit.MILLISECONDS)
        }

        private fun write(message: ByteArray) {
            // Closing the socket ends the read loop, which cleans everything up.
            runCatching { socket.send(message) }.onFailure { runCatching { socket.close() } }
        }

        override fun close() {
            writer.shutdownNow()
            // Closing writes to the network, which Android forbids on the main thread.
            thread(isDaemon = true) { runCatching { socket.close() } }
        }
    }

    private class PhoneTrust(private val accept: (X509Certificate) -> Boolean) : X509TrustManager {
        override fun checkClientTrusted(chain: Array<out X509Certificate>?, authType: String?) {
            if (chain.isNullOrEmpty() || !accept(chain[0])) throw CertificateException("Unknown phone")
        }

        override fun checkServerTrusted(chain: Array<out X509Certificate>?, authType: String?) =
            throw CertificateException("Not a client")

        override fun getAcceptedIssuers(): Array<X509Certificate> = emptyArray()
    }

    private companion object {
        const val HANDSHAKE_TIMEOUT_MS = 10_000
        const val CODE_ENTRY_TIMEOUT_MS = 120_000
        const val PING_MS = 5_000L
        const val STALLED_MS = 30_000L

        /** Phones answer every ping, so three missed ones mean the phone is gone. */
        const val IDLE_TIMEOUT_MS = 16_000
    }
}

private val SSLSocket.phoneCertificate get() = session.peerCertificates.first() as X509Certificate

private fun SSLSocket.receive() = ProtoMessage.parse(inputStream.readFrame())

private fun SSLSocket.send(message: ByteArray) = outputStream.run {
    write(frame(message))
    flush()
}
