package dev.tvremotr.app.protocol

import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.File
import java.math.BigInteger
import java.security.KeyFactory
import java.security.KeyPair
import java.security.KeyPairGenerator
import java.security.PrivateKey
import java.security.SecureRandom
import java.security.Signature
import java.security.cert.CertificateFactory
import java.security.cert.X509Certificate
import java.security.spec.PKCS8EncodedKeySpec

/**
 * The key and self-signed certificate that identify this phone to TVs. A TV remembers the
 * certificate it paired with, so this has to stay stable for the lifetime of the install.
 */
class PhoneIdentity(val privateKey: PrivateKey, val certificate: X509Certificate) {

    companion object {
        /** Loads the identity from [dir], creating it on first use. */
        fun loadOrCreate(dir: File, name: String): PhoneIdentity {
            val keyFile = File(dir, "identity.key")
            val certFile = File(dir, "identity.crt")
            if (keyFile.exists() && certFile.exists()) {
                runCatching {
                    val key = KeyFactory.getInstance("RSA")
                        .generatePrivate(PKCS8EncodedKeySpec(keyFile.readBytes()))
                    return PhoneIdentity(key, parseCertificate(certFile.readBytes()))
                }
            }
            // Unique per install, so a TV that looks phones up by name can't confuse two of them.
            val suffix = "%08x".format(SecureRandom().nextInt())
            return create("$name $suffix").also {
                dir.mkdirs()
                keyFile.writeBytes(it.privateKey.encoded)
                certFile.writeBytes(it.certificate.encoded)
            }
        }

        fun create(commonName: String): PhoneIdentity {
            val pair = KeyPairGenerator.getInstance("RSA").apply { initialize(2048) }.generateKeyPair()
            return PhoneIdentity(pair.private, parseCertificate(selfSign(pair, commonName)))
        }

        private fun parseCertificate(der: ByteArray) =
            CertificateFactory.getInstance("X.509")
                .generateCertificate(ByteArrayInputStream(der)) as X509Certificate

        /** Android has no public API for issuing certificates, so the few DER fields are built here. */
        private fun selfSign(pair: KeyPair, commonName: String): ByteArray {
            val sha256WithRsa = Der.sequence(Der.oid(1, 2, 840, 113549, 1, 1, 11), Der.NULL)
            val name = Der.sequence(
                Der.set(Der.sequence(Der.oid(2, 5, 4, 3), Der.utf8(commonName))),
            )
            // A wide fixed validity: plenty of TVs boot with a wrong clock.
            val validity = Der.sequence(Der.utcTime("200101000000Z"), Der.utcTime("491231235959Z"))
            val toBeSigned = Der.sequence(
                Der.explicit(0, Der.integer(BigInteger.valueOf(2))), // X.509 v3
                Der.integer(BigInteger(63, SecureRandom()).setBit(0)),
                sha256WithRsa,
                name,
                validity,
                name,
                pair.public.encoded,
            )
            val signature = Signature.getInstance("SHA256withRSA").run {
                initSign(pair.private)
                update(toBeSigned)
                sign()
            }
            return Der.sequence(toBeSigned, sha256WithRsa, Der.bitString(signature))
        }
    }
}

private object Der {
    val NULL = byteArrayOf(0x05, 0x00)

    fun sequence(vararg parts: ByteArray) = tlv(0x30, parts.concat())
    fun set(vararg parts: ByteArray) = tlv(0x31, parts.concat())
    fun explicit(tag: Int, content: ByteArray) = tlv(0xA0 or tag, content)
    fun integer(value: BigInteger) = tlv(0x02, value.toByteArray())
    fun utf8(value: String) = tlv(0x0C, value.toByteArray(Charsets.UTF_8))
    fun utcTime(value: String) = tlv(0x17, value.toByteArray(Charsets.US_ASCII))
    fun bitString(value: ByteArray) = tlv(0x03, byteArrayOf(0) + value)

    fun oid(vararg arcs: Int): ByteArray {
        val out = ByteArrayOutputStream()
        out.write(arcs[0] * 40 + arcs[1])
        for (arc in arcs.drop(2)) {
            for (shift in 28 downTo 0 step 7) {
                if (shift == 0) out.write(arc and 0x7F)
                else if (arc ushr shift != 0) out.write(((arc ushr shift) and 0x7F) or 0x80)
            }
        }
        return tlv(0x06, out.toByteArray())
    }

    private fun tlv(tag: Int, content: ByteArray): ByteArray {
        val out = ByteArrayOutputStream()
        out.write(tag)
        if (content.size < 0x80) {
            out.write(content.size)
        } else {
            val length = BigInteger.valueOf(content.size.toLong()).toByteArray().dropWhile { it == 0.toByte() }
            out.write(0x80 or length.size)
            length.forEach { out.write(it.toInt()) }
        }
        out.write(content, 0, content.size)
        return out.toByteArray()
    }

    private fun Array<out ByteArray>.concat() = fold(ByteArray(0)) { acc, part -> acc + part }
}
