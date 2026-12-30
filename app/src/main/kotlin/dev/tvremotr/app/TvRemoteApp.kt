package dev.tvremotr.app

import android.app.Application
import android.os.Build
import androidx.lifecycle.DefaultLifecycleObserver
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.ProcessLifecycleOwner
import dev.tvremotr.app.data.MediaSaver
import dev.tvremotr.app.data.TvStore
import dev.tvremotr.app.net.LanNetwork
import dev.tvremotr.app.net.TvDiscovery
import dev.tvremotr.app.remote.TvController
import dev.tvremotr.protocol.Identity
import dev.tvremotr.protocol.TvSocketOpener
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

class TvRemoteApp : Application() {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)

    lateinit var store: TvStore
        private set
    lateinit var lan: LanNetwork
        private set
    lateinit var discovery: TvDiscovery
        private set
    lateinit var opener: TvSocketOpener
        private set
    lateinit var controller: TvController
        private set

    /** What the TV shows while pairing. */
    val phoneName: String get() = Build.MODEL

    override fun onCreate() {
        super.onCreate()
        store = TvStore(this)
        lan = LanNetwork(this)
        discovery = TvDiscovery(this)
        opener = TvSocketOpener(lan::socketFactories) {
            // Kept out of backups: a restored copy would impersonate the old phone.
            Identity.loadOrCreate(noBackupFilesDir, "TV Remotr")
        }
        controller = TvController(scope, store, opener, MediaSaver(this)::open, discovery::tvs)

        store.tvs.value.firstOrNull { it.id == store.lastTvId }?.let(controller::restore)
        ProcessLifecycleOwner.get().lifecycle.addObserver(ForegroundConnection())
        scope.launch {
            lan.available.collect { available ->
                val inUse = ProcessLifecycleOwner.get().lifecycle.currentState.isAtLeast(Lifecycle.State.STARTED)
                if (available && inUse) controller.connect()
            }
        }
    }

    /** Stays connected only while the app is in use, with some grace for quick app switches. */
    private inner class ForegroundConnection : DefaultLifecycleObserver {
        private var goodbye: Job? = null

        override fun onStart(owner: LifecycleOwner) {
            goodbye?.cancel()
            controller.connect()
        }

        override fun onStop(owner: LifecycleOwner) {
            goodbye = scope.launch {
                delay(BACKGROUND_GRACE_MS)
                controller.disconnect()
            }
        }
    }

    private companion object {
        const val BACKGROUND_GRACE_MS = 60_000L
    }
}
