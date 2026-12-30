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
    private var reader: ImageReader? = null

    private val projectionEnded = object : MediaProjection.Callback() {
        /** Android ends captures itself, for example when the screen turns off. */
        override fun onStop() = if (recorder != null) finishRecording() else release()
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
        if (recorder != null) finishRecording()
        if (instance === this) instance = null
        super.onDestroy()
    }

    fun finishRecording() {
        val recorder = recorder ?: return
        this.recorder = null
        val complete = try {
            recorder.stop()
            true
        } catch (_: RuntimeException) {
            false // Stopped before the first frame, so there's no usable file.
        }
        recorder.release()
        release()
        if (complete) receiver.capture.onRecordingFinished() else receiver.capture.onFailed()
    }

    private fun record(projection: MediaProjection) {
        val screen = screenSize()
        // Not every box can encode at full resolution.
        val (recorder, size) = prepareRecorder(fit(screen, 1920)) ?: prepareRecorder(fit(screen, 1280))
            ?: throw IOException("No working encoder")
        display = mirror(projection, size, recorder.surface)
        recorder.start()
        this.recorder = recorder
        receiver.capture.onRecordingStarted()
    }

    private fun prepareRecorder(size: Size): Pair<MediaRecorder, Size>? {
        @Suppress("DEPRECATION")
        val recorder = if (Build.VERSION.SDK_INT >= 31) MediaRecorder(this) else MediaRecorder()
        return try {
            val output = receiver.capture.unfinishedRecording
            recorder.setVideoSource(MediaRecorder.VideoSource.SURFACE)
            recorder.setOutputFormat(MediaRecorder.OutputFormat.MPEG_4)
            recorder.setVideoEncoder(MediaRecorder.VideoEncoder.H264)
            recorder.setVideoSize(size.width, size.height)
            recorder.setVideoFrameRate(30)
            recorder.setVideoEncodingBitRate(if (maxOf(size.width, size.height) > 1280) 8_000_000 else 4_000_000)
            // Leave the TV some storage. The size is sent as a 32-bit number, hence the upper limit.
            recorder.setMaxFileSize((filesDir.usableSpace / 2).coerceIn(1_000_000, 1_900_000_000))
            recorder.setOutputFile(output.path)
            recorder.setOnInfoListener { _, what, _ ->
                if (what == MediaRecorder.MEDIA_RECORDER_INFO_MAX_FILESIZE_REACHED) finishRecording()
            }
            recorder.setOnErrorListener { _, _, _ -> finishRecording() }
            recorder.prepare()
            recorder to size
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
        if (Build.VERSION.SDK_INT >= 29) {
            startForeground(NOTIFICATION, notification, ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PROJECTION)
        } else {
            startForeground(NOTIFICATION, notification)
        }
    }

    private fun release() {
        display?.release()
        display = null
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
