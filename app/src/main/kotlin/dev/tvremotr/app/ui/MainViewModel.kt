package dev.tvremotr.app.ui

import android.app.Application
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import dev.tvremotr.app.TvRemoteApp
import dev.tvremotr.app.data.AppShortcut
import dev.tvremotr.app.data.DiscoveredTv
import dev.tvremotr.app.data.SavedTv
import dev.tvremotr.app.net.PairingObstacle
import dev.tvremotr.app.net.diagnosePairing
import dev.tvremotr.protocol.PairingSession
import dev.tvremotr.protocol.WrongCodeException
import java.io.IOException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

enum class Screen { Devices, Pairing, Remote, Settings }

sealed interface PairingState {
    data object Connecting : PairingState
    data class EnterCode(val wrongAttempts: Int = 0) : PairingState
    data object Verifying : PairingState
    data class Failed(val message: String) : PairingState
}

class MainViewModel(application: Application) : AndroidViewModel(application) {
    private val app = application as TvRemoteApp
    val store = app.store
    val controller = app.controller
    val lanAvailable = app.lan.available
    val nearbyTvs: Flow<List<DiscoveredTv>> = app.discovery.tvs()

    private val backStack = mutableStateListOf(if (controller.state.value.tv != null) Screen.Remote else Screen.Devices)
    val screen: Screen get() = backStack.last()
    val canGoBack: Boolean get() = backStack.size > 1

    var pairingTv by mutableStateOf<DiscoveredTv?>(null)
        private set
    var pairing by mutableStateOf<PairingState>(PairingState.Connecting)
        private set
    private var session: PairingSession? = null
    private var pairingJob: Job? = null

    fun open(screen: Screen) {
        if (this.screen != screen) backStack += screen
    }

    fun back() {
        if (screen == Screen.Pairing) endPairing()
        if (canGoBack) backStack.removeAt(backStack.lastIndex)
    }

    fun use(tv: SavedTv) {
        if (controller.state.value.tv?.id != tv.id) controller.select(tv) else controller.connect()
        showOnlyRemote()
    }

    /** Uses the TV directly if this phone is already paired with it. */
    fun use(tv: DiscoveredTv) {
        val saved = store.tvs.value.firstOrNull { it.id == tv.id }
        if (saved == null) {
            startPairing(tv)
        } else {
            store.updateTv(tv.id) { it.copy(host = tv.host, port = tv.port) }
            use(saved.copy(host = tv.host, port = tv.port))
        }
    }

    fun startPairing(tv: DiscoveredTv) {
        endPairing()
        // The old connection would only fight over the TV's attention while pairing.
        if (controller.state.value.tv?.id == tv.id) controller.disconnect()
        pairingTv = tv
        pairing = PairingState.Connecting
        open(Screen.Pairing)
        pairingJob = viewModelScope.launch {
            try {
                session = withContext(Dispatchers.IO) {
                    val opened = PairingSession.start(app.opener, tv.host, app.phoneName, port = tv.port + 1)
                    if (!isActive) opened.close()
                    opened
                }
                pairing = PairingState.EnterCode()
            } catch (e: IOException) {
                val obstacle = diagnosePairing(tv.host, app.lan.socketFactories())
                pairing = PairingState.Failed(explain(obstacle, tv))
            }
        }
    }

    private fun explain(obstacle: PairingObstacle, tv: DiscoveredTv): String = when (obstacle) {
        PairingObstacle.NothingThere ->
            "Nothing answers at ${tv.host}. Check the address on the TV, and that the TV is on and on the same " +
                "network as this phone. Guest Wi-Fi keeps devices apart."
        PairingObstacle.NotATv ->
            "The device at ${tv.host} has no built-in remote service. If it runs Android, install the TV Remotr " +
                "Receiver app on it and it will appear in the list by itself. If that isn't your TV, check the " +
                "address on the TV."
        PairingObstacle.RemoteServiceOff ->
            "Found an Android or Cast device at ${tv.host}, but its remote service isn't running. On the TV, enable " +
                "\"Android TV Remote Service\" under Settings → Apps → Show system apps and restart it. If it " +
                "doesn't have that, install the TV Remotr Receiver app on it instead."
        PairingObstacle.PairingOff ->
            "The TV's remote service is running but won't pair. On the TV, go to Settings → Apps → Show system " +
                "apps → Android TV Remote Service, clear its storage, then restart the TV."
        PairingObstacle.Samsung -> otherSystem("a Samsung TV")
        PairingObstacle.Lg -> otherSystem("an LG TV")
        PairingObstacle.Roku -> otherSystem("a Roku")
        PairingObstacle.Unknown -> "${tv.name} was found but stopped responding. Restart the TV and try again."
    }

    private fun otherSystem(device: String) =
        "This looks like $device. This remote only works with Android TV and Google TV."

    fun submitCode(code: String) {
        val tv = pairingTv ?: return
        val session = session ?: return
        val attempts = (pairing as? PairingState.EnterCode ?: return).wrongAttempts
        pairing = PairingState.Verifying
        pairingJob = viewModelScope.launch {
            try {
                withContext(Dispatchers.IO) { session.finish(code) }
                val name = store.tvs.value.firstOrNull { it.id == tv.id }?.name ?: tv.name
                val saved = SavedTv(id = tv.id, name = name, host = tv.host, port = tv.port)
                store.saveTv(saved)
                endPairing()
                controller.select(saved)
                showOnlyRemote()
            } catch (e: WrongCodeException) {
                pairing = PairingState.EnterCode(attempts + 1)
            } catch (e: IOException) {
                pairing = PairingState.Failed("The TV ended the pairing. Start again to get a new code.")
            }
        }
    }

    fun retryPairing() {
        val tv = pairingTv ?: return
        startPairing(tv)
    }

    fun pairAgain(tv: SavedTv) = startPairing(DiscoveredTv(tv.id, tv.name, tv.host, tv.port))

    fun rename(tv: SavedTv, name: String) {
        store.updateTv(tv.id) { it.copy(name = name) }
        controller.refreshTv()
    }

    fun forget(tv: SavedTv) {
        store.removeTv(tv.id)
        if (controller.state.value.tv?.id == tv.id) {
            controller.clear()
            backStack.clear()
            backStack += Screen.Devices
        }
    }

    /** Replaces a shortcut of the same name, so picking the TV's own Netflix doesn't leave two. */
    fun addApp(app: AppShortcut) {
        store.setApps(store.apps.value.filterNot { it.link == app.link || it.name.equals(app.name, ignoreCase = true) } + app)
    }

    fun removeApp(app: AppShortcut) = store.setApps(store.apps.value - app)

    override fun onCleared() = endPairing()

    private fun showOnlyRemote() {
        backStack.clear()
        backStack += Screen.Remote
    }

    private fun endPairing() {
        pairingJob?.cancel()
        pairingJob = null
        val open = session ?: return
        session = null
        // Closing a TLS socket writes to the network, which isn't allowed on the main thread.
        Thread(open::close).start()
    }
}
