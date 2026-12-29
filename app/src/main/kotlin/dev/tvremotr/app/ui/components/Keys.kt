package dev.tvremotr.app.ui.components

import androidx.annotation.DrawableRes
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.waitForUpOrCancellation
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.contentColorFor
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.AwaitPointerEventScope
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.role
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import dev.tvremotr.app.protocol.TvKey
import dev.tvremotr.app.remote.KeySender

val LocalKeySender = staticCompositionLocalOf<KeySender> { error("No KeySender provided") }
val LocalHapticsEnabled = staticCompositionLocalOf { true }

/** Returns a function giving a short tick, or nothing when the user turned haptics off. */
@Composable
fun rememberHaptic(type: HapticFeedbackType = HapticFeedbackType.VirtualKey): () -> Unit {
    val feedback = LocalHapticFeedback.current
    val enabled by rememberUpdatedState(LocalHapticsEnabled.current)
    return remember(feedback, type) { { if (enabled) feedback.performHapticFeedback(type) } }
}

private const val HOLD_DELAY_MS = 400L
private const val REPEAT_INTERVAL_MS = 90L

private enum class Release { Up, Cancelled }

private suspend fun AwaitPointerEventScope.awaitRelease(timeoutMs: Long): Release? =
    withTimeoutOrNull(timeoutMs) { if (waitForUpOrCancellation() != null) Release.Up else Release.Cancelled }

/**
 * Sends [key] for a finger that is already down. Repeating keys fire at once and keep firing;
 * others fire on release, or turn into a real long press on the TV when held.
 */
suspend fun AwaitPointerEventScope.sendWhileDown(key: TvKey, repeats: Boolean, sender: KeySender, haptic: () -> Unit) {
    haptic()
    if (repeats) {
        sender.press(key)
        var wait = HOLD_DELAY_MS
        while (awaitRelease(wait) == null) {
            sender.press(key)
            wait = REPEAT_INTERVAL_MS
        }
        return
    }
    when (awaitRelease(HOLD_DELAY_MS)) {
        Release.Up -> sender.press(key)
        Release.Cancelled -> Unit
        null -> {
            haptic()
            sender.holdStart(key)
            try {
                waitForUpOrCancellation()
            } finally {
                sender.holdEnd(key)
            }
        }
    }
}

/** Turns an element into a remote key. [onPressedChange] drives its pressed look. */
@Composable
fun Modifier.remoteKey(
    key: TvKey,
    label: String,
    repeats: Boolean = false,
    onPressedChange: (Boolean) -> Unit,
): Modifier {
    val sender by rememberUpdatedState(LocalKeySender.current)
    val pressedChange by rememberUpdatedState(onPressedChange)
    val haptic = rememberHaptic()
    return this
        .clearAndSetSemantics {
            role = Role.Button
            contentDescription = label
            onClick { sender.press(key); true }
        }
        .pointerInput(key, repeats) {
            awaitEachGesture {
                awaitFirstDown().consume()
                pressedChange(true)
                try {
                    sendWhileDown(key, repeats, sender, haptic)
                } finally {
                    pressedChange(false)
                }
            }
        }
}

/** The look shared by all buttons: corners tighten and the color deepens while pressed. */
@Composable
fun KeySurface(
    pressed: Boolean,
    modifier: Modifier = Modifier,
    color: Color = MaterialTheme.colorScheme.surfaceContainerHigh,
    contentColor: Color = contentColorFor(color),
    pressedColor: Color = MaterialTheme.colorScheme.primary,
    pressedContentColor: Color = contentColorFor(pressedColor),
    restCorner: Dp = 28.dp,
    pressedCorner: Dp = 14.dp,
    content: @Composable () -> Unit,
) {
    val motion = MaterialTheme.motionScheme
    val corner by animateDpAsState(if (pressed) pressedCorner else restCorner, motion.fastSpatialSpec(), label = "corner")
    val background by animateColorAsState(if (pressed) pressedColor else color, motion.fastEffectsSpec(), label = "background")
    val foreground by animateColorAsState(
        if (pressed) pressedContentColor else contentColor, motion.fastEffectsSpec(), label = "foreground",
    )
    Box(
        modifier
            .clip(RoundedCornerShape(corner.coerceAtLeast(0.dp)))
            .background(background),
        contentAlignment = Alignment.Center,
    ) {
        CompositionLocalProvider(LocalContentColor provides foreground, content = content)
    }
}

@Composable
fun Symbol(@DrawableRes icon: Int, modifier: Modifier = Modifier, tint: Color = LocalContentColor.current) {
    Icon(painterResource(icon), contentDescription = null, modifier = modifier, tint = tint)
}

/** An icon button that sends one key. */
@Composable
fun KeyButton(
    key: TvKey,
    @DrawableRes icon: Int,
    label: String,
    modifier: Modifier = Modifier,
    repeats: Boolean = false,
    color: Color = MaterialTheme.colorScheme.surfaceContainerHigh,
    contentColor: Color = contentColorFor(color),
    restCorner: Dp = 28.dp,
    iconSize: Dp = 26.dp,
) {
    var pressed by remember { mutableStateOf(false) }
    KeySurface(
        pressed = pressed,
        modifier = modifier.remoteKey(key, label, repeats) { pressed = it },
        color = color,
        contentColor = contentColor,
        restCorner = restCorner,
    ) {
        Symbol(icon, Modifier.size(iconSize))
    }
}

/** A key in a row whose pressed member grows while its neighbours give way. */
@Composable
fun RowScope.GrowingKeyButton(
    key: TvKey,
    @DrawableRes icon: Int,
    label: String,
    modifier: Modifier = Modifier,
    weight: Float = 1f,
    repeats: Boolean = false,
    color: Color = MaterialTheme.colorScheme.surfaceContainerHigh,
    restCorner: Dp = 32.dp,
    iconSize: Dp = 26.dp,
) {
    var pressed by remember { mutableStateOf(false) }
    val animatedWeight by animateFloatAsState(
        if (pressed) weight * 1.3f else weight, MaterialTheme.motionScheme.fastSpatialSpec(), label = "weight",
    )
    KeySurface(
        pressed = pressed,
        modifier = modifier
            .weight(animatedWeight.coerceAtLeast(0.1f))
            .fillMaxHeight()
            .remoteKey(key, label, repeats) { pressed = it },
        color = color,
        restCorner = restCorner,
    ) {
        Symbol(icon, Modifier.size(iconSize))
    }
}

/** A tall plus/minus control. Each half is its own key; the caption sits between them. */
@Composable
fun Rocker(
    upKey: TvKey,
    downKey: TvKey,
    @DrawableRes upIcon: Int,
    @DrawableRes downIcon: Int,
    upLabel: String,
    downLabel: String,
    caption: String,
    modifier: Modifier = Modifier,
) {
    Box(modifier, contentAlignment = Alignment.Center) {
        Column(verticalArrangement = Arrangement.spacedBy(3.dp)) {
            RockerHalf(upKey, upIcon, upLabel, top = true, Modifier.weight(1f))
            RockerHalf(downKey, downIcon, downLabel, top = false, Modifier.weight(1f))
        }
        Box(
            Modifier
                .clip(RoundedCornerShape(50))
                .background(MaterialTheme.colorScheme.surface)
                .padding(horizontal = 10.dp, vertical = 3.dp),
        ) {
            Text(
                caption,
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}

@Composable
private fun RockerHalf(key: TvKey, @DrawableRes icon: Int, label: String, top: Boolean, modifier: Modifier) {
    var pressed by remember { mutableStateOf(false) }
    val motion = MaterialTheme.motionScheme
    val inner by animateDpAsState(if (pressed) 24.dp else 6.dp, motion.fastSpatialSpec(), label = "inner")
    val color by animateColorAsState(
        if (pressed) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.secondaryContainer,
        motion.fastEffectsSpec(), label = "color",
    )
    val content = if (pressed) MaterialTheme.colorScheme.onPrimary else MaterialTheme.colorScheme.onSecondaryContainer
    val innerCorner = inner.coerceAtLeast(0.dp)
    val shape: Shape = if (top) {
        RoundedCornerShape(topStart = 32.dp, topEnd = 32.dp, bottomStart = innerCorner, bottomEnd = innerCorner)
    } else {
        RoundedCornerShape(topStart = innerCorner, topEnd = innerCorner, bottomStart = 32.dp, bottomEnd = 32.dp)
    }
    Box(
        modifier
            .fillMaxWidth()
            .remoteKey(key, label, repeats = true) { pressed = it }
            .clip(shape)
            .background(color)
            .padding(top = if (top) 0.dp else 8.dp, bottom = if (top) 8.dp else 0.dp),
        contentAlignment = Alignment.Center,
    ) {
        Symbol(icon, Modifier.size(28.dp), tint = content)
    }
}


/** Gives the element a slight squeeze while [pressed]. */
@Composable
fun Modifier.squeeze(pressed: Boolean): Modifier {
    val scale by animateFloatAsState(
        if (pressed) 0.95f else 1f, MaterialTheme.motionScheme.fastSpatialSpec(), label = "squeeze",
    )
    return graphicsLayer {
        scaleX = scale
        scaleY = scale
    }
}
