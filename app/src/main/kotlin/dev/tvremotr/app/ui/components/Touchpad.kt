package dev.tvremotr.app.ui.components

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.positionChange
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.role
import androidx.compose.ui.unit.dp
import dev.tvremotr.app.R
import dev.tvremotr.app.protocol.TvKey
import kotlin.math.abs

/** Swiping moves the TV's focus one step per [STEP]; tapping selects; holding is a long press. */
@Composable
fun Touchpad(modifier: Modifier = Modifier) {
    val sender by rememberUpdatedState(LocalKeySender.current)
    val haptic = rememberHaptic()
    var finger by remember { mutableStateOf<Offset?>(null) }
    var lastFinger by remember { mutableStateOf(Offset.Zero) }
    val glowAlpha by animateFloatAsState(
        if (finger != null) 0.45f else 0f, MaterialTheme.motionScheme.defaultEffectsSpec(), label = "glow",
    )
    val glow = MaterialTheme.colorScheme.primary

    Box(
        modifier
            .clip(RoundedCornerShape(48.dp))
            .background(MaterialTheme.colorScheme.surfaceContainerHigh)
            .clearAndSetSemantics {
                role = Role.Button
                contentDescription = "Touchpad. Tap to select, swipe to move."
                onClick { sender.press(TvKey.Center); true }
                customActions = listOf(
                    "Up" to TvKey.Up, "Down" to TvKey.Down, "Left" to TvKey.Left, "Right" to TvKey.Right,
                ).map { (name, key) -> CustomAccessibilityAction(name) { sender.press(key); true } }
            }
            .pointerInput(Unit) {
                val step = STEP.toPx()
                awaitEachGesture {
                    val down = awaitFirstDown()
                    down.consume()
                    finger = down.position
                    lastFinger = down.position
                    var travelled = Offset.Zero
                    var swiping = false
                    var holding = false
                    var lastEventMs = down.uptimeMillis
                    try {
                        while (true) {
                            val event = if (swiping || holding) {
                                awaitPointerEvent()
                            } else {
                                // Count from the first touch: a finger never rests perfectly still.
                                val held = lastEventMs - down.uptimeMillis
                                val remaining = viewConfiguration.longPressTimeoutMillis - held
                                if (remaining > 0) withTimeoutOrNull(remaining) { awaitPointerEvent() } else null
                            }
                            if (event == null) {
                                holding = true
                                haptic()
                                sender.holdStart(TvKey.Center)
                                continue
                            }
                            val change = event.changes.firstOrNull { it.id == down.id } ?: break
                            lastEventMs = change.uptimeMillis
                            if (!change.pressed) {
                                if (!swiping && !holding) {
                                    haptic()
                                    sender.press(TvKey.Center)
                                }
                                break
                            }
                            finger = change.position
                            lastFinger = change.position
                            if (holding) continue
                            travelled += change.positionChange()
                            change.consume()
                            if (travelled.getDistance() > viewConfiguration.touchSlop) swiping = true
                            while (maxOf(abs(travelled.x), abs(travelled.y)) >= step) {
                                haptic()
                                // Follow the dominant axis only, so a sloppy swipe stays straight.
                                travelled = if (abs(travelled.x) > abs(travelled.y)) {
                                    val right = travelled.x > 0
                                    sender.press(if (right) TvKey.Right else TvKey.Left)
                                    Offset(travelled.x - if (right) step else -step, 0f)
                                } else {
                                    val downwards = travelled.y > 0
                                    sender.press(if (downwards) TvKey.Down else TvKey.Up)
                                    Offset(0f, travelled.y - if (downwards) step else -step)
                                }
                            }
                        }
                    } finally {
                        if (holding) sender.holdEnd(TvKey.Center)
                        finger = null
                    }
                }
            }
            .drawBehind {
                if (glowAlpha > 0f) {
                    drawRect(
                        Brush.radialGradient(
                            listOf(glow.copy(alpha = glowAlpha.coerceIn(0f, 1f)), Color.Transparent), lastFinger, 110.dp.toPx(),
                        ),
                    )
                }
            },
        contentAlignment = Alignment.Center,
    ) {
        Column(
            Modifier.alpha((1f - glowAlpha * 2).coerceIn(0f, 1f)),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Symbol(R.drawable.ic_touch_app, Modifier.size(32.dp), tint = MaterialTheme.colorScheme.onSurfaceVariant)
            Text(
                "Swipe to move, tap to select",
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}

private val STEP = 44.dp
