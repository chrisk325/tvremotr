package dev.tvremotr.receiver

import android.app.Activity
import android.content.ActivityNotFoundException
import android.content.Intent
import android.media.projection.MediaProjectionConfig
import android.media.projection.MediaProjectionManager
import android.os.Build
import android.os.Bundle

/** An invisible screen that brings up Android's "allow screen capture?" question. */
class CapturePermissionActivity : Activity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        if (savedInstanceState != null) return // The question is still open.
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
            if (Build.VERSION.SDK_INT >= 26) startForegroundService(service) else startService(service)
        } else {
            receiver.capture.onDenied()
        }
        finish()
    }

    private companion object {
        const val REQUEST = 1
    }
}
