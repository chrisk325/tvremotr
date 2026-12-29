package dev.tvremotr.app.ui.components

import androidx.annotation.DrawableRes
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.MaterialShapes
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.BiasAbsoluteAlignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.graphics.shapes.Morph
import dev.tvremotr.app.R
import dev.tvremotr.app.protocol.TvKey
import kotlin.math.abs
import kotlin.math.hypot

/** Share of the pad's width taken by the OK button. */
private const val CENTER_FRACTION = 0.4f

/** The key under [position] on a pad of [size], or null outside the circle. */
internal fun dpadKeyAt(position: Offset, size: Float): TvKey? {
    val x = position.x - size / 2
    val y = position.y - size / 2
    val distance = hypot(x, y)
    return when {
        distance <= size * CENTER_FRACTION / 2 -> TvKey.Center
        distance > size / 2 -> null
        abs(x) > abs(y) -> if (x > 0) TvKey.Right else TvKey.Left
        else -> if (y > 0) TvKey.Down else TvKey.Up
    }
}

/** The directional pad: a ring that tips towards the finger around a shape-shifting OK button. */
@Composable
fun DPad(modifier: Modifier = Modifier) {
    val sender by rememberUpdatedState(LocalKeySender.current)
    val haptic = rememberHaptic()
    var pressed by remember { mutableStateOf<TvKey?>(null) }

    val motion = MaterialTheme.motionScheme
    val colors = MaterialTheme.colorScheme
    val tiltX by animateFloatAsState(
        when (pressed) { TvKey.Up -> 7f; TvKey.Down -> -7f; else -> 0f }, motion.fastSpatialSpec(), label = "tiltX",
    )
    val tiltY by animateFloatAsState(
        when (pressed) { TvKey.Right -> 7f; TvKey.Left -> -7f; else -> 0f }, motion.fastSpatialSpec(), label = "tiltY",
    )
    val glow = colors.primary

    Box(
        modifier
            .aspectRatio(1f)
            .pointerInput(Unit) {
                awaitEachGesture {
                    val down = awaitFirstDown()
                    val key = dpadKeyAt(down.position, size.width.toFloat()) ?: return@awaitEachGesture
                    down.consume()
                    pressed = key
                    try {
                        sendWhileDown(key, repeats = key != TvKey.Center, sender, haptic)
                    } finally {
                        pressed = null
                    }
                }
            }
            .graphicsLayer {
                rotationX = tiltX
                rotationY = tiltY
                cameraDistance = 14f * density
            }
            .clip(CircleShape)
            .background(colors.surfaceContainerHigh)
            .drawBehind {
                val center = when (pressed) {
                    TvKey.Up -> Offset(size.width / 2, 0f)
                    TvKey.Down -> Offset(size.width / 2, size.height)
                    TvKey.Left -> Offset(0f, size.height / 2)
                    TvKey.Right -> Offset(size.width, size.height / 2)
                    else -> return@drawBehind
                }
                drawRect(Brush.radialGradient(listOf(glow.copy(alpha = 0.5f), Color.Transparent), center, size.width * 0.55f))
            },
        contentAlignment = Alignment.Center,
    ) {
        Arrow(TvKey.Up, pressed, R.drawable.ic_keyboard_arrow_up, "Up", BiasAbsoluteAlignment(0f, -0.88f))
        Arrow(TvKey.Down, pressed, R.drawable.ic_keyboard_arrow_down, "Down", BiasAbsoluteAlignment(0f, 0.88f))
        Arrow(TvKey.Left, pressed, R.drawable.ic_keyboard_arrow_left, "Left", BiasAbsoluteAlignment(-0.88f, 0f))
        Arrow(TvKey.Right, pressed, R.drawable.ic_keyboard_arrow_right, "Right", BiasAbsoluteAlignment(0.88f, 0f))
        OkButton(pressed == TvKey.Center)
    }
}

/** Purely visual to touch, which the pad handles as a whole, but a real button to screen readers. */
@Composable
private fun BoxScope.Arrow(key: TvKey, pressed: TvKey?, @DrawableRes icon: Int, label: String, alignment: Alignment) {
    val sender = LocalKeySender.current
    val tint by animateColorAsState(
        if (pressed == key) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
        MaterialTheme.motionScheme.fastEffectsSpec(), label = "arrow",
    )
    Box(
        Modifier.align(alignment).size(56.dp).keySemantics(label) { sender.press(key) },
        contentAlignment = Alignment.Center,
    ) {
        Symbol(icon, Modifier.size(36.dp), tint = tint)
    }
}

@Composable
private fun OkButton(pressed: Boolean) {
    val sender = LocalKeySender.current
    val motion = MaterialTheme.motionScheme
    val morph = remember { Morph(MaterialShapes.Cookie9Sided, MaterialShapes.Circle) }
    val progress by animateFloatAsState(if (pressed) 1f else 0f, motion.fastSpatialSpec(), label = "ok")
    val scale = 1f - 0.08f * progress
    Box(
        Modifier
            .fillMaxSize(CENTER_FRACTION)
            .graphicsLayer {
                scaleX = scale
                scaleY = scale
            }
            .clip(MorphShape(morph, progress.coerceIn(0f, 1f)))
            .background(MaterialTheme.colorScheme.primary)
            .keySemantics("OK") { sender.press(TvKey.Center) },
        contentAlignment = Alignment.Center,
    ) {
        Text(
            "OK",
            style = MaterialTheme.typography.titleLarge,
            fontWeight = FontWeight.Bold,
            color = MaterialTheme.colorScheme.onPrimary,
        )
    }
}

private fun Modifier.keySemantics(label: String, onPress: () -> Unit) = clearAndSetSemantics {
    role = Role.Button
    contentDescription = label
    onClick { onPress(); true }
}
