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
import dev.tvremotr.app.protocol.PairingSession
import dev.tvremotr.app.protocol.WrongCodeException
import java.io.IOException
import java.net.ConnectException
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
            store.updateTv(tv.id) { it.copy(host = tv.host) }
            use(saved.copy(host = tv.host))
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
                    val opened = PairingSession.start(app.opener, tv.host, app.phoneName)
                    if (!isActive) opened.close()
                    opened
                }
                pairing = PairingState.EnterCode()
            } catch (e: ConnectException) {
                pairing = PairingState.Failed(
                    "${tv.name} answered, but isn't accepting remotes. Check that it runs Android TV or Google TV.",
                )
            } catch (e: IOException) {
                pairing = PairingState.Failed(
                    "Couldn't reach ${tv.name}. Make sure it's on and connected to the same network as this phone.",
                )
            }
        }
    }

    fun submitCode(code: String) {
        val tv = pairingTv ?: return
        val session = session ?: return
        val attempts = (pairing as? PairingState.EnterCode ?: return).wrongAttempts
        pairing = PairingState.Verifying
        pairingJob = viewModelScope.launch {
            try {
                withContext(Dispatchers.IO) { session.finish(code) }
                val name = store.tvs.value.firstOrNull { it.id == tv.id }?.name ?: tv.name
                val saved = SavedTv(id = tv.id, name = name, host = tv.host)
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

    fun pairAgain(tv: SavedTv) = startPairing(DiscoveredTv(tv.id, tv.name, tv.host))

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

    fun addApp(app: AppShortcut) {
        store.setApps(store.apps.value.filterNot { it.link == app.link } + app)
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
