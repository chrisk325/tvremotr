package dev.tvremotr.protocol

import java.io.ByteArrayInputStream
import java.io.EOFException
import java.io.IOException
import java.security.cert.CertificateFactory
import java.security.cert.X509Certificate
import java.util.Base64
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Test

/**
 * Checks messages against bytes produced by Google's protobuf runtime from the message definitions
 * in the androidtvremote2 project, so the hand-written codec can't agree only with itself.
 */
class WireFormatTest {
    @Test
    fun `outgoing remote messages`() {
        assertBytes("0a1c08ee04121718012201312a0961747672656d6f74653205312e302e30", PhoneMessage.configure(622))
        assertBytes("120308ee04", PhoneMessage.setActive(622))
        assertBytes("4a020819", PhoneMessage.pong(25))
        assertBytes("520508df011003", PhoneMessage.key(TvKey.Sleep, KeyDirection.Press))
        assertBytes("520408171001", PhoneMessage.key(TvKey.Center, KeyDirection.HoldStart))
        assertBytes("aa01170805108d011a100801120c080510051a0668c3a96c6c6f", PhoneMessage.insertText("héllo", imeCounter = 5, fieldCounter = 141))
        assertBytes(
            "d205260a246d61726b65743a2f2f6c61756e63683f69643d636f6d2e6e6574666c69782e6e696e6a61",
            PhoneMessage.launch("com.netflix.ninja"),
        )
        assertBytes("fa0106080712020102", PhoneMessage.voicePayload(7, byteArrayOf(1, 2)))
    }

    @Test
    fun `outgoing pairing messages`() {
        assertBytes("080210c80152120a0961747672656d6f74651205506978656c", PairingMessage.request("Pixel"))
        assertBytes("080210c801a201080a04080310061801", PairingMessage.options())
        assertBytes("080210c801f201080a04080310061001", PairingMessage.configuration())
        assertBytes("080210c801c202050a03010203", PairingMessage.secret(byteArrayOf(1, 2, 3)))
    }

    @Test
    fun `incoming messages`() {
        assertParses("0a1308ff04120e0a064252415649411204536f6e79", TvMessage.Configure(639, "BRAVIA", "Sony"))
        assertParses(
            "a201290a1508056211636f6d2e6e6574666c69782e6e696e6a611210088d0112036162633206536561726368",
            TvMessage.AppFocus("com.netflix.ninja", 5, TvTextField(141, "abc", "Search")),
        )
        assertParses("b2010412020807", TvMessage.ShowKeyboard(TvTextField(7, "", "")))
        assertParses("9203091a01783064380c4001", TvMessage.Volume(12, 100, muted = true))
        assertParses("c20200", TvMessage.Started(isOn = false))
        assertParses("420408191009", TvMessage.Ping(25))
    }

    @Test
    fun `what's playing survives the trip`() {
        val playing = TvMessage.NowPlaying("Dune: Part Three", "", "Nuvio", true, 1_000, 8_400_000, canSeek = true)
        assertEquals(playing, TvMessage.parse(TvReply.nowPlaying(playing)))
        assertEquals(TvMessage.NothingPlaying, TvMessage.parse(TvReply.nowPlaying(null)))
        assertEquals(0, (TvMessage.parse(TvReply.artwork(ByteArray(0))) as TvMessage.Artwork).image.size)
    }

    @Test
    fun `pairing secret matches the reference implementation`() {
        val secret = pairingSecret("7E4F2A", certificate(PHONE_CERT), certificate(TV_CERT))
        assertBytes("7e4cab6137d570fa2529ff39b3d4603ae9c76c2d29e8aba3f08886da38c7c49b", secret)
    }

    @Test
    fun `codes that fail the checksum are rejected without asking the TV`() {
        for (code in listOf("7F4F2A", "7E4F2B", "7E4F", "7E4F2G", "")) {
            assertThrows(WrongCodeException::class.java) {
                pairingSecret(code, certificate(PHONE_CERT), certificate(TV_CERT))
            }
        }
    }

    @Test
    fun `frames survive the round trip and truncation is reported`() {
        val message = ByteArray(300) { it.toByte() }
        val framed = frame(message)
        assertArrayEquals(message, ByteArrayInputStream(framed).readFrame())
        assertThrows(EOFException::class.java) { ByteArrayInputStream(framed.copyOf(200)).readFrame() }
        assertThrows(EOFException::class.java) { ByteArrayInputStream(ByteArray(0)).readFrame() }
    }

    @Test
    fun `malformed messages throw instead of reading out of bounds`() {
        for (hex in listOf("0a", "0aff", "0a05aabb", "ffffffffffffffffffffff")) {
            assertThrows(IOException::class.java) { TvMessage.parse(hex.hexToByteArray()) }
        }
    }

    private fun assertBytes(hex: String, actual: ByteArray) = assertEquals(hex, actual.toHexString())
    private fun assertParses(hex: String, expected: TvMessage) =
        assertEquals(expected, TvMessage.parse(hex.hexToByteArray()))

    private fun certificate(base64: String) = CertificateFactory.getInstance("X.509")
        .generateCertificate(ByteArrayInputStream(Base64.getDecoder().decode(base64))) as X509Certificate
}

private const val PHONE_CERT =
    "MIICmjCCAYKgAwIBAgICA+gwDQYJKoZIhvcNAQELBQAwEDEOMAwGA1UEAwwFcGhvbmUwHhcNMjAwMTAxMDAwMDAwWhcNNDkw" +
        "MTAxMDAwMDAwWjAQMQ4wDAYDVQQDDAVwaG9uZTCCASIwDQYJKoZIhvcNAQEBBQADggEPADCCAQoCggEBAKss8mofH1mpqKrH" +
        "elP9ciwYUBHL4H0gdNdEk5fD92/54PDi7SoYcbS0drfAqgfqiBX+/NQZ2gVMs6+MhRWJ1JEqSbaxPrbfUgaCFKtZ48kIkcur" +
        "Xz0w0Qa7rA6VohRd4rxv7NrYDfBhh9PDiQnK4ho76Y0RO27MLGGvypW55hyr4f+eHpdsRYx21P3lxlmJwiwRLe7LeVgWb8gC" +
        "osSjPih41c7bMWQtHmABuuqmBvqFoNUDVXbeKFblyevBZSKBgMlwR2UX3sEjVw8mZZzNIimp4j5Kzvusq1P1huIVTicZK8Rb" +
        "VCUrffE+phozYWgEQFmnNj5XTr30WYRkIWBJC5ECAwEAATANBgkqhkiG9w0BAQsFAAOCAQEAduS/SXXPofF9adnJL5WFJzl0" +
        "2kZCq2DLiI8rIcMrLySVzPcA1Lbe5V4lsBGOLHdbdQhqMKC0C6X9nS+i3AZg0A1r0malN0jNtOpAEHeX67ZQglUaBVwW6VpL" +
        "8IOKuTWsSldanM/iOBnRoK0FK9aFDFPH5NElOzvMj+Lfkuzu9J3hGHJPYH3PYfdFNBtRHthWbJPEDKdW5r6hIxQ9Rk6ZR0NC" +
        "fc5p19TfjVzDU4pUXQeGYjedusNEN9H8fXZ4JYvrafNMbhS/MTDT4mWRMzWJgEFgTI3zj1N04LDmn5Z+/nxLO+youfHMcl6D" +
        "IOePxD/osJoMzgkxkrlKFwBaxVmeMA=="

private const val TV_CERT =
    "MIIClDCCAXygAwIBAgICA+gwDQYJKoZIhvcNAQELBQAwDTELMAkGA1UEAwwCdHYwHhcNMjAwMTAxMDAwMDAwWhcNNDkwMTAx" +
        "MDAwMDAwWjANMQswCQYDVQQDDAJ0djCCASIwDQYJKoZIhvcNAQEBBQADggEPADCCAQoCggEBAKAINkwHS+IWRtNUq1am9IgX" +
        "vP8WficofhGQG0/vuMIICixBoCp0kKPMh2PLAPtLMi4lK1hPFBI/j/e0WJzgJfGIlVG4XPrfldhElrdjOk+q0uYSCrEXjjiN" +
        "qRV/KUTgK2CkTP5/9vuB/UEAdETjI0/kuax0xnojQES1kNd/TSYFcquXxAS4z09mSbNLQjiHbPRKGv1+wpZiSoEFB9shp7uM" +
        "6xxz4GiTfUZwXbS+tBL8K/ORUza35zRZ2paQwyzIp+ZX/JSaOhusDdVCGXnvguwuDlSO+WDzKD/v1SvJhl6uWaTilSkgLFcv" +
        "5ldcUH6I01W3+YivklAqsoqWjifTvv8CAwEAATANBgkqhkiG9w0BAQsFAAOCAQEAiLcOaLVAKmRC58ezBuQcp1p605K1aCjz" +
        "D7KIjsSCfPlKf2PLvwyCaorpbcySSGlDDQWi4USaeLZi5qK666d1t0H2hZ49MdkF1wpyC2QJzMdEolIAEuWvaeYwfKhVkCiK" +
        "Q1ROY3j/6/nZ9XGLR6SC6IWw8DUrqs1E75QHUwosMLCZY2c1ZvcFgHA4wUfdO3+vng/EWxVWj6Ar0DrUfR0NHGpeILsNg1Nv" +
        "11i+twkrwvMdn19bpmjfLCxaEed/PRXlGAj46F7eeSqtygHdEe9BRCMAa0sc6W853wFhGIrYbipL0tp910FT2KCS2RY+cqEj" +
        "6F6t9dk87dVvgtPh0AEXxg=="
