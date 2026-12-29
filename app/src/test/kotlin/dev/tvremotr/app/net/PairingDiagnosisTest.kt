package dev.tvremotr.app.net

import java.net.ServerSocket
import javax.net.SocketFactory
import org.junit.Assert.assertEquals
import org.junit.Test

class PairingDiagnosisTest {
    private val factories = listOf(SocketFactory.getDefault())

    @Test
    fun `open and refused ports are told apart`() {
        val port = ServerSocket(0).use {
            assertEquals(PortState.Open, probe("127.0.0.1", it.localPort, factories))
            it.localPort
        }
        assertEquals(PortState.Refused, probe("127.0.0.1", port, factories))
    }

    @Test
    fun `ports reveal what is at the address`() {
        assertObstacle(PairingObstacle.NothingThere)
        assertObstacle(PairingObstacle.NotATv, 6467 to PortState.Refused)
        assertObstacle(PairingObstacle.RemoteServiceOff, 6467 to PortState.Refused, 8009 to PortState.Open)
        assertObstacle(PairingObstacle.PairingOff, 6466 to PortState.Open, 8009 to PortState.Open)
        assertObstacle(PairingObstacle.Samsung, 8002 to PortState.Open)
        assertObstacle(PairingObstacle.Lg, 3000 to PortState.Open, 3001 to PortState.Open)
        assertObstacle(PairingObstacle.NotATv, 3000 to PortState.Open)
        assertObstacle(PairingObstacle.Roku, 8060 to PortState.Open)
        assertObstacle(PairingObstacle.Unknown, 6467 to PortState.Open)
    }

    private fun assertObstacle(expected: PairingObstacle, vararg states: Pair<Int, PortState>) =
        assertEquals(expected, interpret(mapOf(1 to PortState.Silent) + states))
}
