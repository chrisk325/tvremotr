package dev.tvremotr.receiver

import android.Manifest
import android.app.Activity
import android.content.ActivityNotFoundException
import android.content.Intent
import android.graphics.Color
import android.media.projection.MediaProjectionConfig
import android.media.projection.MediaProjectionManager
import android.os.Build
import android.os.Bundle
import android.view.View
import android.view.WindowManager

/**
 * An invisible screen that brings up Android's "allow screen capture?" question. Before a recording
 * it then turns white for a moment, which shows [ScreenWarper] how a projector bends the picture.
 */
class CapturePermissionActivity : Activity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        if (savedInstanceState != null) return // The question is still open.
        val wantsSound = intent.getIntExtra(CaptureService.EXTRA_MODE, 0) == CaptureService.MODE_RECORD
        if (wantsSound && Build.VERSION.SDK_INT >= 29 && !SetupActivity.canRecordSound(this)) {
            requestPermissions(arrayOf(Manifest.permission.RECORD_AUDIO), REQUEST)
        } else {
            askForScreen()
        }
    }

    /** Whatever the answer, recording goes on; without the permission there's just no sound. */
    override fun onRequestPermissionsResult(requestCode: Int, permissions: Array<out String>, results: IntArray) =
        askForScreen()

    private fun askForScreen() {
        val manager = getSystemService(MEDIA_PROJECTION_SERVICE) as MediaProjectionManager
        try {
            @Suppress("DEPRECATION") // The replacement needs a library this app does without.
            startActivityForResult(manager.wholeScreenIntent(), REQUEST)
        } catch (_: ActivityNotFoundException) {
            // Some boxes have the feature removed.
            receiver.capture.onFailed()
            finish()
        }
    }

    /** Newer versions would otherwise offer to capture just one app. */
    private fun MediaProjectionManager.wholeScreenIntent(): Intent = if (Build.VERSION.SDK_INT >= 34) {
        createScreenCaptureIntent(MediaProjectionConfig.createConfigForDefaultDisplay())
    } else {
        createScreenCaptureIntent()
    }

    @Deprecated("Deprecated in Java")
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        if (resultCode == RESULT_OK && data != null) {
            val service = Intent(this, CaptureService::class.java)
                .putExtra(CaptureService.EXTRA_MODE, intent.getIntExtra(CaptureService.EXTRA_MODE, 0))
                .putExtra(CaptureService.EXTRA_RESULT, resultCode)
                .putExtra(CaptureService.EXTRA_DATA, data)
            val recording = intent.getIntExtra(CaptureService.EXTRA_MODE, 0) == CaptureService.MODE_RECORD
            if (recording) showWhiteScreen() else finish()
            if (Build.VERSION.SDK_INT >= 26) startForegroundService(service) else startService(service)
        } else {
            receiver.capture.onDenied()
            finish()
        }
    }

    override fun onDestroy() {
        if (whiteScreen === this) whiteScreen = null
        super.onDestroy()
    }

    private fun showWhiteScreen() {
        whiteScreen = this
        window.addFlags(
            WindowManager.LayoutParams.FLAG_FULLSCREEN or WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS,
        )
        setContentView(
            View(this).apply {
                setBackgroundColor(Color.WHITE)
                @Suppress("DEPRECATION") // The replacement needs API 30.
                systemUiVisibility = View.SYSTEM_UI_FLAG_LAYOUT_STABLE or
                    View.SYSTEM_UI_FLAG_LAYOUT_FULLSCREEN or View.SYSTEM_UI_FLAG_LAYOUT_HIDE_NAVIGATION or
                    View.SYSTEM_UI_FLAG_FULLSCREEN or View.SYSTEM_UI_FLAG_HIDE_NAVIGATION or
                    View.SYSTEM_UI_FLAG_IMMERSIVE_STICKY
                // Never leave someone staring at a white wall if the recording fails to start.
                postDelayed({ finish() }, 5_000)
            },
        )
    }

    companion object {
        private const val REQUEST = 1
        private var whiteScreen: CapturePermissionActivity? = null

        fun closeWhiteScreen() {
            whiteScreen?.finish()
            whiteScreen = null
        }
    }
}
