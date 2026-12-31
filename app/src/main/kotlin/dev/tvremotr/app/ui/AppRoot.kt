package dev.tvremotr.app.ui

import android.Manifest
import android.app.Activity
import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.media.projection.MediaProjectionConfig
import android.media.projection.MediaProjectionManager
import android.net.Uri
import android.os.Build
import android.provider.Settings as AndroidSettings
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedContent
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SnackbarDuration
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.SnackbarResult
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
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
import dev.tvremotr.app.cast.CastProblem
import dev.tvremotr.app.cast.CastService
import dev.tvremotr.app.cast.CastState
import dev.tvremotr.app.data.Settings
import dev.tvremotr.app.remote.CaptureEvent
import dev.tvremotr.app.remote.Dictation
import dev.tvremotr.app.remote.DictationProblem
import dev.tvremotr.app.remote.LinkStatus
import dev.tvremotr.app.remote.VoiceProblem
import dev.tvremotr.app.remote.VoiceState
import dev.tvremotr.app.ui.components.LocalHapticsEnabled
import dev.tvremotr.app.ui.components.LocalKeySender
import dev.tvremotr.app.ui.screens.DevicesScreen
import dev.tvremotr.app.ui.screens.KeyboardPanel
import dev.tvremotr.app.ui.screens.MoreSheet
import dev.tvremotr.app.ui.screens.NowPlayingSheet
import dev.tvremotr.app.ui.screens.PairingScreen
import dev.tvremotr.app.ui.screens.RemoteActions
import dev.tvremotr.app.ui.screens.RemoteScreen
import dev.tvremotr.app.ui.screens.SettingsScreen
import dev.tvremotr.app.ui.screens.VoicePanel
import dev.tvremotr.app.ui.screens.appChoices
import dev.tvremotr.app.ui.theme.TvRemoteTheme
import dev.tvremotr.protocol.CaptureAction
import dev.tvremotr.protocol.CaptureState
import dev.tvremotr.protocol.MediaKind
import kotlinx.coroutines.delay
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
    var showingMedia by rememberSaveable { mutableStateOf(false) }
    var showingMore by rememberSaveable { mutableStateOf(false) }
    val snackbar = remember { SnackbarHostState() }
    val scope = rememberCoroutineScope()
    val context = LocalContext.current

    var dictationState by remember { mutableStateOf<VoiceState>(VoiceState.Idle) }
    /** Spoken text on its way into the keyboard panel. */
    var dictated by rememberSaveable { mutableStateOf<String?>(null) }
    /** Spoken text without a text field to go to. */
    var homelessText by rememberSaveable { mutableStateOf<String?>(null) }
    val dictation = remember {
        Dictation(
            context,
            onState = { dictationState = it },
            onText = { text ->
                if (typing || controller.state.value.textField != null) {
                    dictated = text
                    typing = true
                } else {
                    homelessText = text
                }
            },
            onProblem = { problem -> scope.launch { snackbar.showSnackbar(explain(problem)) } },
        )
    }
    LaunchedEffect(dictated) {
        // Text nobody found a place for shouldn't turn up in some unrelated field much later.
        if (dictated == null) return@LaunchedEffect
        delay(120_000)
        dictated = null
    }
    DisposableEffect(dictation) { onDispose { dictation.cancel() } }

    val startVoice = {
        // The TV's own voice search is better at finding things; most boxes don't have it, though.
        if (state.voiceSupported && !typing) {
            controller.startVoice { problem ->
                when (problem) {
                    VoiceProblem.TvUnsupported -> dictation.start()
                    VoiceProblem.Microphone -> scope.launch { snackbar.showSnackbar("Couldn't use the microphone.") }
                }
            }
        } else {
            dictation.start()
        }
    }
    val askForMicrophone = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        if (granted) startVoice()
        else scope.launch { snackbar.showSnackbar("Voice search needs the microphone permission.") }
    }

    val cast by CastService.state.collectAsStateWithLifecycle()
    var offerSystemCast by rememberSaveable { mutableStateOf(false) }
    val askForScreen = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) { result ->
        val permission = result.data
        if (result.resultCode == Activity.RESULT_OK && permission != null) CastService.start(context, permission)
    }
    // Whatever the answer, the picture works; the permission only adds the sound.
    val askForSound = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) {
        askForScreen.launch(context.screenCaptureIntent())
    }
    val toggleCast = {
        when {
            cast != CastState.Off -> CastService.stop(context)
            !state.canCast -> offerSystemCast = true
            Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q && !CastService.canCaptureSound(context) ->
                askForSound.launch(Manifest.permission.RECORD_AUDIO)
            else -> askForScreen.launch(context.screenCaptureIntent())
        }
    }
    LaunchedEffect(Unit) {
        CastService.problems.collect { problem ->
            launch {
                snackbar.showSnackbar(
                    when (problem) {
                        CastProblem.CantStart -> "Couldn't start casting. Check that the TV is connected and try again."
                        CastProblem.Ended -> "The TV stopped showing your phone."
                    },
                )
            }
        }
    }

    var needsReceiver by rememberSaveable { mutableStateOf(false) }
    var pendingCapture by remember { mutableStateOf<CaptureAction?>(null) }
    val askForStorage = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        val action = pendingCapture
        pendingCapture = null
        if (granted && action != null) controller.capture(action)
        else scope.launch { snackbar.showSnackbar("Saving to your phone needs the storage permission.") }
    }
    val capture: (CaptureAction) -> Unit = { action ->
        val storageAllowed = Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q ||
            ContextCompat.checkSelfPermission(context, Manifest.permission.WRITE_EXTERNAL_STORAGE) ==
            PackageManager.PERMISSION_GRANTED
        when {
            state.status == LinkStatus.Connected && !state.canCapture -> needsReceiver = true
            storageAllowed -> controller.capture(action)
            else -> {
                pendingCapture = action
                askForStorage.launch(Manifest.permission.WRITE_EXTERNAL_STORAGE)
            }
        }
    }
    LaunchedEffect(Unit) {
        controller.captureEvents.collect { event -> launch { snackbar.show(event, context) } }
    }

    val speak = {
        val granted = ContextCompat.checkSelfPermission(context, Manifest.permission.RECORD_AUDIO) ==
            PackageManager.PERMISSION_GRANTED
        if (granted) startVoice() else askForMicrophone.launch(Manifest.permission.RECORD_AUDIO)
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
                onVoice = speak,
                onMore = { showingMore = true },
                onLaunch = { controller.launch(it.link) },
                onCapture = capture,
                onStopCast = { CastService.stop(context) },
                onNowPlaying = { showingMedia = true },
                onMedia = { controller.media(it) },
            ),
            cast = cast,
        )
        BackHandler(enabled = typing) { typing = false }
        KeyboardPanel(
            typing, state.textField,
            dictation = dictated,
            onDictationUsed = { dictated = null },
            onDictate = speak,
            onType = controller::type,
            onDismiss = { typing = false },
        )
        BackHandler(enabled = voice != VoiceState.Idle) { controller.finishVoice() }
        VoicePanel(voice, onDone = controller::finishVoice)
        BackHandler(enabled = dictationState != VoiceState.Idle) { dictation.cancel() }
        VoicePanel(dictationState, onDone = dictation::finish)
        SnackbarHost(snackbar, Modifier.align(Alignment.BottomCenter).navigationBarsPadding())
    }

    homelessText?.let { text ->
        SpokenTextDialog(
            text,
            onSearch = {
                homelessText = null
                controller.launch("https://www.youtube.com/results?search_query=${Uri.encode(text)}")
            },
            onKeep = {
                homelessText = null
                // Typed as soon as the keyboard opens, which selecting a text box on the TV does.
                dictated = text
                scope.launch { snackbar.showSnackbar("Now select a text box on the TV.") }
            },
            onDismiss = { homelessText = null },
        )
    }
    if (offerSystemCast) SystemCastDialog { offerSystemCast = false }
    if (needsReceiver) NeedsReceiverDialog { needsReceiver = false }

    val playing = state.nowPlaying
    if (playing == null) {
        showingMedia = false
    } else if (showingMedia) {
        NowPlayingSheet(playing, controller::media, onDismiss = { showingMedia = false })
    }

    if (showingMore) {
        MoreSheet(
            apps = apps,
            choices = appChoices(state, seenApps),
            onChoose = controller::requestApps,
            recording = state.capture.state == CaptureState.Recording,
            onCapture = {
                capture(it)
                showingMore = false
            },
            casting = cast != CastState.Off,
            onCast = {
                toggleCast()
                showingMore = false
            },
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

private suspend fun SnackbarHostState.show(event: CaptureEvent, context: Context) {
    when (event) {
        is CaptureEvent.Saved -> {
            val isImage = event.kind == MediaKind.Image
            val message = if (isImage) "Screenshot saved" else "Recording saved"
            val result = showSnackbar(message, actionLabel = "Open", duration = SnackbarDuration.Long)
            if (result != SnackbarResult.ActionPerformed) return
            val view = Intent(Intent.ACTION_VIEW)
                .setDataAndType(event.uri, if (isImage) "image/png" else "video/mp4")
                .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            try {
                context.startActivity(view)
            } catch (_: ActivityNotFoundException) {
                showSnackbar("It's in your gallery, in the TV Remotr album.")
            }
        }
        CaptureEvent.NotSaved -> showSnackbar("Couldn't save it. Is your phone's storage full?")
        CaptureEvent.Denied -> showSnackbar("Screen capture wasn't allowed on the TV.")
        CaptureEvent.Failed -> showSnackbar("The TV couldn't capture its screen. Try again, or in another app.")
    }
}

private fun explain(problem: DictationProblem) = when (problem) {
    DictationProblem.Unavailable -> "This phone has no speech recognition. Try the microphone on your phone's keyboard."
    DictationProblem.NothingHeard -> "Didn't catch that. Try again."
    DictationProblem.NoConnection -> "Speech recognition needs an internet connection on this phone."
    DictationProblem.Failed -> "Speech recognition didn't work. Try again."
}

/** Asks what to do with spoken text when no text field is selected on the TV. */
@Composable
private fun SpokenTextDialog(text: String, onSearch: () -> Unit, onKeep: () -> Unit, onDismiss: () -> Unit) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("“$text”") },
        text = { Text("No text box is selected on the TV. Search YouTube right away, or pick a text box and it will be typed there.") },
        confirmButton = { Button(onClick = onSearch, shapes = ButtonDefaults.shapes()) { Text("Search YouTube") } },
        dismissButton = { TextButton(onClick = onKeep, shapes = ButtonDefaults.shapes()) { Text("Pick a text box") } },
    )
}

private fun Context.screenCaptureIntent(): Intent {
    val manager = getSystemService(MediaProjectionManager::class.java)
    // Newer versions would otherwise offer to share just one app.
    return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
        manager.createScreenCaptureIntent(MediaProjectionConfig.createConfigForDefaultDisplay())
    } else {
        manager.createScreenCaptureIntent()
    }
}

/** For TVs that can't show the phone through this app, but may well know Chromecast or Miracast. */
@Composable
private fun SystemCastDialog(onDismiss: () -> Unit) {
    val context = LocalContext.current
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Cast your phone") },
        text = {
            Text(
                "Casting from this app needs TV Remotr Receiver 1.4 or newer on the TV, and its entry selected here. " +
                    "If your TV has Chromecast or Miracast, you can use Android's own casting instead.",
            )
        },
        confirmButton = {
            Button(
                onClick = {
                    onDismiss()
                    try {
                        context.startActivity(Intent(AndroidSettings.ACTION_CAST_SETTINGS))
                    } catch (_: ActivityNotFoundException) {
                        context.startActivity(Intent(AndroidSettings.ACTION_SETTINGS))
                    }
                },
                shapes = ButtonDefaults.shapes(),
            ) { Text("Android's casting") }
        },
        dismissButton = { TextButton(onClick = onDismiss, shapes = ButtonDefaults.shapes()) { Text("Close") } },
    )
}

@Composable
private fun NeedsReceiverDialog(onDismiss: () -> Unit) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Needs the receiver app") },
        text = {
            Text(
                "Google's built-in remote service can't send the screen to a phone. Install or update TV Remotr " +
                    "Receiver on the TV, then switch to the TV's \"(Receiver)\" entry in this app's list.",
            )
        },
        confirmButton = { Button(onClick = onDismiss, shapes = ButtonDefaults.shapes()) { Text("Got it") } },
    )
}

@Composable
private fun KeepScreenOn(enabled: Boolean) {
    val view = LocalView.current
    DisposableEffect(view, enabled) {
        view.keepScreenOn = enabled
        onDispose { view.keepScreenOn = false }
    }
}
