package dev.tvremotr.app.protocol

import java.io.Closeable
import java.io.IOException
import java.security.MessageDigest
import java.security.cert.X509Certificate
import java.security.interfaces.RSAPublicKey
import javax.net.ssl.SSLSocket

class WrongCodeException : IOException("That code doesn't match the one on the TV")

/**
 * One run of the pairing handshake. While it is open the TV shows a six-character code.
 * All calls block on the network.
 */
class PairingSession private constructor(
    private val socket: SSLSocket,
    private val phoneCertificate: X509Certificate,
) : Closeable {

    /** Submits the code shown on the TV. After a [WrongCodeException] another try is allowed. */
    fun finish(code: String) {
        val secret = pairingSecret(code, phoneCertificate, socket.tvCertificate)
        exchange(PairingMessage.secret(secret), expectedField = 41)
    }

    override fun close() {
        runCatching { socket.close() }
    }

    private fun exchange(message: ByteArray, expectedField: Int) {
        socket.outputStream.run {
            write(frame(message))
            flush()
        }
        val reply = ProtoMessage.parse(socket.inputStream.readFrame())
        when (val status = reply.int(2)) {
            PairingMessage.STATUS_OK -> Unit
            PairingMessage.STATUS_BAD_SECRET -> throw WrongCodeException()
            else -> throw IOException("The TV refused to pair (status $status)")
        }
        if (!reply.has(expectedField)) throw IOException("Unexpected reply while pairing")
    }

    companion object {
        private const val READ_TIMEOUT_MS = 10_000

        /** Connects and negotiates up to the point where the TV displays its code. */
        fun start(opener: TvSocketOpener, host: String, phoneName: String, port: Int = PAIRING_PORT): PairingSession {
            val session = PairingSession(opener.open(host, port, READ_TIMEOUT_MS), opener.phoneCertificate)
            try {
                session.exchange(PairingMessage.request(phoneName), expectedField = 11)
                session.exchange(PairingMessage.options(), expectedField = 20)
                session.exchange(PairingMessage.configuration(), expectedField = 31)
                return session
            } catch (e: Exception) {
                session.close()
                throw e
            }
        }
    }
}

const val PAIRING_CODE_LENGTH = 6

/**
 * Both sides hash their two public keys with the last four hex digits of the code. The first two
 * digits are a checksum of that hash, so typos (and a man in the middle) are caught locally.
 */
fun pairingSecret(code: String, phone: X509Certificate, tv: X509Certificate): ByteArray {
    if (code.length != PAIRING_CODE_LENGTH || code.any { it.digitToIntOrNull(16) == null }) throw WrongCodeException()
    val bytes = code.chunked(2) { it.toString().toInt(16).toByte() }
    val hash = MessageDigest.getInstance("SHA-256").run {
        for (cert in listOf(phone, tv)) {
            val key = cert.publicKey as? RSAPublicKey ?: throw IOException("The TV uses an unsupported key type")
            update(key.modulus.toUnsignedBytes())
            update(key.publicExponent.toUnsignedBytes())
        }
        update(bytes.drop(1).toByteArray())
        digest()
    }
    if (hash[0] != bytes[0]) throw WrongCodeException()
    return hash
}

private fun java.math.BigInteger.toUnsignedBytes(): ByteArray =
    toByteArray().let { if (it.size > 1 && it[0] == 0.toByte()) it.copyOfRange(1, it.size) else it }

object PairingMessage {
    const val STATUS_OK = 200
    const val STATUS_BAD_SECRET = 402

    private const val ROLE_INPUT = 1
    private const val ENCODING_HEX = 3

    fun request(phoneName: String): ByteArray = build {
        message(10) {
            string(1, "atvremote")
            string(2, phoneName)
        }
    }

    fun options(): ByteArray = build {
        message(20) {
            message(1) { hexEncoding() }
            int(3, ROLE_INPUT)
        }
    }

    fun configuration(): ByteArray = build {
        message(30) {
            message(1) { hexEncoding() }
            int(2, ROLE_INPUT)
        }
    }

    fun secret(secret: ByteArray): ByteArray = build { message(40) { bytes(1, secret) } }

    private fun ProtoWriter.hexEncoding() {
        int(1, ENCODING_HEX)
        int(2, PAIRING_CODE_LENGTH)
    }

    private fun build(block: ProtoWriter.() -> Unit): ByteArray = ProtoWriter().apply {
        int(1, 2) // protocol version
        int(2, STATUS_OK)
        block()
    }.toByteArray()
}
