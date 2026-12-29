package dev.tvremotr.app.net

import android.util.Log
import androidx.test.ext.junit.runners.AndroidJUnit4
import java.net.InetSocketAddress
import java.net.ServerSocket
import java.net.Socket
import javax.net.SocketFactory
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith

/** Android words and types connection errors differently from desktop Java. */
@RunWith(AndroidJUnit4::class)
class ProbeTest {
    private val factories = listOf(SocketFactory.getDefault())

    @Test
    fun refusedMeansADeviceIsThere() {
        val port = ServerSocket(0).use { it.localPort }
        assertEquals(PortState.Refused, probe("127.0.0.1", port, factories))
    }

    @Test
    fun anUnusedAddressIsSilent() {
        // On the local subnet but not assigned to anything.
        val address = "10.0.2.77"
        val error = runCatching { Socket().use { it.connect(InetSocketAddress(address, 6467), 5_000) } }.exceptionOrNull()
        Log.i("ProbeTest", "unused address: $error")
        assertEquals(PortState.Silent, probe(address, 6467, factories))
    }
}
