package dev.tvremotr.app

import android.graphics.Color
import android.os.Bundle
import android.view.KeyEvent
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.viewModels
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dev.tvremotr.app.protocol.TvKey
import dev.tvremotr.app.remote.LinkStatus
import dev.tvremotr.app.ui.AppRoot
import dev.tvremotr.app.ui.MainViewModel
import dev.tvremotr.app.ui.Screen
import dev.tvremotr.app.ui.theme.isDark

class MainActivity : ComponentActivity() {
    private val viewModel: MainViewModel by viewModels()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        setContent {
            val settings by viewModel.store.settings.collectAsStateWithLifecycle()
            val dark = settings.theme.isDark()
            LaunchedEffect(dark) {
                // The app's theme can differ from the system's, and the bar icons have to follow it.
                val style = SystemBarStyle.auto(Color.TRANSPARENT, Color.TRANSPARENT) { dark }
                enableEdgeToEdge(style, style)
            }
            AppRoot(viewModel, settings)
        }
    }

    // Android repeats the down event while the button is held, which suits volume just fine.
    override fun onKeyDown(keyCode: Int, event: KeyEvent): Boolean {
        val key = tvVolumeKey(keyCode) ?: return super.onKeyDown(keyCode, event)
        viewModel.controller.press(key)
        return true
    }

    override fun onKeyUp(keyCode: Int, event: KeyEvent): Boolean =
        tvVolumeKey(keyCode) != null || super.onKeyUp(keyCode, event)

    /** The TV key for a volume button, or null when the button should act on the phone. */
    private fun tvVolumeKey(keyCode: Int): TvKey? {
        val key = when (keyCode) {
            KeyEvent.KEYCODE_VOLUME_UP -> TvKey.VolumeUp
            KeyEvent.KEYCODE_VOLUME_DOWN -> TvKey.VolumeDown
            else -> return null
        }
        val forTv = viewModel.screen == Screen.Remote &&
            viewModel.store.settings.value.volumeKeys &&
            viewModel.controller.state.value.status == LinkStatus.Connected
        return key.takeIf { forTv }
    }
}
