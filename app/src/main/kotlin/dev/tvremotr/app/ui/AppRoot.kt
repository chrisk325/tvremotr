package dev.tvremotr.app.ui

import android.Manifest
import android.content.pm.PackageManager
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedContent
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.core.content.ContextCompat
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dev.tvremotr.app.data.Settings
import dev.tvremotr.app.remote.VoiceProblem
import dev.tvremotr.app.remote.VoiceState
import dev.tvremotr.app.ui.components.LocalHapticsEnabled
import dev.tvremotr.app.ui.components.LocalKeySender
import dev.tvremotr.app.ui.screens.DevicesScreen
import dev.tvremotr.app.ui.screens.KeyboardPanel
import dev.tvremotr.app.ui.screens.MoreSheet
import dev.tvremotr.app.ui.screens.PairingScreen
import dev.tvremotr.app.ui.screens.RemoteActions
import dev.tvremotr.app.ui.screens.RemoteScreen
import dev.tvremotr.app.ui.screens.SettingsScreen
import dev.tvremotr.app.ui.screens.VoicePanel
import dev.tvremotr.app.ui.screens.appChoices
import dev.tvremotr.app.ui.theme.TvRemoteTheme
import kotlinx.coroutines.launch

@Composable
fun AppRoot(viewModel: MainViewModel, settings: Settings) {
    TvRemoteTheme(settings.theme, settings.wallpaperColors) {
        CompositionLocalProvider(
            LocalKeySender provides viewModel.controller,
            LocalHapticsEnabled provides settings.haptics,
        ) {
            BackHandler(enabled = viewModel.canGoBack) { viewModel.back() }
            Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.surface) {
                AnimatedContent(viewModel.screen, label = "screen") { screen ->
                    when (screen) {
                        Screen.Devices -> Devices(viewModel)
                        Screen.Pairing -> PairingScreen(
                            tvName = viewModel.pairingTv?.name.orEmpty(),
                            state = viewModel.pairing,
                            onSubmit = viewModel::submitCode,
                            onRetry = viewModel::retryPairing,
                            onBack = viewModel::back,
                        )
                        Screen.Remote -> Remote(viewModel, settings)
                        Screen.Settings -> SettingsScreen(settings, viewModel.store::updateSettings, viewModel::back)
                    }
                }
            }
        }
    }
}

@Composable
private fun Devices(viewModel: MainViewModel) {
    val saved by viewModel.store.tvs.collectAsStateWithLifecycle()
    val state by viewModel.controller.state.collectAsStateWithLifecycle()
    val nearby by viewModel.nearbyTvs.collectAsStateWithLifecycle(emptyList())
    val onLan by viewModel.lanAvailable.collectAsStateWithLifecycle()
    DevicesScreen(
        saved = saved,
        activeId = state.tv?.id,
        nearby = nearby,
        onLan = onLan,
        onBack = if (viewModel.canGoBack) viewModel::back else null,
        onUseSaved = viewModel::use,
        onUseNearby = viewModel::use,
        onRename = viewModel::rename,
        onForget = viewModel::forget,
    )
}

@Composable
private fun Remote(viewModel: MainViewModel, settings: Settings) {
    val controller = viewModel.controller
    val state by controller.state.collectAsStateWithLifecycle()
    val voice by controller.voice.collectAsStateWithLifecycle()
    val apps by viewModel.store.apps.collectAsStateWithLifecycle()
    val seenApps by viewModel.store.seenApps.collectAsStateWithLifecycle()

    var typing by rememberSaveable { mutableStateOf(false) }
    var showingMore by rememberSaveable { mutableStateOf(false) }
    val snackbar = remember { SnackbarHostState() }
    val scope = rememberCoroutineScope()
    val context = LocalContext.current

    val startVoice = {
        controller.startVoice { problem ->
            scope.launch {
                snackbar.showSnackbar(
                    when (problem) {
                        VoiceProblem.TvUnsupported -> "This TV doesn't take voice from phones. Try its on-screen search."
                        VoiceProblem.Microphone -> "Couldn't use the microphone."
                    },
                )
            }
        }
    }
    val askForMicrophone = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        if (granted) startVoice()
        else scope.launch { snackbar.showSnackbar("Voice search needs the microphone permission.") }
    }

    if (settings.autoKeyboard) {
        LaunchedEffect(Unit) {
            controller.keyboardRequests.collect {
                showingMore = false // It would cover the keyboard.
                typing = true
            }
        }
    }
    KeepScreenOn(settings.keepScreenOn)

    Box(Modifier.fillMaxSize()) {
        RemoteScreen(
            state = state,
            apps = apps,
            actions = RemoteActions(
                onDevices = { viewModel.open(Screen.Devices) },
                onSettings = { viewModel.open(Screen.Settings) },
                onReconnect = controller::connect,
                onPairAgain = { state.tv?.let(viewModel::pairAgain) },
                onKeyboard = { typing = true },
                onVoice = {
                    val granted = ContextCompat.checkSelfPermission(context, Manifest.permission.RECORD_AUDIO) ==
                        PackageManager.PERMISSION_GRANTED
                    if (granted) startVoice() else askForMicrophone.launch(Manifest.permission.RECORD_AUDIO)
                },
                onMore = { showingMore = true },
                onLaunch = { controller.launch(it.link) },
            ),
        )
        BackHandler(enabled = typing) { typing = false }
        KeyboardPanel(typing, state.textField, onType = controller::type, onDismiss = { typing = false })
        BackHandler(enabled = voice != VoiceState.Idle) { controller.finishVoice() }
        VoicePanel(voice, onDone = controller::finishVoice)
        SnackbarHost(snackbar, Modifier.align(Alignment.BottomCenter).navigationBarsPadding())
    }

    if (showingMore) {
        MoreSheet(
            apps = apps,
            choices = appChoices(state, seenApps),
            onChoose = controller::requestApps,
            onLaunch = {
                controller.launch(it.link)
                showingMore = false
            },
            onAddApp = viewModel::addApp,
            onRemoveApp = viewModel::removeApp,
            onDismiss = { showingMore = false },
        )
    }
}

@Composable
private fun KeepScreenOn(enabled: Boolean) {
    val view = LocalView.current
    DisposableEffect(view, enabled) {
        view.keepScreenOn = enabled
        onDispose { view.keepScreenOn = false }
    }
}
