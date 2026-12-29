package dev.tvremotr.protocol

import java.io.IOException
import java.net.InetSocketAddress
import java.net.Socket
import java.net.SocketException
import java.net.SocketTimeoutException
import java.security.MessageDigest
import java.security.Principal
import java.security.PrivateKey
import java.security.cert.X509Certificate
import javax.net.SocketFactory
import javax.net.ssl.SSLContext
import javax.net.ssl.SSLEngine
import javax.net.ssl.SSLSocket
import javax.net.ssl.X509ExtendedKeyManager
import javax.net.ssl.X509TrustManager

const val REMOTE_PORT = 6466
const val PAIRING_PORT = 6467

/**
 * Opens mutually-authenticated TLS sockets to a TV.
 *
 * TVs use self-signed certificates, so there is no authority to validate against. Trust comes
 * from the pairing code (which is derived from both certificates) and, from then on, from
 * comparing the TV's key with the fingerprint remembered for it.
 */
class TvSocketOpener(
    /** Factories to try in order; lets the app prefer the Wi-Fi/Ethernet network over cellular. */
    private val socketFactories: () -> List<SocketFactory> = { listOf(SocketFactory.getDefault()) },
    /** Loads this phone's identity. Slow the first time, so it only runs when a socket is opened. */
    loadIdentity: () -> Identity,
) {
    private val identity by lazy(loadIdentity)
    private val sslContext by lazy {
        SSLContext.getInstance("TLS").apply {
            init(arrayOf(IdentityKeyManager(identity)), arrayOf(AcceptAnyTv), null)
        }
    }

    val phoneCertificate: X509Certificate get() = identity.certificate

    fun open(host: String, port: Int, readTimeoutMs: Int): SSLSocket {
        val raw = openRaw(host, port)
        try {
            raw.tcpNoDelay = true
            raw.soTimeout = readTimeoutMs
            val socket = sslContext.socketFactory.createSocket(raw, host, port, true) as SSLSocket
            socket.useClientMode = true
            try {
                socket.startHandshake()
            } catch (e: SocketException) {
                // The TV answered but hung up on us, which is not the same as being unreachable.
                throw TvHungUpException(e)
            }
            return socket
        } catch (e: Exception) {
            runCatching { raw.close() }
            throw e
        }
    }

    private fun openRaw(host: String, port: Int): Socket {
        var failure: IOException? = null
        for (factory in socketFactories()) {
            var socket: Socket? = null
            try {
                socket = factory.createSocket()
                socket.connect(InetSocketAddress(host, port), CONNECT_TIMEOUT_MS)
                return socket
            } catch (e: IOException) {
                runCatching { socket?.close() }
                failure = e
                if (e is SocketTimeoutException) break // Another route won't answer either.
            }
        }
        throw failure ?: IOException("No network")
    }

    private companion object {
        const val CONNECT_TIMEOUT_MS = 4_000
    }
}

val SSLSocket.tvCertificate: X509Certificate
    get() = session.peerCertificates.first() as X509Certificate

/** SHA-256 of the public key, so a TV that merely reissues its certificate still matches. */
fun X509Certificate.keyFingerprint(): String =
    MessageDigest.getInstance("SHA-256").digest(publicKey.encoded).joinToString("") { "%02x".format(it) }

internal class IdentityKeyManager(private val identity: Identity) : X509ExtendedKeyManager() {
    // TVs list no acceptable issuers we could match, so always offer the one certificate we have.
    override fun chooseClientAlias(keyType: Array<out String>?, issuers: Array<out Principal>?, socket: Socket?) = ALIAS
    override fun chooseEngineClientAlias(keyType: Array<out String>?, issuers: Array<out Principal>?, engine: SSLEngine?) = ALIAS
    override fun getClientAliases(keyType: String?, issuers: Array<out Principal>?) = arrayOf(ALIAS)
    override fun getCertificateChain(alias: String?): Array<X509Certificate> = arrayOf(identity.certificate)
    override fun getPrivateKey(alias: String?): PrivateKey = identity.privateKey
    override fun getServerAliases(keyType: String?, issuers: Array<out Principal>?) =
        if (keyType == "RSA") arrayOf(ALIAS) else null
    override fun chooseServerAlias(keyType: String?, issuers: Array<out Principal>?, socket: Socket?) =
        if (keyType == "RSA") ALIAS else null

    private companion object {
        const val ALIAS = "phone"
    }
}

/** Accepts any chain during the handshake; callers check the key against the remembered one. */
private object AcceptAnyTv : X509TrustManager {
    override fun checkClientTrusted(chain: Array<out X509Certificate>?, authType: String?) = Unit
    override fun checkServerTrusted(chain: Array<out X509Certificate>?, authType: String?) = Unit
    override fun getAcceptedIssuers(): Array<X509Certificate> = emptyArray()
}
