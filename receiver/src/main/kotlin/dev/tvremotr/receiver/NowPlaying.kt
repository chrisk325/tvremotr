package dev.tvremotr.receiver

import android.content.ComponentName
import android.content.Context
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.graphics.Canvas
import android.media.AudioManager
import android.media.MediaMetadata
import android.media.session.MediaController
import android.media.session.MediaSessionManager
import android.media.session.PlaybackState
import android.os.SystemClock
import android.service.notification.NotificationListenerService
import android.view.KeyEvent
import dev.tvremotr.protocol.MediaCommand
import dev.tvremotr.protocol.TvMessage
import dev.tvremotr.protocol.TvReply
import java.io.ByteArrayOutputStream
import java.util.concurrent.Executors

/**
 * Android only tells apps with notification access what others are playing. This service exists to
 * have that access; it never looks at a notification.
 */
class MediaAccessService : NotificationListenerService() {
    override fun onListenerConnected() = receiver.nowPlaying.useSessions(ComponentName(this, javaClass))
    override fun onListenerDisconnected() = receiver.nowPlaying.useSessions(null)
}

/**
 * Tells phones what's playing. With notification access that includes title, artwork and position;
 * without it, only which app is making sound. Runs on the main thread.
 */
class NowPlaying(private val app: ReceiverApp) {
    private val sessions = app.getSystemService(Context.MEDIA_SESSION_SERVICE) as MediaSessionManager
    private val audio = app.getSystemService(Context.AUDIO_SERVICE) as AudioManager
    private val background = Executors.newSingleThreadExecutor()

    private var access: ComponentName? = null
    private var controllers = emptyList<MediaController>()
    private var current: MediaController? = null

    /** The app that was in front when sound was last heard, for when that's all there is to know. */
    private var audibleApp: String? = null
    private var lastHeard = 0L
    private var wasAudible = false

    @Volatile
    private var message = TvReply.nowPlaying(null)

    @Volatile
    private var artwork: ByteArray? = null

    /** What the artwork in [artwork] belongs to, to avoid preparing the same one twice. */
    private var artworkFor: String? = null

    private val sessionsChanged = MediaSessionManager.OnActiveSessionsChangedListener { follow(it.orEmpty()) }
    private val publish = Runnable { publishNow() }

    private val changes = object : MediaController.Callback() {
        override fun onPlaybackStateChanged(state: PlaybackState?) = publishSoon()
        override fun onMetadataChanged(metadata: MediaMetadata?) = publishSoon()
        override fun onSessionDestroyed() = publishSoon()
    }

    private val listen = object : Runnable {
        override fun run() {
            if (current == null) guess()
            app.main.postDelayed(this, LISTEN_MS)
        }
    }

    init {
        app.main.postDelayed(listen, LISTEN_MS)
    }

    val hasAccess get() = access != null

    fun currentState(): List<ByteArray> = listOfNotNull(message, artwork)

    /** [component] is this app's notification listener while it's connected. */
    fun useSessions(component: ComponentName?) {
        runCatching { sessions.removeOnActiveSessionsChangedListener(sessionsChanged) }
        access = component
        if (component == null) return follow(emptyList())
        try {
            sessions.addOnActiveSessionsChangedListener(sessionsChanged, component, app.main)
            follow(sessions.getActiveSessions(component))
        } catch (_: SecurityException) {
            access = null
        }
    }

    fun control(command: MediaCommand, positionMs: Long) {
        val controls = current?.transportControls
        when (command) {
            MediaCommand.PlayPause -> when {
                controls == null -> key(KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE)
                current?.playbackState?.isPlaying() == true -> controls.pause()
                else -> controls.play()
            }
            MediaCommand.Previous -> controls?.skipToPrevious() ?: key(KeyEvent.KEYCODE_MEDIA_PREVIOUS)
            MediaCommand.Next -> controls?.skipToNext() ?: key(KeyEvent.KEYCODE_MEDIA_NEXT)
            MediaCommand.Seek -> controls?.seekTo(positionMs)
        }
    }

    private fun follow(new: List<MediaController>) {
        controllers.forEach { it.unregisterCallback(changes) }
        controllers = new
        controllers.forEach { it.registerCallback(changes, app.main) }
        publishSoon()
    }

    /** Apps report changes in bursts, for example once per field when a new video starts. */
    private fun publishSoon() {
        app.main.removeCallbacks(publish)
        app.main.postDelayed(publish, SETTLE_MS)
    }

    private fun publishNow() {
        val controller = controllers.firstOrNull { it.playbackState.isPlaying() }
            ?: controllers.firstOrNull { it.packageName == current?.packageName && it.isWorthShowing() }
            ?: controllers.firstOrNull { it.isWorthShowing() }
        current = controller
        if (controller == null) return guess()

        val metadata = controller.metadata
        val state = controller.playbackState
        val appName = nameOf(controller.packageName)
        val title = metadata?.text(MediaMetadata.METADATA_KEY_DISPLAY_TITLE, MediaMetadata.METADATA_KEY_TITLE) ?: appName
        val artist = metadata?.text(
            MediaMetadata.METADATA_KEY_ARTIST, MediaMetadata.METADATA_KEY_DISPLAY_SUBTITLE,
            MediaMetadata.METADATA_KEY_ALBUM_ARTIST, MediaMetadata.METADATA_KEY_ALBUM,
        ).orEmpty()
        send(
            TvMessage.NowPlaying(
                title = title,
                artist = artist,
                app = appName,
                isPlaying = state.isPlaying(),
                positionMs = state.positionNow(),
                durationMs = metadata?.getLong(MediaMetadata.METADATA_KEY_DURATION)?.coerceAtLeast(0) ?: 0,
                canSeek = state != null && state.actions and PlaybackState.ACTION_SEEK_TO != 0L,
            ),
        )
        val picture = metadata?.run {
            getBitmap(MediaMetadata.METADATA_KEY_ART) ?: getBitmap(MediaMetadata.METADATA_KEY_ALBUM_ART)
                ?: getBitmap(MediaMetadata.METADATA_KEY_DISPLAY_ICON)
        }
        sendArtwork("${controller.packageName}|$title|$artist|${picture?.width}", controller.packageName, picture)
    }

    /** For apps that don't describe what they play, or when that's off limits: at least say who is audible. */
    private fun guess() {
        val now = SystemClock.elapsedRealtime()
        val isAudible = audio.isMusicActive
        if (isAudible) {
            // Sound that goes on while someone browses other apps still belongs to the first one.
            if (!wasAudible || audibleApp == null) audibleApp = app.currentApp?.takeIf { it != app.packageName }
            lastHeard = now
        }
        wasAudible = isAudible
        val packageName = audibleApp
        if (packageName == null || now - lastHeard > FORGET_MS) {
            audibleApp = null
            send(null)
            return
        }
        val name = nameOf(packageName)
        send(TvMessage.NowPlaying(name, "", name, isAudible, 0, 0, canSeek = false))
        sendArtwork(packageName, packageName, null)
    }

    private fun send(playing: TvMessage.NowPlaying?) {
        val new = TvReply.nowPlaying(playing)
        if (new.contentEquals(message)) return
        message = new
        if (playing == null) {
            artwork = null
            artworkFor = null
        }
        app.broadcast(new)
    }

    /** Falls back to the app's icon when there's no [picture]. */
    private fun sendArtwork(key: String, packageName: String, picture: Bitmap?) {
        if (key == artworkFor) return
        artworkFor = key
        background.execute {
            val image = runCatching { (picture ?: iconOf(packageName))?.let(::compress) }.getOrNull()
            app.main.post {
                if (key != artworkFor) return@post
                artwork = TvReply.artwork(image ?: ByteArray(0)).also(app::broadcast)
            }
        }
    }

    private fun compress(picture: Bitmap): ByteArray {
        val scale = minOf(1f, ARTWORK_SIZE.toFloat() / maxOf(picture.width, picture.height))
        val small = Bitmap.createScaledBitmap(
            picture, (picture.width * scale).toInt().coerceAtLeast(1), (picture.height * scale).toInt().coerceAtLeast(1), true,
        )
        val format = if (small.hasAlpha()) Bitmap.CompressFormat.PNG else Bitmap.CompressFormat.JPEG
        return ByteArrayOutputStream().also { small.compress(format, 85, it) }.toByteArray()
    }

    private fun iconOf(packageName: String): Bitmap? = try {
        val icon = app.packageManager.getApplicationIcon(packageName)
        val size = 192
        Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888).also {
            icon.setBounds(0, 0, size, size)
            icon.draw(Canvas(it))
        }
    } catch (_: PackageManager.NameNotFoundException) {
        null
    }

    private fun nameOf(packageName: String): String = try {
        app.packageManager.run { getApplicationLabel(getApplicationInfo(packageName, 0)).toString() }
    } catch (_: PackageManager.NameNotFoundException) {
        packageName
    }

    private fun key(code: Int) {
        val now = SystemClock.uptimeMillis()
        audio.dispatchMediaKeyEvent(KeyEvent(now, now, KeyEvent.ACTION_DOWN, code, 0))
        audio.dispatchMediaKeyEvent(KeyEvent(now, now, KeyEvent.ACTION_UP, code, 0))
    }

    private fun MediaController.isWorthShowing() = metadata != null && playbackState?.state.let {
        it == PlaybackState.STATE_PAUSED || it == PlaybackState.STATE_BUFFERING
    }

    private fun PlaybackState?.isPlaying() = this?.state == PlaybackState.STATE_PLAYING

    /** Apps only report a position now and then, along with how fast it moves. */
    private fun PlaybackState?.positionNow(): Long {
        if (this == null || position < 0) return 0
        if (state != PlaybackState.STATE_PLAYING || lastPositionUpdateTime <= 0) return position
        return position + ((SystemClock.elapsedRealtime() - lastPositionUpdateTime) * playbackSpeed).toLong()
    }

    private fun MediaMetadata.text(vararg keys: String) =
        keys.firstNotNullOfOrNull { key -> getText(key)?.toString()?.trim()?.ifEmpty { null } }

    private companion object {
        const val SETTLE_MS = 200L
        const val LISTEN_MS = 2_000L

        /** How long something paused is still shown when there's no telling whether it was closed. */
        const val FORGET_MS = 5 * 60_000L
        const val ARTWORK_SIZE = 512
    }
}
