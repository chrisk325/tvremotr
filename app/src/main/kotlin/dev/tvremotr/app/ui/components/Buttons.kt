package dev.tvremotr.app.ui.components

import androidx.annotation.DrawableRes
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.wrapContentWidth
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.contentColorFor
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp

/** An icon button that looks like a remote key but acts inside the app. */
@Composable
fun ActionButton(
    @DrawableRes icon: Int,
    label: String,
    modifier: Modifier = Modifier,
    color: Color = MaterialTheme.colorScheme.surfaceContainerHigh,
    contentColor: Color = contentColorFor(color),
    restCorner: Dp = 28.dp,
    onClick: () -> Unit,
) {
    val interactions = remember { MutableInteractionSource() }
    val pressed by interactions.collectIsPressedAsState()
    val haptic = rememberHaptic()
    KeySurface(
        pressed = pressed,
        modifier = modifier
            .semantics { contentDescription = label }
            .clickable(interactions, indication = null, role = Role.Button) { haptic(); onClick() },
        color = color,
        contentColor = contentColor,
        restCorner = restCorner,
    ) {
        Symbol(icon, Modifier.size(26.dp))
    }
}

/** A button with its icon above a small caption. */
@Composable
fun CaptionedButton(
    @DrawableRes icon: Int,
    label: String,
    modifier: Modifier = Modifier,
    iconTint: Color? = null,
    onClick: () -> Unit,
) {
    val interactions = remember { MutableInteractionSource() }
    val pressed by interactions.collectIsPressedAsState()
    val haptic = rememberHaptic()
    Column(
        modifier.clickable(interactions, indication = null, role = Role.Button) { haptic(); onClick() },
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        KeySurface(
            pressed = pressed,
            modifier = Modifier.fillMaxWidth().height(56.dp),
            color = MaterialTheme.colorScheme.surfaceContainerHighest,
            restCorner = 20.dp,
            pressedCorner = 28.dp,
        ) {
            if (iconTint != null && !pressed) Symbol(icon, tint = iconTint) else Symbol(icon)
        }
        Text(
            label,
            Modifier.wrapContentWidth(),
            style = MaterialTheme.typography.labelMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
}
