package dev.tvremotr.app.remote

import dev.tvremotr.app.protocol.PhoneIdentity
import dev.tvremotr.app.protocol.ProtoMessage
import dev.tvremotr.app.protocol.ProtoWriter
import dev.tvremotr.app.protocol.frame
import dev.tvremotr.app.protocol.pairingSecret
import dev.tvremotr.app.protocol.readFrame
import java.io.Closeable
import java.io.IOException
import java.security.KeyStore
import java.security.MessageDigest
import java.security.cert.CertificateException
import java.security.cert.X509Certificate
import java.security.interfaces.RSAPublicKey
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.TimeUnit
import javax.net.ssl.KeyManagerFactory
import javax.net.ssl.SSLContext
import javax.net.ssl.SSLServerSocket
import javax.net.ssl.SSLSocket
import javax.net.ssl.X509TrustManager
import kotlin.concurrent.thread

/** Behaves like the remote service on a TV: pairs phones, then only talks to those it paired. */
class FakeTv(identity: PhoneIdentity = PhoneIdentity.create("tv")) : Closeable {
    private val certificate = identity.certificate
    private val pairedPhones = CopyOnWriteArrayList<X509Certificate>()
    private val connections = CopyOnWriteArrayList<SSLSocket>()

    /** Drops phones right after the handshake, without a reason. */
    @Volatile
    var hangsUp = false

    /** The code on the TV's screen. */
    @Volatile
    var code: String = ""
        private set

    /** Messages received on the remote port, after the initial negotiation. */
    val received = LinkedBlockingQueue<ProtoMessage>()

    private val keyManagers = KeyManagerFactory.getInstance(KeyManagerFactory.getDefaultAlgorithm()).run {
        val store = KeyStore.getInstance("PKCS12").apply {
            load(null, null)
            setKeyEntry("tv", identity.privateKey, charArrayOf(), arrayOf(certificate))
        }
        init(store, charArrayOf())
        keyManagers
    }

    private val pairingServer = listen(trust = { true }, ::pair)
    private val remoteServer = listen(trust = { it in pairedPhones }, ::serve)
    val pairingPort get() = pairingServer.localPort
    val remotePort get() = remoteServer.localPort

    fun trust(phone: X509Certificate) {
        pairedPhones += phone
    }

    fun forgetPhones() = pairedPhones.clear()

    fun dropConnections() {
        connections.forEach { runCatching { it.close() } }
        connections.clear()
    }

    fun nextMessage(): ProtoMessage =
        received.poll(10, TimeUnit.SECONDS) ?: throw AssertionError("The TV received nothing")

    fun send(block: ProtoWriter.() -> Unit) = connections.last().write(ProtoWriter().apply(block).toByteArray())

    override fun close() {
        pairingServer.close()
        remoteServer.close()
        dropConnections()
    }

    private fun pair(socket: SSLSocket) {
        val phone = socket.session.peerCertificates.first() as X509Certificate
        fun reply(field: Int) = socket.write(
            ProtoWriter().int(1, 2).int(2, 200).message(field) {}.toByteArray(),
        )
        check(socket.read().has(10)).also { reply(11) }
        check(socket.read().has(20)).also { reply(20) }
        check(socket.read().has(30))
        code = makeCode(phone)
        reply(31)
        val secret = socket.read().message(40)?.bytes(1)
        if (secret.contentEquals(pairingSecret(code, phone, certificate))) {
            pairedPhones += phone
            reply(41)
        }
    }

    private fun makeCode(phone: X509Certificate): String {
        val nonce = byteArrayOf(0x4F, 0x2A)
        val hash = MessageDigest.getInstance("SHA-256")
        for (cert in listOf(phone, certificate)) {
            val key = cert.publicKey as RSAPublicKey
            hash.update(key.modulus.toByteArray().dropWhile { it == 0.toByte() }.toByteArray())
            hash.update(key.publicExponent.toByteArray())
        }
        return "%02X4F2A".format(hash.digest(nonce)[0])
    }

    private fun serve(socket: SSLSocket) {
        if (hangsUp) return
        connections += socket
        socket.write(ProtoWriter().message(1) { int(1, 639); message(2) { string(1, "Fake") } }.toByteArray())
        check(socket.read().has(1))
        socket.write(ProtoWriter().message(2) {}.toByteArray())
        check(socket.read().has(2))
        socket.write(ProtoWriter().message(40) { int(1, 1) }.toByteArray())
        while (true) received += socket.read()
    }

    private fun listen(trust: (X509Certificate) -> Boolean, handle: (SSLSocket) -> Unit): SSLServerSocket {
        val context = SSLContext.getInstance("TLS")
        context.init(keyManagers, arrayOf(PhoneTrust(trust)), null)
        val server = context.serverSocketFactory.createServerSocket(0) as SSLServerSocket
        server.needClientAuth = true
        thread(isDaemon = true) {
            while (!server.isClosed) {
                val socket = try {
                    server.accept() as SSLSocket
                } catch (_: IOException) {
                    break
                }
                thread(isDaemon = true) {
                    try {
                        socket.startHandshake()
                        handle(socket)
                    } catch (_: IOException) {
                        // The phone hung up, or wasn't trusted.
                    } finally {
                        runCatching { socket.close() }
                    }
                }
            }
        }
        return server
    }

    private fun SSLSocket.read() = ProtoMessage.parse(inputStream.readFrame())
    private fun SSLSocket.write(message: ByteArray) = outputStream.write(frame(message))

    private class PhoneTrust(private val trust: (X509Certificate) -> Boolean) : X509TrustManager {
        override fun checkClientTrusted(chain: Array<X509Certificate>, authType: String) {
            if (!trust(chain.first())) throw CertificateException("Unknown phone")
        }

        override fun checkServerTrusted(chain: Array<X509Certificate>, authType: String) = Unit
        override fun getAcceptedIssuers(): Array<X509Certificate> = emptyArray()
    }
}
