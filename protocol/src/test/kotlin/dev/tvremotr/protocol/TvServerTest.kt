package dev.tvremotr.protocol

import java.io.ByteArrayOutputStream
import java.io.IOException
import java.security.cert.X509Certificate
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.TimeUnit
import kotlin.concurrent.thread
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

/** Connects the phone's half of the protocol to the TV's half. */
class TvServerTest {
    private val tv = FakeDevice()
    private val server = TvServer(Identity.create("tv"), tv, pairingPort = 0, remotePort = 0).apply { start() }
    private val phone = Identity.create("phone")
    private val opener = TvSocketOpener { phone }

    @After
    fun tearDown() = server.close()

    @Test
    fun `pairs, connects and delivers input`() {
        pair()
        runBlocking {
            val link = RemoteLink.open(opener, HOST, null, server.localRemotePort)
            val volume = CompletableDeferred<TvMessage.Volume>()
            val apps = CompletableDeferred<TvMessage.AppList>()
            val session = launch(Dispatchers.IO) {
                try {
                    link.run {
                        if (it is TvMessage.Volume) volume.complete(it)
                        if (it is TvMessage.AppList) apps.complete(it)
                    }
                } catch (_: IOException) {
                    // Hanging up at the end of the test.
                }
            }
            assertEquals(TvMessage.Volume(3, 15, muted = false), withTimeout(10_000) { volume.await() })
            link.send(PhoneMessage.requestApps())
            assertEquals(tv.installedApps(), withTimeout(10_000) { apps.await() }.apps)
            link.send(PhoneMessage.media(MediaCommand.Seek, 5_000_000_000))
            assertEquals("Seek 5000000000", tv.next())
            link.send(PhoneMessage.key(TvKey.Home, KeyDirection.Press))
            link.send(PhoneMessage.key(TvKey.Center, KeyDirection.HoldStart))
            link.send(PhoneMessage.insertText("héllo", 0, 0))
            link.send(PhoneMessage.launch("com.example"))
            assertEquals("3 Press", tv.next())
            assertEquals("23 HoldStart", tv.next())
            assertEquals("text héllo", tv.next())
            assertEquals("open market://launch?id=com.example", tv.next())
            session.cancelAndJoin()
        }
    }

    @Test
    fun `files arrive intact while other messages keep flowing`() {
        pair()
        val expected = ByteArray(3_000_000) { (it * 31).toByte() }
        tv.screenshot = expected
        runBlocking {
            val link = RemoteLink.open(opener, HOST, null, server.localRemotePort)
            val received = ByteArrayOutputStream()
            val start = CompletableDeferred<TvMessage.MediaStart>()
            val end = CompletableDeferred<Unit>()
            val session = launch(Dispatchers.IO) {
                try {
                    link.run {
                        when (it) {
                            is TvMessage.Volume -> link.send(PhoneMessage.capture(CaptureAction.Screenshot))
                            is TvMessage.MediaStart -> start.complete(it)
                            is TvMessage.MediaChunk -> received.write(it.data)
                            is TvMessage.MediaEnd -> end.complete(Unit)
                            else -> Unit
                        }
                    }
                } catch (_: IOException) {
                    // Hanging up at the end of the test.
                }
            }
            withTimeout(20_000) { end.await() }
            assertEquals(TvMessage.MediaStart(MediaKind.Image, expected.size), start.await())
            assertTrue(expected.contentEquals(received.toByteArray()))
            session.cancelAndJoin()
        }
    }

    @Test
    fun `a cast arrives in order and its end is noticed`() {
        pair()
        CastLink.open(opener, HOST, server.localRemotePort, knownFingerprint = null).use { cast ->
            cast.send(CastMessage.VideoSize(1920, 1088))
            cast.send(CastMessage.Media(isVideo = true, isConfig = true, timeUs = 0, data = byteArrayOf(1, 2)))
            cast.keepAlive()
            cast.send(CastMessage.Media(isVideo = false, isConfig = false, timeUs = 9_000_000_000, data = byteArrayOf(3)))
            assertEquals("size 1920x1088", tv.next())
            assertEquals("video config=true at 0: 1,2", tv.next())
            assertEquals("sound config=false at 9000000000: 3", tv.next())
        }
        assertEquals("left", tv.next())
    }

    @Test
    fun `unpaired phones are turned away`() {
        val error = assertThrows(IOException::class.java) {
            runBlocking { RemoteLink.open(opener, HOST, null, server.localRemotePort).run {} }
        }
        assertTrue("$error", error is NotPairedException || error is TvHungUpException)
        assertTrue(tv.events.isEmpty())
    }

    @Test
    fun `a new attempt replaces an abandoned one and shows a new code`() {
        PairingSession.start(opener, HOST, "Phone", server.localPairingPort).use {
            pair()
        }
        assertEquals(1, tv.paired.size)
    }

    private fun pair() = PairingSession.start(opener, HOST, "Phone", server.localPairingPort).use { it.finish(tv.code) }

    private class FakeDevice : TvBackend {
        val events = LinkedBlockingQueue<String>()
        val paired = CopyOnWriteArrayList<X509Certificate>()

        @Volatile
        var code = ""

        @Volatile
        var screenshot = ByteArray(0)

        override val features = Feature.KEY
        override val model = "Box"
        override val vendor = "Test"
        override fun isPaired(phone: X509Certificate) = phone in paired
        override fun onPairingStarted(code: String, phoneName: String) {
            this.code = code
        }
        override fun onPairingEnded(phone: X509Certificate?) {
            phone?.let(paired::add)
        }
        override fun currentState() = listOf(TvReply.volume(3, 15, false))
        override fun installedApps() = listOf(TvApp("a.b", "Ä"), TvApp("c.d", "Video"))
        override fun onKey(code: Int, direction: KeyDirection) {
            events += "$code $direction"
        }
        override fun onText(text: String) {
            events += "text $text"
        }
        override fun onCapture(action: CaptureAction, phone: PhoneChannel) {
            thread { phone.sendMedia(MediaKind.Image, screenshot.size, screenshot.inputStream()) }
        }
        override fun onMediaCommand(command: MediaCommand, positionMs: Long) {
            events += "$command $positionMs"
        }
        override fun onCast(message: CastMessage, phone: PhoneChannel) {
            events += when (message) {
                is CastMessage.VideoSize -> "size ${message.width}x${message.height}"
                is CastMessage.Media -> "${if (message.isVideo) "video" else "sound"} config=${message.isConfig} " +
                    "at ${message.timeUs}: ${message.data.joinToString(",")}"
            }
        }
        override fun onPhoneLeft(phone: PhoneChannel) {
            events += "left"
        }
        override fun onLaunch(link: String) {
            events += "open $link"
        }

        fun next(): String = events.poll(10, TimeUnit.SECONDS) ?: throw AssertionError("Nothing arrived")
    }

    private companion object {
        const val HOST = "127.0.0.1"
    }
}
