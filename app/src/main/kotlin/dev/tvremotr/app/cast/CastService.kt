package dev.tvremotr.app.cast

import android.Manifest
import android.app.Activity
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.content.pm.ServiceInfo
import android.content.res.Configuration
import android.hardware.display.DisplayManager
import android.media.projection.MediaProjection
import android.media.projection.MediaProjectionManager
import android.os.Build
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.util.DisplayMetrics
import android.view.Display
import androidx.core.app.ServiceCompat
import androidx.core.content.ContextCompat
import androidx.core.content.IntentCompat
import dev.tvremotr.app.MainActivity
import dev.tvremotr.app.R
import dev.tvremotr.app.TvRemoteApp
import dev.tvremotr.protocol.CastLink
import java.io.IOException
import kotlin.concurrent.thread
import kotlinx.coroutines.channels.BufferOverflow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow

enum class CastState { Off, Starting, On }

enum class CastProblem { CantStart, Ended }

/** Shows this phone's screen on the TV. A foreground service, so it goes on while other apps are open. */
class CastService : Service() {
    private val handler = Handler(Looper.getMainLooper())
    private var projection: MediaProjection? = null
    private var session: CastSession? = null
    private var destroyed = false

    private val projectionEnded = object : MediaProjection.Callback() {
        override fun onStop() = stopSelf()
    }

    /** Apps can turn the screen by themselves, which this service's configuration doesn't always show. */
    private val screenChanges = object : DisplayManager.DisplayListener {
        override fun onDisplayAdded(displayId: Int) = Unit
        override fun onDisplayRemoved(displayId: Int) = Unit
        override fun onDisplayChanged(displayId: Int) {
            if (displayId == Display.DEFAULT_DISPLAY) showScreen()
        }
    }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == ACTION_STOP) {
            stopSelf()
            return START_NOT_STICKY
        }
        if (projection != null) return START_NOT_STICKY
        try {
            goToForeground()
            val permission = intent?.let { IntentCompat.getParcelableExtra(it, EXTRA_PERMISSION, Intent::class.java) }
                ?: throw IOException("No permission")
            val manager = getSystemService(MediaProjectionManager::class.java)
            val projection = manager.getMediaProjection(Activity.RESULT_OK, permission)
                ?: throw IOException("No projection")
            this.projection = projection
            projection.registerCallback(projectionEnded, handler)
            connect(projection)
        } catch (_: Exception) {
            // Phones differ in what they refuse; what matters is that the user hears about it.
            fail(CastProblem.CantStart)
        }
        return START_NOT_STICKY
    }

    override fun onDestroy() {
        destroyed = true
        getSystemService(DisplayManager::class.java).unregisterDisplayListener(screenChanges)
        session?.stop()
        session = null
        projection?.run {
            unregisterCallback(projectionEnded)
            stop()
        }
        projection = null
        _state.value = CastState.Off
        super.onDestroy()
    }

    override fun onConfigurationChanged(newConfig: Configuration) {
        super.onConfigurationChanged(newConfig)
        showScreen()
    }

    private fun connect(projection: MediaProjection) {
        val app = application as TvRemoteApp
        val tv = app.controller.state.value.tv ?: throw IOException("No TV")
        thread {
            val link = try {
                CastLink.open(app.opener, tv.host, tv.port, tv.fingerprint)
            } catch (_: IOException) {
                null
            }
            handler.post {
                when {
                    destroyed -> thread { link?.close() }
                    link == null -> fail(CastProblem.CantStart)
                    else -> begin(projection, link)
                }
            }
        }
    }

    private fun begin(projection: MediaProjection, link: CastLink) {
        try {
            session = CastSession(projection, link, canCaptureSound(this)) { fail(CastProblem.Ended) }
            showScreen()
            getSystemService(DisplayManager::class.java).registerDisplayListener(screenChanges, handler)
            _state.value = CastState.On
        } catch (_: Exception) {
            fail(CastProblem.CantStart)
        }
    }

    private fun showScreen() {
        val session = session ?: return
        val metrics = DisplayMetrics()
        @Suppress("DEPRECATION") // Still the simplest way to the full size from a service.
        getSystemService(DisplayManager::class.java).getDisplay(Display.DEFAULT_DISPLAY).getRealMetrics(metrics)
        try {
            session.show(metrics.widthPixels, metrics.heightPixels, metrics.densityDpi)
        } catch (_: RuntimeException) {
            fail(CastProblem.CantStart)
        }
    }

    private fun fail(problem: CastProblem) {
        if (destroyed) return
        _problems.tryEmit(problem)
        stopSelf()
    }

    private fun goToForeground() {
        val channel = NotificationChannel(CHANNEL, "Casting", NotificationManager.IMPORTANCE_LOW)
        getSystemService(NotificationManager::class.java).createNotificationChannel(channel)
        val open = PendingIntent.getActivity(this, 0, Intent(this, MainActivity::class.java), PendingIntent.FLAG_IMMUTABLE)
        val stop = PendingIntent.getService(
            this, 1, Intent(this, CastService::class.java).setAction(ACTION_STOP), PendingIntent.FLAG_IMMUTABLE,
        )
        val notification = Notification.Builder(this, CHANNEL)
            .setSmallIcon(R.drawable.ic_cast)
            .setContentTitle("Your phone is on the TV")
            .setContentIntent(open)
            .addAction(Notification.Action.Builder(null, "Stop", stop).build())
            .setOngoing(true)
            .build()
        val screen = if (Build.VERSION.SDK_INT >= 29) ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PROJECTION else 0
        if (Build.VERSION.SDK_INT >= 30 && canCaptureSound(this)) {
            try {
                val withSound = screen or ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE
                ServiceCompat.startForeground(this, NOTIFICATION, notification, withSound)
                return
            } catch (_: SecurityException) {
                // Not allowed right now; the picture still works without it.
            }
        }
        ServiceCompat.startForeground(this, NOTIFICATION, notification, screen)
    }

    companion object {
        private val _state = MutableStateFlow(CastState.Off)
        val state: StateFlow<CastState> = _state.asStateFlow()

        private val _problems =
            MutableSharedFlow<CastProblem>(extraBufferCapacity = 1, onBufferOverflow = BufferOverflow.DROP_OLDEST)
        val problems: SharedFlow<CastProblem> = _problems.asSharedFlow()

        /** [permission] is what Android returned for its screen capture question. */
        fun start(context: Context, permission: Intent) {
            _state.value = CastState.Starting
            val intent = Intent(context, CastService::class.java).putExtra(EXTRA_PERMISSION, permission)
            ContextCompat.startForegroundService(context, intent)
        }

        fun stop(context: Context) {
            context.stopService(Intent(context, CastService::class.java))
        }

        fun canCaptureSound(context: Context) = Build.VERSION.SDK_INT >= 29 &&
            ContextCompat.checkSelfPermission(context, Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED

        private const val ACTION_STOP = "stop"
        private const val EXTRA_PERMISSION = "permission"
        private const val CHANNEL = "cast"
        private const val NOTIFICATION = 1
    }
}
