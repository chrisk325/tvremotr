package dev.tvremotr.receiver

import android.app.Activity
import android.graphics.Color
import android.os.Bundle
import android.view.Gravity
import android.view.SurfaceHolder
import android.view.SurfaceView
import android.view.View
import android.view.WindowManager
import android.widget.FrameLayout

/** Shows the phone's screen as large as it fits. Leaving this screen ends the cast. */
class CastActivity : Activity(), SurfaceHolder.Callback {
    private lateinit var picture: SurfaceView
    private var videoWidth = 16
    private var videoHeight = 9

    /** The cast is over already, and by now another one may have begun. */
    private var closedByPlayer = false

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        current = this
        window.addFlags(
            WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON or WindowManager.LayoutParams.FLAG_FULLSCREEN,
        )
        picture = SurfaceView(this)
        picture.holder.addCallback(this)
        val frame = FrameLayout(this).apply {
            setBackgroundColor(Color.BLACK)
            @Suppress("DEPRECATION") // The replacement needs API 30.
            systemUiVisibility = View.SYSTEM_UI_FLAG_FULLSCREEN or View.SYSTEM_UI_FLAG_HIDE_NAVIGATION or
                View.SYSTEM_UI_FLAG_IMMERSIVE_STICKY
            addView(picture, FrameLayout.LayoutParams(1, 1, Gravity.CENTER))
            addOnLayoutChangeListener { _, left, top, right, bottom, _, _, _, _ -> fit(right - left, bottom - top) }
        }
        setContentView(frame)
        receiver.cast.onSize = { width, height ->
            videoWidth = width
            videoHeight = height
            fit(frame.width, frame.height)
        }
    }

    override fun onStop() {
        super.onStop()
        if (isChangingConfigurations || closedByPlayer) return
        receiver.cast.stop()
        finish()
    }

    override fun onDestroy() {
        if (current === this) {
            current = null
            receiver.cast.onSize = null
        }
        super.onDestroy()
    }

    override fun surfaceCreated(holder: SurfaceHolder) = receiver.cast.onSurface(holder.surface)
    override fun surfaceChanged(holder: SurfaceHolder, format: Int, width: Int, height: Int) = Unit
    override fun surfaceDestroyed(holder: SurfaceHolder) = receiver.cast.onSurfaceGone(holder.surface)

    private fun fit(availableWidth: Int, availableHeight: Int) {
        if (availableWidth <= 0 || availableHeight <= 0) return
        val scale = minOf(availableWidth.toFloat() / videoWidth, availableHeight.toFloat() / videoHeight)
        val params = picture.layoutParams
        val width = (videoWidth * scale).toInt()
        val height = (videoHeight * scale).toInt()
        if (params.width == width && params.height == height) return
        params.width = width
        params.height = height
        // Changing the layout while it's being laid out would be ignored.
        picture.post { picture.layoutParams = params }
    }

    companion object {
        private var current: CastActivity? = null

        fun close() {
            current?.run {
                closedByPlayer = true
                finish()
            }
        }
    }
}
