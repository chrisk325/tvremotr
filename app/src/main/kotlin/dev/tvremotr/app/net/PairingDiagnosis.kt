package dev.tvremotr.app.net

import dev.tvremotr.app.protocol.PAIRING_PORT
import dev.tvremotr.app.protocol.REMOTE_PORT
import java.io.IOException
import java.net.ConnectException
import java.net.InetSocketAddress
import javax.net.SocketFactory
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope

/** Why a TV couldn't be paired with. */
enum class PairingObstacle {
    /** Nothing uses the address, or the network keeps devices apart. */
    NothingThere,

    /** Something is there, but it shows no sign of being a TV. */
    NotATv,

    /** An Android or Cast device whose remote service is missing or switched off. */
    RemoteServiceOff,

    /** The remote service runs but won't pair. */
    PairingOff,
    Samsung,
    Lg,
    Roku,

    /** The pairing port is open, so whatever went wrong wasn't about reaching it. */
    Unknown,
}

enum class PortState { Open, Refused, Silent }

private const val SAMSUNG = 8001
private const val SAMSUNG_TLS = 8002
private const val LG = 3000
private const val LG_TLS = 3001
private const val ROKU = 8060
private const val CAST_HTTP = 8008
private const val CAST = 8009
private const val ADB = 5555

private val ProbedPorts =
    listOf(PAIRING_PORT, REMOTE_PORT, SAMSUNG, SAMSUNG_TLS, LG, LG_TLS, ROKU, CAST_HTTP, CAST, ADB)

/** Looks at which well-known TV ports [host] has open to tell what's in the way of pairing. */
suspend fun diagnosePairing(host: String, factories: List<SocketFactory>): PairingObstacle = coroutineScope {
    val states = ProbedPorts.map { port ->
        async(Dispatchers.IO) { port to probe(host, port, factories) }
    }.awaitAll().toMap()
    interpret(states)
}

internal fun interpret(states: Map<Int, PortState>): PairingObstacle {
    fun open(vararg ports: Int) = ports.any { states[it] == PortState.Open }
    return when {
        open(PAIRING_PORT) -> PairingObstacle.Unknown
        open(REMOTE_PORT) -> PairingObstacle.PairingOff
        open(ROKU) -> PairingObstacle.Roku
        open(SAMSUNG, SAMSUNG_TLS) -> PairingObstacle.Samsung
        open(LG) && open(LG_TLS) -> PairingObstacle.Lg
        open(CAST_HTTP, CAST, ADB) -> PairingObstacle.RemoteServiceOff
        // Refusing a connection takes a device; silence doesn't.
        states.values.any { it != PortState.Silent } -> PairingObstacle.NotATv
        else -> PairingObstacle.NothingThere
    }
}

internal fun probe(host: String, port: Int, factories: List<SocketFactory>): PortState {
    var result = PortState.Silent
    for (factory in factories) {
        try {
            factory.createSocket().use { it.connect(InetSocketAddress(host, port), PROBE_TIMEOUT_MS) }
            return PortState.Open
        } catch (e: IOException) {
            if (e.isRefusal()) result = PortState.Refused
        }
    }
    return result
}

/** Android also throws [ConnectException] for unreachable hosts, so the type alone isn't enough. */
private fun IOException.isRefusal() =
    this is ConnectException && message.orEmpty().contains("refused", ignoreCase = true)

private const val PROBE_TIMEOUT_MS = 2_000
