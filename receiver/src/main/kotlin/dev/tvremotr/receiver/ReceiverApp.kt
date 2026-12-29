package dev.tvremotr.receiver

import android.app.Application
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.media.AudioManager
import android.net.nsd.NsdManager
import android.net.nsd.NsdServiceInfo
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import android.widget.Toast
import dev.tvremotr.protocol.Feature
import dev.tvremotr.protocol.Identity
import dev.tvremotr.protocol.KeyDirection
import dev.tvremotr.protocol.REMOTE_PORT
import dev.tvremotr.protocol.TvApp
import dev.tvremotr.protocol.TvBackend
import dev.tvremotr.protocol.TvReply
import dev.tvremotr.protocol.TvServer
import dev.tvremotr.protocol.TvTextField
import dev.tvremotr.protocol.keyFingerprint
import java.io.File
import java.io.IOException
import java.security.cert.X509Certificate
import kotlin.concurrent.thread

enum class ServerStatus {
    Starting,
    Running,

    /** Something else uses the ports, almost certainly Google's own remote service. */
    BuiltInRemote,
}

/** What the setup screen and the overlay show. */
data class ReceiverState(
    val status: ServerStatus = ServerStatus.Starting,
    val code: String? = null,
    val phoneName: String = "",
    val phones: Int = 0,
)

/**
 * Runs the server for as long as the process lives. Android keeps that alive, and starts it on
 * boot, because the accessibility and keyboard services are bound by the system.
 */
class ReceiverApp : Application(), TvBackend {
    private val main = Handler(Looper.getMainLooper())
    private val listeners = mutableSetOf<(ReceiverState) -> Unit>()
    private lateinit var phoneDir: File
    private lateinit var input: InputRouter
    private var server: TvServer? = null
    private var fieldCounter = 0

    var state = ReceiverState()
        private set

    /** The app in front, as far as the accessibility service can tell. */
    @Volatile
    private var currentApp: String? = null

    val deviceName: String
        get() = Settings.Global.getString(contentResolver, "device_name")?.takeIf { it.isNotBlank() } ?: Build.MODEL

    override val features = Feature.PING or Feature.KEY or Feature.IME or Feature.POWER or Feature.VOLUME or
        Feature.APP_LINK or Feature.APP_LIST
    override val model: String get() = Build.MODEL
    override val vendor: String get() = Build.MANUFACTURER

    override fun onCreate() {
        super.onCreate()
        phoneDir = File(filesDir, "phones").apply { mkdirs() }
        input = InputRouter(this)
        update { it.copy(phones = pairedCount()) }
        @Suppress("UnspecifiedRegisterReceiverFlag") // A protected system broadcast.
        registerReceiver(VolumeListener(), IntentFilter(VOLUME_CHANGED))
        startServer()
    }

    /** Starts listening; also used to try again after the ports were taken. */
    fun startServer() {
        if (server != null) return
        update { it.copy(status = ServerStatus.Starting) }
        // Creating the key takes seconds on slow boxes.
        thread {
            val candidate = TvServer(Identity.loadOrCreate(File(filesDir, "identity"), "TV Remotr Receiver"), this)
            val started = try {
                candidate.start()
                true
            } catch (_: IOException) {
                false
            }
            main.post {
                if (started) {
                    server = candidate
                    advertise()
                }
                update { it.copy(status = if (started) ServerStatus.Running else ServerStatus.BuiltInRemote) }
            }
        }
    }

    fun observe(listener: (ReceiverState) -> Unit) {
        listeners += listener
        listener(state)
    }

    fun stopObserving(listener: (ReceiverState) -> Unit) {
        listeners -= listener
    }

    fun forgetPhones() {
        phoneDir.listFiles()?.forEach { it.delete() }
        server?.disconnectPhones()
        update { it.copy(phones = 0) }
    }

    fun onAppInFront(packageName: String) {
        if (packageName == currentApp) return
        currentApp = packageName
        server?.broadcast(TvReply.appFocus(packageName))
    }

    /** Asks phones to open their keyboard for the field that was just selected. */
    fun onTextFieldFocused(value: String, label: String) {
        server?.broadcast(TvReply.showKeyboard(TvTextField(++fieldCounter, value, label)))
    }

    override fun isPaired(phone: X509Certificate): Boolean {
        val file = phoneFile(phone)
        return file.exists() && file.readBytes().contentEquals(phone.encoded)
    }

    override fun onPairingStarted(code: String, phoneName: String) {
        main.post {
            update { it.copy(code = code, phoneName = phoneName) }
            // Normally the setup screen or the accessibility overlay shows the code.
            if (!SetupActivity.isVisible && RemoteAccessibilityService.instance == null) {
                Toast.makeText(this, "Pairing code: $code", Toast.LENGTH_LONG).show()
            }
        }
    }

    override fun onPairingEnded(phone: X509Certificate?) {
        phone?.let { phoneFile(it).writeBytes(it.encoded) }
        val count = pairedCount()
        main.post { update { it.copy(code = null, phones = count) } }
    }

    override fun currentState(): List<ByteArray> = listOfNotNull(volumeMessage(), currentApp?.let(TvReply::appFocus))

    override fun installedApps(): List<TvApp> =
        listOf(Intent.CATEGORY_LEANBACK_LAUNCHER, Intent.CATEGORY_LAUNCHER)
            .flatMap { packageManager.queryIntentActivities(Intent(Intent.ACTION_MAIN).addCategory(it), 0) }
            .distinctBy { it.activityInfo.packageName }
            .filter { it.activityInfo.packageName != packageName }
            .map { TvApp(it.activityInfo.packageName, it.activityInfo.applicationInfo.loadLabel(packageManager).toString()) }
            .sortedBy { it.name.lowercase() }

    override fun onKey(code: Int, direction: KeyDirection) {
        main.post { input.onKey(code, direction) }
    }

    override fun onText(text: String) {
        main.post { input.type(text) }
    }

    override fun onLaunch(link: String) {
        main.post { input.launch(link) }
    }

    private fun update(change: (ReceiverState) -> ReceiverState) {
        state = change(state)
        listeners.toList().forEach { it(state) }
    }

    private fun pairedCount() = phoneDir.list()?.size ?: 0

    private fun phoneFile(phone: X509Certificate) = File(phoneDir, phone.keyFingerprint())

    private fun volumeMessage(): ByteArray {
        val audio = getSystemService(Context.AUDIO_SERVICE) as AudioManager
        val level = audio.getStreamVolume(AudioManager.STREAM_MUSIC)
        val muted = if (Build.VERSION.SDK_INT >= 23) audio.isStreamMute(AudioManager.STREAM_MUSIC) else level == 0
        return TvReply.volume(level, audio.getStreamMaxVolume(AudioManager.STREAM_MUSIC), muted)
    }

    private fun advertise() {
        val service = NsdServiceInfo().apply {
            serviceName = deviceName
            serviceType = "_androidtvremote2._tcp"
            port = REMOTE_PORT
        }
        val listener = object : NsdManager.RegistrationListener {
            override fun onServiceRegistered(info: NsdServiceInfo) = Unit
            override fun onServiceUnregistered(info: NsdServiceInfo) = Unit
            override fun onUnregistrationFailed(info: NsdServiceInfo, errorCode: Int) = Unit
            override fun onRegistrationFailed(info: NsdServiceInfo, errorCode: Int) = Unit
        }
        (getSystemService(Context.NSD_SERVICE) as NsdManager)
            .registerService(service, NsdManager.PROTOCOL_DNS_SD, listener)
    }

    private inner class VolumeListener : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) {
            server?.broadcast(volumeMessage())
        }
    }

    private companion object {
        const val VOLUME_CHANGED = "android.media.VOLUME_CHANGED_ACTION"
    }
}

val Context.receiver: ReceiverApp get() = applicationContext as ReceiverApp
