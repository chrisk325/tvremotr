package dev.tvremotr.app.ui.screens

import android.os.SystemClock
import android.text.format.DateUtils
import androidx.annotation.DrawableRes
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateColorAsState
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.min
import dev.tvremotr.app.R
import dev.tvremotr.app.cast.CastState
import dev.tvremotr.app.data.AppShortcut
import dev.tvremotr.app.remote.CaptureProgress
import dev.tvremotr.app.remote.LinkStatus
import dev.tvremotr.app.remote.RemoteState
import dev.tvremotr.app.remote.TvVolume
import dev.tvremotr.app.ui.components.ActionButton
import dev.tvremotr.app.ui.components.ChoiceRow
import dev.tvremotr.app.ui.components.DPad
import dev.tvremotr.app.ui.components.GrowingKeyButton
import dev.tvremotr.app.ui.components.KeyButton
import dev.tvremotr.app.ui.components.NumberPad
import dev.tvremotr.app.ui.components.Rocker
import dev.tvremotr.app.ui.components.Symbol
import dev.tvremotr.app.ui.components.Touchpad
import dev.tvremotr.app.ui.components.rememberHaptic
import dev.tvremotr.app.ui.components.squeeze
import dev.tvremotr.protocol.CaptureAction
import dev.tvremotr.protocol.CaptureState
import dev.tvremotr.protocol.MediaCommand
import dev.tvremotr.protocol.TvKey
import kotlinx.coroutines.delay

enum class PadMode(val label: String, @DrawableRes val icon: Int) {
    DPad("D-pad", R.drawable.ic_gamepad),
    Touch("Touch", R.drawable.ic_touch_app),
    Numbers("123", R.drawable.ic_dialpad),
}

/** What the remote can do besides sending keys. */
class RemoteActions(
    val onDevices: () -> Unit = {},
    val onSettings: () -> Unit = {},
    val onReconnect: () -> Unit = {},
    val onPairAgain: () -> Unit = {},
    val onKeyboard: () -> Unit = {},
    val onVoice: () -> Unit = {},
    val onMore: () -> Unit = {},
    val onLaunch: (AppShortcut) -> Unit = {},
    val onCapture: (CaptureAction) -> Unit = {},
    val onStopCast: () -> Unit = {},
    val onNowPlaying: () -> Unit = {},
    val onMedia: (MediaCommand) -> Unit = {},
)

@Composable
fun RemoteScreen(
    state: RemoteState,
    apps: List<AppShortcut>,
    actions: RemoteActions,
    initialMode: PadMode = PadMode.DPad,
    cast: CastState = CastState.Off,
) {
    var mode by rememberSaveable { mutableStateOf(initialMode) }

    Scaffold { insets ->
        BoxWithConstraints(Modifier.fillMaxSize().padding(insets), contentAlignment = Alignment.Center) {
            val short = maxHeight < 700.dp
            val showAppsBeside = maxHeight > 340.dp
            if (maxWidth > maxHeight) {
                Row(
                    Modifier.fillMaxSize().padding(horizontal = 16.dp, vertical = 8.dp),
                    horizontalArrangement = Arrangement.spacedBy(24.dp, Alignment.CenterHorizontally),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    val column = Modifier.weight(1f, fill = false).width(420.dp).fillMaxHeight()
                    Column(column, verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        TopBar(state, actions)
                        PadSelector(mode) { mode = it }
                        Pad(mode, Modifier.weight(1f))
                    }
                    Column(column, verticalArrangement = Arrangement.spacedBy(10.dp, Alignment.CenterVertically)) {
                        StatusCard(state, actions)
                        CaptureCard(state.capture, actions.onCapture)
                        CastCard(cast, actions.onStopCast)
                        NowPlayingCard(state.nowPlaying, actions.onNowPlaying, actions.onMedia)
                        Controls(state, apps, actions, short = true, showApps = showAppsBeside)
                    }
                }
            } else {
                Column(
                    // Keeps the keys within thumb reach on tablets and unfolded phones.
                    Modifier.width(min(maxWidth, 480.dp)).fillMaxHeight()
                        .padding(start = 16.dp, end = 16.dp, top = 8.dp, bottom = 12.dp),
                    verticalArrangement = Arrangement.spacedBy(if (short) 10.dp else 14.dp),
                ) {
                    TopBar(state, actions)
                    StatusCard(state, actions)
                    CaptureCard(state.capture, actions.onCapture)
                    CastCard(cast, actions.onStopCast)
                    NowPlayingCard(state.nowPlaying, actions.onNowPlaying, actions.onMedia)
                    PadSelector(mode) { mode = it }
                    Pad(mode, Modifier.weight(1f))
                    Controls(state, apps, actions, short, showApps = !short)
                }
            }
        }
    }
}

@Composable
private fun TopBar(state: RemoteState, actions: RemoteActions) {
    Row(
        Modifier.fillMaxWidth().height(56.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        TvPill(state, Modifier.weight(1f), actions.onDevices)
        ActionButton(R.drawable.ic_settings, "Settings", Modifier.size(56.dp), onClick = actions.onSettings)
        KeyButton(
            TvKey.Power, R.drawable.ic_power_settings_new, "Power", Modifier.size(56.dp),
            color = MaterialTheme.colorScheme.errorContainer,
            contentColor = MaterialTheme.colorScheme.onErrorContainer,
        )
    }
}

@Composable
private fun TvPill(state: RemoteState, modifier: Modifier, onClick: () -> Unit) {
    val colors = MaterialTheme.colorScheme
    val connected = state.status == LinkStatus.Connected
    val dot by animateColorAsState(
        when {
            connected && state.isOn -> colors.primary
            connected || state.status == LinkStatus.Connecting -> colors.outline
            else -> colors.error
        },
        label = "dot",
    )
    Row(
        modifier
            .fillMaxHeight()
            .clip(CircleShape)
            .background(colors.surfaceContainerHigh)
            .clickable(onClickLabel = "Switch TV", role = Role.Button, onClick = onClick)
            .padding(start = 20.dp, end = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Box(Modifier.size(10.dp).clip(CircleShape).background(dot))
        Column(Modifier.weight(1f)) {
            Text(
                state.tv?.name ?: "No TV", style = MaterialTheme.typography.titleMedium,
                maxLines = 1, overflow = TextOverflow.Ellipsis,
            )
            Text(
                statusText(state), style = MaterialTheme.typography.bodySmall,
                color = colors.onSurfaceVariant, maxLines = 1,
            )
        }
        Symbol(R.drawable.ic_expand_more, tint = colors.onSurfaceVariant)
    }
}

private fun statusText(state: RemoteState) = when (state.status) {
    LinkStatus.Connected -> if (state.isOn) "Connected" else "Standby"
    LinkStatus.Connecting -> "Connecting…"
    LinkStatus.Unreachable -> "Not reachable"
    LinkStatus.NeedsPairing, LinkStatus.IdentityChanged -> "Needs pairing"
    LinkStatus.Disconnected -> "Not connected"
}

/** Explains what's wrong and offers the way out when the TV can't be controlled. */
@Composable
private fun StatusCard(state: RemoteState, actions: RemoteActions) {
    val problem = when (state.status) {
        LinkStatus.Unreachable -> "Can't find the TV. Is it on, and on the same network?"
        LinkStatus.NeedsPairing -> "The TV no longer knows this phone."
        LinkStatus.IdentityChanged -> "This TV was reset, or it's a different one. Pair again only if you trust this network."
        else -> null
    }
    // Remembers the last message so it doesn't vanish while the card animates away.
    var shown by remember { mutableStateOf("") }
    if (problem != null) shown = problem
    AnimatedVisibility(visible = problem != null) {
        Row(
            Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(24.dp))
                .background(MaterialTheme.colorScheme.errorContainer)
                .padding(start = 20.dp, end = 12.dp, top = 10.dp, bottom = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Text(
                shown, Modifier.weight(1f),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onErrorContainer,
            )
            val unreachable = state.status == LinkStatus.Unreachable
            Button(
                onClick = if (unreachable) actions.onReconnect else actions.onPairAgain,
                shapes = ButtonDefaults.shapes(),
                colors = ButtonDefaults.buttonColors(
                    containerColor = MaterialTheme.colorScheme.error,
                    contentColor = MaterialTheme.colorScheme.onError,
                ),
            ) { Text(if (unreachable) "Retry" else "Pair") }
        }
    }
}

/** Keeps an eye on a recording, from the question on the TV until the file is on the phone. */
@Composable
private fun CaptureCard(capture: CaptureProgress, onCapture: (CaptureAction) -> Unit) {
    val received = capture.received
    val visible = capture.state != CaptureState.Idle || received != null
    val text = when {
        received != null -> "Saving to your phone… ${(received * 100).toInt()}%"
        capture.state == CaptureState.Asking -> "Allow screen capture on the TV"
        capture.state == CaptureState.Recording -> "Recording ${recordingTime(capture.since)}"
        capture.state == CaptureState.Ready -> "A recording is waiting on the TV"
        else -> ""
    }
    val action = when {
        received != null -> null
        capture.state == CaptureState.Recording -> "Stop" to CaptureAction.StopRecording
        capture.state == CaptureState.Ready -> "Save" to CaptureAction.FetchRecording
        else -> null
    }
    ActivityCard(visible, text, action?.first) { action?.let { onCapture(it.second) } }
}

@Composable
private fun CastCard(cast: CastState, onStop: () -> Unit) = ActivityCard(
    visible = cast != CastState.Off,
    text = if (cast == CastState.Starting) "Connecting your screen…" else "Your phone is on the TV",
    action = "Stop",
    onAction = onStop,
)

/** Something that goes on in the background, with a button to end it. */
@Composable
private fun ActivityCard(visible: Boolean, text: String, action: String?, onAction: () -> Unit) {
    AnimatedVisibility(visible) {
        Row(
            Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(24.dp))
                .background(MaterialTheme.colorScheme.tertiaryContainer)
                .padding(start = 20.dp, end = 12.dp, top = 8.dp, bottom = 8.dp)
                .heightIn(min = 40.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Text(
                text, Modifier.weight(1f),
                style = MaterialTheme.typography.titleSmall,
                color = MaterialTheme.colorScheme.onTertiaryContainer,
            )
            if (action != null) {
                Button(
                    onClick = onAction,
                    shapes = ButtonDefaults.shapes(),
                    colors = ButtonDefaults.buttonColors(
                        containerColor = MaterialTheme.colorScheme.tertiary,
                        contentColor = MaterialTheme.colorScheme.onTertiary,
                    ),
                ) { Text(action) }
            }
        }
    }
}

/** The time since [since] as minutes and seconds, ticking along. */
@Composable
private fun recordingTime(since: Long): String {
    var now by remember { mutableLongStateOf(SystemClock.elapsedRealtime()) }
    LaunchedEffect(since) {
        while (true) {
            now = SystemClock.elapsedRealtime()
            delay(500)
        }
    }
    return DateUtils.formatElapsedTime(((now - since) / 1_000).coerceAtLeast(0))
}

@Composable
private fun PadSelector(mode: PadMode, onChange: (PadMode) -> Unit) {
    ChoiceRow(
        options = PadMode.entries,
        selected = mode,
        label = { it.label },
        onSelect = onChange,
        icon = { it.icon },
    )
}

@Composable
private fun Pad(mode: PadMode, modifier: Modifier) {
    BoxWithConstraints(modifier.fillMaxWidth(), contentAlignment = Alignment.Center) {
        val padSize = min(min(maxWidth, maxHeight), 340.dp)
        AnimatedContent(mode, contentAlignment = Alignment.Center, label = "pad") { current ->
            Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                when (current) {
                    PadMode.DPad -> DPad(Modifier.size(padSize))
                    PadMode.Touch -> Touchpad(Modifier.fillMaxSize())
                    PadMode.Numbers -> NumberPad(Modifier.fillMaxSize())
                }
            }
        }
    }
}

@Composable
private fun Controls(
    state: RemoteState,
    apps: List<AppShortcut>,
    actions: RemoteActions,
    short: Boolean,
    showApps: Boolean,
) {
    val gap = Arrangement.spacedBy(8.dp)
    val colors = MaterialTheme.colorScheme
    Row(Modifier.fillMaxWidth().height(if (short) 52.dp else 60.dp), horizontalArrangement = gap) {
        GrowingKeyButton(TvKey.Back, R.drawable.ic_arrow_back, "Back", color = colors.secondaryContainer)
        GrowingKeyButton(TvKey.Home, R.drawable.ic_home, "Home", weight = 1.3f, color = colors.primaryContainer)
        GrowingKeyButton(TvKey.Menu, R.drawable.ic_menu, "Menu", color = colors.secondaryContainer)
    }
    Middle(state.volume, actions, if (short) 116.dp else 148.dp)
    Row(Modifier.fillMaxWidth().height(if (short) 48.dp else 56.dp), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        GrowingKeyButton(TvKey.Previous, R.drawable.ic_skip_previous, "Previous")
        GrowingKeyButton(TvKey.Rewind, R.drawable.ic_fast_rewind, "Rewind")
        GrowingKeyButton(
            TvKey.PlayPause, R.drawable.ic_play_pause, "Play or pause",
            weight = 1.6f, color = colors.tertiaryContainer, iconSize = 30.dp,
        )
        GrowingKeyButton(TvKey.FastForward, R.drawable.ic_fast_forward, "Fast forward")
        GrowingKeyButton(TvKey.Next, R.drawable.ic_skip_next, "Next")
    }
    if (showApps && apps.isNotEmpty()) {
        LazyRow(horizontalArrangement = gap, contentPadding = PaddingValues(horizontal = 2.dp)) {
            items(apps, key = { it.link }) { app -> AppChip(app) { actions.onLaunch(app) } }
        }
    }
}

/** Volume and channel on the outside, where thumbs rest, with four actions between them. */
@Composable
private fun Middle(volume: TvVolume?, actions: RemoteActions, height: Dp) {
    val colors = MaterialTheme.colorScheme
    Row(Modifier.fillMaxWidth().height(height), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        Rocker(
            TvKey.VolumeUp, TvKey.VolumeDown, R.drawable.ic_add, R.drawable.ic_remove,
            "Volume up", "Volume down", volumeCaption(volume), Modifier.weight(1f).fillMaxHeight(),
        )
        Column(Modifier.weight(1.9f).fillMaxHeight(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            val row = Modifier.fillMaxWidth().weight(1f)
            Row(row, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                val cell = Modifier.weight(1f).fillMaxHeight()
                ActionButton(R.drawable.ic_keyboard, "Keyboard", cell, colors.primary, onClick = actions.onKeyboard)
                ActionButton(R.drawable.ic_mic, "Voice search", cell, colors.tertiary, onClick = actions.onVoice)
            }
            Row(row, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                val cell = Modifier.weight(1f).fillMaxHeight()
                KeyButton(TvKey.Mute, R.drawable.ic_volume_off, "Mute", cell)
                ActionButton(R.drawable.ic_more_horiz, "More buttons", cell, onClick = actions.onMore)
            }
        }
        Rocker(
            TvKey.ChannelUp, TvKey.ChannelDown, R.drawable.ic_keyboard_arrow_up, R.drawable.ic_keyboard_arrow_down,
            "Channel up", "Channel down", "CH", Modifier.weight(1f).fillMaxHeight(),
        )
    }
}

/** TVs that leave volume to a soundbar or receiver report a maximum of 0. */
private fun volumeCaption(volume: TvVolume?) = when {
    volume == null || volume.max == 0 -> "VOL"
    volume.muted -> "Muted"
    else -> volume.level.toString()
}

@Composable
internal fun AppChip(app: AppShortcut, onClick: () -> Unit) {
    val colors = MaterialTheme.colorScheme
    val interactions = remember { MutableInteractionSource() }
    val pressed by interactions.collectIsPressedAsState()
    val haptic = rememberHaptic()
    Row(
        Modifier
            .squeeze(pressed)
            .height(48.dp)
            .clip(CircleShape)
            .background(colors.surfaceContainerHigh)
            .clickable(interactions, indication = null, role = Role.Button, onClickLabel = "Open") { haptic(); onClick() }
            .padding(start = 8.dp, end = 18.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Box(
            Modifier.size(32.dp).clip(CircleShape).background(colors.secondaryContainer),
            contentAlignment = Alignment.Center,
        ) {
            Text(
                app.name.take(1).uppercase(),
                style = MaterialTheme.typography.titleSmall,
                color = colors.onSecondaryContainer,
            )
        }
        Text(app.name, style = MaterialTheme.typography.labelLarge, maxLines = 1)
    }
}
