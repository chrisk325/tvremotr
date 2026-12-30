package dev.tvremotr.receiver

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.Service
import android.content.Intent
import android.content.pm.ServiceInfo
import android.graphics.Bitmap
import android.graphics.PixelFormat
import android.hardware.display.DisplayManager
import android.hardware.display.VirtualDisplay
import android.media.Image
import android.media.ImageReader
import android.media.MediaCodecList
import android.media.MediaFormat
import android.media.MediaRecorder
import android.media.projection.MediaProjection
import android.media.projection.MediaProjectionManager
import android.os.Build
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.util.DisplayMetrics
import android.view.Surface
import android.view.WindowManager
import java.io.IOException

/** Captures the screen once Android allowed it, which requires a foreground service. */
class CaptureService : Service() {
    private val handler = Handler(Looper.getMainLooper())
    private var projection: MediaProjection? = null
    private var display: VirtualDisplay? = null
    private var recorder: MediaRecorder? = null
    private var warper: ScreenWarper? = null
    private var recording = false
    private var sound: SoundRecorder? = null
    private var reader: ImageReader? = null

    private val projectionEnded = object : MediaProjection.Callback() {
        /** Android ends captures itself, for example when the screen turns off. */
        override fun onStop() {
            if (recording) {
                finishRecording()
            } else {
                release()
                receiver.capture.onFailed()
            }
        }
    }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        instance = this
        showNotification()
        if (intent == null || projection != null) return START_NOT_STICKY
        try {
            val manager = getSystemService(MEDIA_PROJECTION_SERVICE) as MediaProjectionManager
            @Suppress("DEPRECATION")
            val data = intent.getParcelableExtra<Intent>(EXTRA_DATA) ?: throw IOException("No permission")
            val projection = manager.getMediaProjection(intent.getIntExtra(EXTRA_RESULT, 0), data)
                ?: throw IOException("No projection")
            this.projection = projection
            projection.registerCallback(projectionEnded, handler)
            if (intent.getIntExtra(EXTRA_MODE, 0) == MODE_RECORD) record(projection) else screenshot(projection)
        } catch (e: Exception) {
            // Encoders and vendors fail in every way imaginable; the phone just needs to hear about it.
            release()
            receiver.capture.onFailed()
        }
        return START_NOT_STICKY
    }

    override fun onDestroy() {
        if (recording) finishRecording()
        if (instance === this) instance = null
        super.onDestroy()
    }

    fun finishRecording() {
        val recorder = recorder?.takeIf { recording } ?: return
        recording = false
        this.recorder = null
        // Nothing may draw into the encoder's surface once it stops.
        val videoStart = warper?.firstFrame ?: 0L
        val sound = sound.also { this.sound = null }
        sound?.stop()
        closeWarper()
        val complete = try {
            recorder.stop()
            true
        } catch (_: RuntimeException) {
            false // Stopped before the first frame, so there's no usable file.
        }
        recorder.release()
        release()
        if (complete) {
            receiver.capture.onRecordingFinished(sound, videoStart)
        } else {
            sound?.discard()
            receiver.capture.onFailed()
        }
    }

    /**
     * The screen passes through a [ScreenWarper] on its way to the encoder. While the permission
     * screen still shows plain white, that measures how a projector bends the picture.
     */
    private fun record(projection: MediaProjection) {
        val screen = screenSize()
        // 720p, because full HD is too much for the chips in most boxes and projectors.
        val hd = fit(screen, 1280)
        val options = listOf(hd to 60, hd to 30, fit(screen, 960) to 30)
            .filter { (size, fps) -> fps == 30 || receiver.capture.canRecord60 && encoderSupports(size, fps) }
        val (recorder, option) = options.firstNotNullOfOrNull { option ->
            prepareRecorder(option.first, option.second)?.let { it to option }
        } ?: throw IOException("No working encoder")
        val (size, fps) = option
        this.recorder = recorder
        val warper = ScreenWarper(size.width, size.height, fps, recorder.surface).also { this.warper = it }
        warper.open(
            onReady = { input ->
                handler.post {
                    guarded(warper) {
                        display = mirror(projection, size, input)
                        warper.measure { quad -> handler.post { guarded(warper) { startRecording(warper, recorder, fps, quad) } } }
                    }
                }
            },
            onError = { handler.post { guarded(warper) { throw IOException("No graphics support") } } },
        )
    }

    private fun startRecording(warper: ScreenWarper, recorder: MediaRecorder, fps: Int, measured: Quad?) {
        val quad = measured ?: Quad.WHOLE
        receiver.capture.pictureShape = quad
        CapturePermissionActivity.closeWhiteScreen()
        // Give the app underneath a moment to come back, so the video doesn't start with the white screen.
        handler.postDelayed({
            guarded(warper) {
                try {
                    recorder.start()
                } catch (e: RuntimeException) {
                    // Some encoders promise 60 and only fail here. Don't fall for it twice.
                    if (fps == 60) receiver.capture.canRecord60 = false
                    throw e
                }
                recording = true
                sound = startSound()
                warper.start(if (quad.isWholeFrame) Quad.WHOLE else quad.inset(0.004f))
                receiver.capture.onRecordingStarted()
            }
        }, 500)
    }

    /** Runs a step of starting [owner]'s recording, unless that was called off in the meantime. */
    private fun guarded(owner: ScreenWarper, step: () -> Unit) {
        if (warper !== owner) return
        try {
            step()
        } catch (_: Exception) {
            release()
            receiver.capture.onFailed()
        }
    }

    /** Null when the sound can't be recorded, which is no reason to give up on the video. */
    private fun startSound(): SoundRecorder? {
        if (!SetupActivity.canRecordSound(this)) return null
        val projection = projection ?: return null
        return SoundRecorder(receiver.capture.unfinishedSound).takeIf { it.start(projection) }
    }

    private fun closeWarper() {
        display?.release()
        display = null
        warper?.close()
        warper = null
    }

    private fun encoderSupports(size: Size, fps: Int): Boolean = try {
        MediaCodecList(MediaCodecList.REGULAR_CODECS).codecInfos.any { codec ->
            codec.isEncoder && MediaFormat.MIMETYPE_VIDEO_AVC in codec.supportedTypes &&
                // Software encoders claim a lot but would choke a TV's processor.
                !codec.name.startsWith("OMX.google.") && !codec.name.startsWith("c2.android.") &&
                codec.getCapabilitiesForType(MediaFormat.MIMETYPE_VIDEO_AVC).videoCapabilities
                    ?.areSizeAndRateSupported(size.width, size.height, fps.toDouble()) == true
        }
    } catch (_: RuntimeException) {
        false
    }

    private fun prepareRecorder(size: Size, fps: Int): MediaRecorder? {
        @Suppress("DEPRECATION")
        val recorder = if (Build.VERSION.SDK_INT >= 31) MediaRecorder(this) else MediaRecorder()
        return try {
            val output = receiver.capture.unfinishedRecording
            recorder.setVideoSource(MediaRecorder.VideoSource.SURFACE)
            recorder.setOutputFormat(MediaRecorder.OutputFormat.MPEG_4)
            recorder.setVideoEncoder(MediaRecorder.VideoEncoder.H264)
            recorder.setVideoSize(size.width, size.height)
            recorder.setVideoFrameRate(fps)
            recorder.setVideoEncodingBitRate(if (fps == 60) 10_000_000 else 6_000_000)
            // Leave the TV some storage; adding the sound takes a second copy. The size is sent as a 32-bit number, hence the upper limit.
            recorder.setMaxFileSize((filesDir.usableSpace / 3).coerceIn(1_000_000, 1_900_000_000))
            recorder.setOutputFile(output.path)
            recorder.setOnInfoListener { _, what, _ ->
                if (what == MediaRecorder.MEDIA_RECORDER_INFO_MAX_FILESIZE_REACHED) finishRecording()
            }
            recorder.setOnErrorListener { _, _, _ -> finishRecording() }
            recorder.prepare()
            recorder
        } catch (_: Exception) {
            recorder.release()
            null
        }
    }

    private fun screenshot(projection: MediaProjection) {
        val size = screenSize()
        val reader = ImageReader.newInstance(size.width, size.height, PixelFormat.RGBA_8888, 2)
        this.reader = reader
        // Skip what's left of the permission dialog.
        var tries = 0
        fun grab() {
            if (this.reader == null) return
            val bitmap = reader.acquireLatestImage()?.use { it.toBitmap() }
            if (bitmap != null) {
                release()
                receiver.capture.onScreenshot(bitmap)
            } else if (++tries < 20) {
                handler.postDelayed(::grab, 200)
            } else {
                release()
                receiver.capture.onFailed()
            }
        }
        handler.postDelayed({
            if (this.projection == null) return@postDelayed
            display = mirror(projection, size, reader.surface)
            handler.postDelayed(::grab, 300)
        }, 700)
    }

    private fun Image.toBitmap(): Bitmap {
        val plane = planes[0]
        // Rows can be padded, so read the padding too and cut it off afterwards.
        val paddedWidth = plane.rowStride / plane.pixelStride
        val padded = Bitmap.createBitmap(paddedWidth, height, Bitmap.Config.ARGB_8888)
        padded.copyPixelsFromBuffer(plane.buffer)
        return if (paddedWidth == width) padded else Bitmap.createBitmap(padded, 0, 0, width, height)
    }

    private fun mirror(projection: MediaProjection, size: Size, surface: Surface) = projection.createVirtualDisplay(
        "TV Remotr", size.width, size.height, resources.displayMetrics.densityDpi,
        DisplayManager.VIRTUAL_DISPLAY_FLAG_AUTO_MIRROR, surface, null, handler,
    )

    private fun screenSize(): Size {
        val metrics = DisplayMetrics()
        @Suppress("DEPRECATION") // The replacement needs API 30.
        (getSystemService(WINDOW_SERVICE) as WindowManager).defaultDisplay.getRealMetrics(metrics)
        return Size(metrics.widthPixels, metrics.heightPixels)
    }

    /** Scales [screen] down to at most [longest], in the even numbers encoders want. */
    private fun fit(screen: Size, longest: Int): Size {
        val scale = minOf(1f, longest.toFloat() / maxOf(screen.width, screen.height))
        return Size((screen.width * scale).toInt() / 2 * 2, (screen.height * scale).toInt() / 2 * 2)
    }

    private fun showNotification() {
        val builder = if (Build.VERSION.SDK_INT >= 26) {
            val channel = NotificationChannel(CHANNEL, "Screen capture", NotificationManager.IMPORTANCE_LOW)
            (getSystemService(NOTIFICATION_SERVICE) as NotificationManager).createNotificationChannel(channel)
            Notification.Builder(this, CHANNEL)
        } else {
            @Suppress("DEPRECATION")
            Notification.Builder(this)
        }
        val notification = builder.setSmallIcon(R.drawable.ic_screen_record)
            .setContentTitle("Capturing the screen for your phone")
            .setOngoing(true)
            .build()
        if (Build.VERSION.SDK_INT >= 30 && SetupActivity.canRecordSound(this)) {
            val types = ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PROJECTION or ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE
            try {
                startForeground(NOTIFICATION, notification, types)
                return
            } catch (_: SecurityException) {
                // Not allowed right now; the video still works without it.
            }
        }
        if (Build.VERSION.SDK_INT >= 29) {
            startForeground(NOTIFICATION, notification, ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PROJECTION)
        } else {
            startForeground(NOTIFICATION, notification)
        }
    }

    private fun release() {
        CapturePermissionActivity.closeWhiteScreen()
        closeWarper()
        recorder?.release()
        recorder = null
        sound?.discard()
        sound = null
        recording = false
        reader?.close()
        reader = null
        projection?.let {
            projection = null
            it.unregisterCallback(projectionEnded)
            it.stop()
        }
        if (instance === this) instance = null
        @Suppress("DEPRECATION")
        stopForeground(true)
        stopSelf()
    }

    private class Size(val width: Int, val height: Int)

    companion object {
        const val EXTRA_MODE = "mode"
        const val EXTRA_RESULT = "result"
        const val EXTRA_DATA = "data"
        const val MODE_RECORD = 1
        const val MODE_SCREENSHOT = 2

        /** The running capture, if any. */
        var instance: CaptureService? = null
            private set

        private const val CHANNEL = "capture"
        private const val NOTIFICATION = 1
    }
}
