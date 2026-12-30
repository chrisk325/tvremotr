package dev.tvremotr.receiver

import android.accessibilityservice.AccessibilityService
import android.annotation.TargetApi
import android.content.Intent
import android.graphics.Bitmap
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
                if (state == CaptureState.Idle) ask(CaptureService.MODE_RECORD) else phone.send(status())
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

    fun onRecordingFinished() {
        recording.delete()
        if (unfinishedRecording.renameTo(recording)) change(CaptureState.Ready) else onFailed()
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
        } else if (state == CaptureState.Idle) {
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
                    if (bitmap != null) send(bitmap, phone) else onFailure(0)
                }

                override fun onFailure(errorCode: Int) = phone.send(TvReply.capture(CaptureState.Failed))
            },
        )
    }

    private fun send(bitmap: Bitmap, phone: PhoneChannel) {
        thread {
            val png = ByteArrayOutputStream().also { bitmap.compress(Bitmap.CompressFormat.PNG, 100, it) }.toByteArray()
            try {
                phone.sendMedia(MediaKind.Image, png.size, png.inputStream())
            } catch (_: IOException) {
                // The phone is gone; it can ask again.
            }
        }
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
        const val ANSWER_TIMEOUT_MS = 60_000L
    }
}
