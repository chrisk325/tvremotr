package dev.tvremotr.app.remote

import android.content.Context
import android.net.Uri
import androidx.test.core.app.ApplicationProvider
import dev.tvremotr.app.data.DiscoveredTv
import dev.tvremotr.app.data.MediaSink
import dev.tvremotr.app.data.SavedTv
import dev.tvremotr.app.data.TvStore
import dev.tvremotr.app.data.TypingMode
import dev.tvremotr.protocol.CaptureAction
import dev.tvremotr.protocol.CaptureState
import dev.tvremotr.protocol.Identity
import dev.tvremotr.protocol.MediaKind
import dev.tvremotr.protocol.PairingSession
import dev.tvremotr.protocol.TvKey
import dev.tvremotr.protocol.TvSocketOpener
import dev.tvremotr.protocol.WrongCodeException
import java.io.ByteArrayOutputStream
import java.net.ServerSocket
import java.util.concurrent.Executors
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.asCoroutineDispatcher
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** Runs the real client against a TV served over real TLS sockets. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = android.app.Application::class)
class TvControllerTest {
    private val main = Executors.newSingleThreadExecutor().asCoroutineDispatcher()
    private val scope = CoroutineScope(SupervisorJob() + main)
    private val phone = Identity.create("phone")
    private val opener = TvSocketOpener { phone }
    private val store = TvStore(ApplicationProvider.getApplicationContext<Context>())
    private val nearby = MutableStateFlow<List<DiscoveredTv>>(emptyList())
    private val tv = FakeTv()
    private val sink = MemorySink()
    private val controller = TvController(scope, store, opener, { sink }, { nearby })

    @After
    fun tearDown() {
        scope.cancel()
        tv.close()
        main.close()
    }

    @Test
    fun `pairs with the code on the screen, then connects`() {
        PairingSession.start(opener, HOST, "Phone", tv.pairingPort).use { session ->
            assertThrows(WrongCodeException::class.java) { session.finish("000000") }
            session.finish(tv.code) // A typo doesn't use up the attempt.
        }
        select()
        awaitStatus(LinkStatus.Connected)
        assertTrue("remembers the TV's key", store.tvs.value.single().fingerprint != null)
    }

    @Test
    fun `an unknown phone is told to pair`() {
        select()
        awaitStatus(LinkStatus.NeedsPairing)
    }

    @Test
    fun `a TV that keeps hanging up needs pairing too`() {
        tv.trust(phone.certificate)
        tv.hangsUp = true
        select()
        awaitStatus(LinkStatus.NeedsPairing)
    }

    @Test
    fun `sends taps, holds and app launches`() {
        connect()
        onMain {
            controller.press(TvKey.Home)
            controller.holdStart(TvKey.Center)
            controller.holdEnd(TvKey.Center)
            controller.launch("com.netflix.ninja")
        }
        assertKey(TvKey.Home, direction = 3)
        assertKey(TvKey.Center, direction = 1)
        assertKey(TvKey.Center, direction = 2)
        assertEquals("market://launch?id=com.netflix.ninja", tv.nextMessage().message(90)?.string(1))
    }

    @Test
    fun `types into the focused field with its counters`() {
        connect()
        tv.send { message(20) { message(1) { int(1, 5); string(12, "app") }; message(2) { int(1, 141) } } }
        await { it.currentApp == "app" }
        onMain { controller.type("ab", "aC!") }
        assertKey(TvKey.Delete, direction = 3)
        val edit = tv.nextMessage().message(21)!!
        assertEquals(5, edit.int(1))
        assertEquals(141, edit.int(2))
        assertEquals("C!", edit.message(3)?.message(2)?.string(3))
    }

    @Test
    fun `can type with key presses instead`() {
        store.updateSettings { it.copy(typingMode = TypingMode.KeyPresses) }
        connect()
        onMain { controller.type("", "a1") }
        assertKey(TvKey.A, direction = 3)
        assertKey(TvKey.Num1, direction = 3)
    }

    @Test
    fun `answers pings and tracks volume`() {
        connect()
        tv.send { message(8) { int(1, 25) } }
        assertEquals(25, tv.nextMessage().message(9)?.int(1))
        tv.send { message(50) { int(6, 100); int(7, 12) } }
        assertEquals(TvVolume(12, 100, false), await { it.volume != null }.volume)
    }

    @Test
    fun `fetches a finished recording and lets the TV delete it once saved`() {
        connect()
        tv.send { message(1003) { int(1, CaptureState.Ready.wire) } }
        assertEquals(CaptureAction.FetchRecording.wire, tv.nextMessage().message(1002)?.int(1))
        tv.send { message(1004) { int(1, MediaKind.Video.wire); int(2, 6) } }
        tv.send { bytes(1005, "abc".toByteArray()) }
        tv.send { bytes(1005, "def".toByteArray()) }
        tv.send { message(1006) {} }
        assertEquals(CaptureAction.ConfirmRecording.wire, tv.nextMessage().message(1002)?.int(1))
        assertEquals("abcdef", sink.saved)
    }

    @Test
    fun `a file cut short is thrown away and stays on the TV`() {
        connect()
        tv.send { message(1004) { int(1, MediaKind.Video.wire); int(2, 6) } }
        tv.send { bytes(1005, "abc".toByteArray()) }
        tv.send { message(1006) {} }
        // The ping is answered in order, so by then the file has been dealt with.
        tv.send { message(8) { int(1, 7) } }
        assertEquals(7, tv.nextMessage().message(9)?.int(1))
        onMain { controller.press(TvKey.Home) }
        assertKey(TvKey.Home, direction = 3) // And not a confirmation.
        assertEquals(null, sink.saved)
        assertTrue(sink.discarded)
    }

    @Test
    fun `reconnects by itself after the link drops`() {
        connect()
        tv.dropConnections()
        await { it.status == LinkStatus.Connecting }
        awaitStatus(LinkStatus.Connected)
        onMain { controller.press(TvKey.Back) }
        assertKey(TvKey.Back, direction = 3)
    }

    @Test
    fun `follows the TV to a new address`() {
        tv.trust(phone.certificate)
        // Nothing listens on this loopback address, so the first attempt is refused.
        store.saveTv(SavedTv("tv", "TV", "127.0.0.9", port = deadEndPort()))
        nearby.value = listOf(DiscoveredTv("tv", "TV", HOST))
        val unreachable = TvController(scope, store, opener, { sink }, { nearby })
        onMain { unreachable.select(store.tvs.value.single()) }
        runBlocking { withTimeout(10_000) { store.tvs.first { it.single().host == HOST } } }
        onMain { unreachable.disconnect() }
    }

    @Test
    fun `refuses a different device at the TV's address`() {
        tv.trust(phone.certificate)
        store.saveTv(SavedTv("tv", "TV", HOST, fingerprint = "someone else", port = tv.remotePort))
        onMain { controller.select(store.tvs.value.single()) }
        awaitStatus(LinkStatus.IdentityChanged)
    }

    @Test
    fun `pressing a button while disconnected connects again`() {
        connect()
        onMain { controller.disconnect() }
        assertEquals(LinkStatus.Disconnected, controller.state.value.status)
        onMain { controller.press(TvKey.Up) }
        awaitStatus(LinkStatus.Connected)
    }

    @Test
    fun `switching TVs talks only to the new one`() {
        connect()
        store.saveTv(SavedTv("other", "Other", "127.0.0.1", port = tv.remotePort))
        onMain {
            controller.press(TvKey.Home)
            controller.select(store.tvs.value.first { it.id == "other" })
            assertEquals("other", controller.state.value.tv?.id)
            assertEquals("nothing carries over", null, controller.state.value.volume)
        }
        assertEquals("other", awaitStatus(LinkStatus.Connected).tv?.id)
    }

    private fun deadEndPort() = ServerSocket(0).use { it.localPort }

    private fun connect() {
        tv.trust(phone.certificate)
        select()
        awaitStatus(LinkStatus.Connected)
    }

    private fun select() {
        store.saveTv(SavedTv("tv", "TV", HOST, port = tv.remotePort))
        onMain { controller.select(store.tvs.value.single()) }
    }

    private fun onMain(block: () -> Unit) = runBlocking { withContext(main) { block() } }

    private fun await(condition: (RemoteState) -> Boolean) =
        runBlocking { withTimeout(10_000) { controller.state.first(condition) } }

    private fun awaitStatus(status: LinkStatus) = await { it.status == status }

    private fun assertKey(key: TvKey, direction: Int) {
        val inject = tv.nextMessage().message(10)
        assertEquals(key.code to direction, inject?.int(1) to inject?.int(2))
    }

    private class MemorySink : MediaSink {
        private val data = ByteArrayOutputStream()

        @Volatile
        var saved: String? = null

        @Volatile
        var discarded = false

        override fun write(data: ByteArray) = this.data.write(data)
        override fun finish(): Uri {
            saved = data.toString()
            return Uri.EMPTY
        }
        override fun discard() {
            discarded = true
        }
    }

    private companion object {
        const val HOST = "127.0.0.1"
    }
}
