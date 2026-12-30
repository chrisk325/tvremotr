package dev.tvremotr.receiver

import android.accessibilityservice.AccessibilityService
import android.annotation.TargetApi
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Matrix
import android.graphics.Paint
import android.os.Build
import android.os.SystemClock
import android.view.Display
import dev.tvremotr.protocol.CaptureAction
import dev.tvremotr.protocol.CaptureState
import dev.tvremotr.protocol.MediaKind
import dev.tvremotr.protocol.PhoneChannel
import dev.tvremotr.protocol.TvReply
import dev.tvremotr.protocol.sendMedia
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.IOException
import kotlin.concurrent.thread

/**
 * Handles screenshots and recordings. A finished recording stays here until a phone confirms it
 * has it, so nothing is lost when a phone disconnects. Runs on the main thread.
 */
class ScreenCapture(private val app: ReceiverApp) {
    private val recording = File(app.filesDir, "recording.mp4")

    /** Where a recording is written while it runs; what a crash leaves behind is useless. */
    val unfinishedRecording = File(app.filesDir, "recording.tmp").apply { delete() }
    val unfinishedSound = File(app.filesDir, "sound.tmp").apply { delete() }
    private val merged = File(app.filesDir, "merged.tmp").apply { delete() }

    /** While sound and video are put together, which takes a few seconds, nothing new can start. */
    private var merging = false

    /** How the picture was bent during the last recording, or null if it never was measured. */
    var pictureShape: Quad?
        get() = Quad.parse(prefs.getString(KEY_SHAPE, null))
        set(value) = prefs.edit().putString(KEY_SHAPE, value?.toString()).apply()

    /** Turned off when this device's encoder turns out not to manage 60 frames per second. */
    var canRecord60: Boolean
        get() = prefs.getBoolean(KEY_60, true)
        set(value) = prefs.edit().putBoolean(KEY_60, value).apply()

    private val prefs get() = app.getSharedPreferences("capture", Context.MODE_PRIVATE)

    private var state = if (recording.exists()) CaptureState.Ready else CaptureState.Idle
    private var recordingSince = 0L
    private val giveUp = Runnable { if (state == CaptureState.Asking) onDenied() }

    /** The phone waiting for a screenshot that needs permission on the TV first. */
    private var screenshotFor: PhoneChannel? = null

    fun status(): ByteArray = TvReply.capture(
        state,
        if (state == CaptureState.Recording) ((SystemClock.elapsedRealtime() - recordingSince) / 1_000).toInt() else 0,
    )

    fun handle(action: CaptureAction, phone: PhoneChannel) {
        when (action) {
            CaptureAction.Screenshot -> screenshot(phone)
            CaptureAction.StartRecording ->
                // A phone that missed the news gets the current state instead of a second recording.
                if (state == CaptureState.Idle && !merging) ask(CaptureService.MODE_RECORD) else phone.send(status())
            CaptureAction.StopRecording ->
                CaptureService.instance?.finishRecording() ?: phone.send(status())
            CaptureAction.FetchRecording -> sendRecording(phone)
            CaptureAction.ConfirmRecording -> if (state == CaptureState.Ready) {
                recording.delete()
                change(CaptureState.Idle)
            }
        }
    }

    fun onDenied() {
        screenshotFor = null
        app.broadcast(TvReply.capture(CaptureState.Denied))
        settle()
    }

    fun onFailed() {
        screenshotFor?.send(TvReply.capture(CaptureState.Failed)) ?: app.broadcast(TvReply.capture(CaptureState.Failed))
        screenshotFor = null
        settle()
    }

    fun onRecordingStarted() {
        recordingSince = SystemClock.elapsedRealtime()
        change(CaptureState.Recording)
    }

    /** [sound] was recorded alongside, if it could be; [videoStart] lines the two up. */
    fun onRecordingFinished(sound: SoundRecorder?, videoStart: Long) {
        if (sound == null) {
            keep(unfinishedRecording)
            return
        }
        merging = true
        change(CaptureState.Idle)
        thread {
            val complete = sound.mergeInto(merged, unfinishedRecording, videoStart)
            app.main.post {
                merging = false
                keep(if (complete) merged else unfinishedRecording)
                unfinishedRecording.delete()
                merged.delete()
            }
        }
    }

    private fun keep(file: File) {
        recording.delete()
        if (file.renameTo(recording)) change(CaptureState.Ready) else onFailed()
    }

    fun onScreenshot(bitmap: Bitmap) {
        val phone = screenshotFor
        screenshotFor = null
        settle()
        if (phone != null) send(bitmap, phone)
    }

    private fun screenshot(phone: PhoneChannel) {
        val service = RemoteAccessibilityService.instance
        if (Build.VERSION.SDK_INT >= 30 && service != null) {
            screenshotSilently(service, phone)
        } else if (state == CaptureState.Idle && !merging) {
            screenshotFor = phone
            ask(CaptureService.MODE_SCREENSHOT)
        } else {
            phone.send(TvReply.capture(CaptureState.Failed))
            phone.send(status())
        }
    }

    /** Since Android 11 the accessibility service can do this without asking every time. */
    @TargetApi(30)
    private fun screenshotSilently(service: AccessibilityService, phone: PhoneChannel) {
        service.takeScreenshot(
            Display.DEFAULT_DISPLAY, app.mainExecutor,
            object : AccessibilityService.TakeScreenshotCallback {
                override fun onSuccess(result: AccessibilityService.ScreenshotResult) {
                    val bitmap = result.hardwareBuffer.use { buffer ->
                        // The copy leaves graphics memory, which is released right after.
                        Bitmap.wrapHardwareBuffer(buffer, result.colorSpace)?.copy(Bitmap.Config.ARGB_8888, false)
                    }
                    if (bitmap != null) send(bitmap, phone) else onFailure(AccessibilityService.ERROR_TAKE_SCREENSHOT_INTERNAL_ERROR)
                }

                override fun onFailure(errorCode: Int) = phone.send(TvReply.capture(CaptureState.Failed))
            },
        )
    }

    private fun send(bitmap: Bitmap, phone: PhoneChannel) {
        val shape = pictureShape
        thread {
            val straight = if (shape != null) straighten(bitmap, shape) else bitmap
            val png = ByteArrayOutputStream().also { straight.compress(Bitmap.CompressFormat.PNG, 100, it) }.toByteArray()
            try {
                phone.sendMedia(MediaKind.Image, png.size, png.inputStream())
            } catch (_: IOException) {
                // The phone is gone; it can ask again.
            }
        }
    }

    /**
     * Straightens a screenshot if it's bent like the last recording was, which shows in everything
     * outside that shape being pure black.
     */
    private fun straighten(bitmap: Bitmap, shape: Quad): Bitmap {
        if (shape.isWholeFrame) return bitmap
        val width = bitmap.width
        val height = bitmap.height
        for (row in 0 until 90) for (column in 0 until 160) {
            val x = (column + 0.5f) / 160
            val y = (row + 0.5f) / 90
            if (!shape.isOutside(x, y, 0.01f)) continue
            val pixel = bitmap.getPixel((x * width).toInt(), (y * height).toInt())
            if (maxOf(Color.red(pixel), Color.green(pixel), Color.blue(pixel)) > 12) return bitmap
        }
        val from = shape.inset(0.004f).points
        val source = FloatArray(8) { from[it] * if (it % 2 == 0) width else height }
        val target = FloatArray(8) { Quad.WHOLE.points[it] * if (it % 2 == 0) width else height }
        val matrix = Matrix().apply { setPolyToPoly(source, 0, target, 0, 4) }
        val straight = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
        Canvas(straight).drawBitmap(bitmap, matrix, Paint(Paint.FILTER_BITMAP_FLAG))
        return straight
    }

    private fun sendRecording(phone: PhoneChannel) {
        if (state != CaptureState.Ready) {
            phone.send(status())
            return
        }
        thread {
            try {
                recording.inputStream().use { phone.sendMedia(MediaKind.Video, recording.length().toInt(), it) }
            } catch (_: IOException) {
                // Kept for the next attempt, since it was never confirmed.
            }
        }
    }

    /** Shows Android's own question on the TV; there is no way around it, and rightly so. */
    private fun ask(mode: Int) {
        change(CaptureState.Asking)
        val intent = Intent(app, CapturePermissionActivity::class.java)
            .putExtra(CaptureService.EXTRA_MODE, mode)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        // Prefer the accessibility service: Android lets it open screens from the background.
        (RemoteAccessibilityService.instance ?: app).startActivity(intent)
        // If Android swallowed the request or nobody answers, don't stay stuck.
        app.main.removeCallbacks(giveUp)
        app.main.postDelayed(giveUp, ANSWER_TIMEOUT_MS)
    }

    private fun settle() = change(if (recording.exists()) CaptureState.Ready else CaptureState.Idle)

    private fun change(new: CaptureState) {
        state = new
        app.broadcast(status())
    }

    private companion object {
        const val KEY_60 = "canRecord60"
        const val KEY_SHAPE = "pictureShape"
        const val ANSWER_TIMEOUT_MS = 60_000L
    }
}
