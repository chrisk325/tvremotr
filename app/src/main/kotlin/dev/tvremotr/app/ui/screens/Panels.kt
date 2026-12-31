package dev.tvremotr.app.ui.screens

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.ime
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.union
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialShapes
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextField
import androidx.compose.material3.TextFieldDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.graphics.shapes.Morph
import dev.tvremotr.app.R
import dev.tvremotr.app.remote.VoiceState
import dev.tvremotr.app.ui.components.ActionButton
import dev.tvremotr.app.ui.components.KeyButton
import dev.tvremotr.app.ui.components.LocalKeySender
import dev.tvremotr.app.ui.components.MorphShape
import dev.tvremotr.app.ui.components.Symbol
import dev.tvremotr.protocol.TvKey
import dev.tvremotr.protocol.TvTextField
import java.text.BreakIterator

/** A panel that slides up over the remote, staying above the phone's keyboard. */
@Composable
private fun BottomPanel(visible: Boolean, onDismiss: () -> Unit, content: @Composable ColumnScope.() -> Unit) {
    val motion = MaterialTheme.motionScheme
    AnimatedVisibility(visible, enter = fadeIn(), exit = fadeOut()) {
        Box(
            Modifier
                .fillMaxSize()
                .background(MaterialTheme.colorScheme.scrim.copy(alpha = 0.4f))
                .pointerInput(onDismiss) { detectTapGestures { onDismiss() } },
            contentAlignment = Alignment.BottomCenter,
        ) {
            Column(
                Modifier
                    .animateEnterExit(
                        enter = slideInVertically(motion.defaultSpatialSpec()) { it },
                        exit = slideOutVertically(motion.fastSpatialSpec()) { it },
                    )
                    .widthIn(max = 600.dp)
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(topStart = 32.dp, topEnd = 32.dp))
                    .background(MaterialTheme.colorScheme.surfaceContainerLow)
                    .pointerInput(Unit) { detectTapGestures { } } // Taps on the panel don't dismiss it.
                    .windowInsetsPadding(WindowInsets.ime.union(WindowInsets.navigationBars))
                    .padding(16.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp),
                content = content,
            )
        }
    }
}

/** Types on the TV as you type on the phone. */
@Composable
fun KeyboardPanel(
    visible: Boolean,
    field: TvTextField?,
    /** Spoken text to add to what's there; [onDictationUsed] is called once it was. */
    dictation: String?,
    onDictationUsed: () -> Unit,
    onDictate: () -> Unit,
    onType: (old: String, new: String) -> Unit,
    onDismiss: () -> Unit,
) {
    BottomPanel(visible, onDismiss) {
        val sender = LocalKeySender.current
        // Start from what's already on the TV so that it can be corrected, not just extended.
        var text by remember {
            val initial = field?.value.orEmpty()
            mutableStateOf(TextFieldValue(initial, TextRange(initial.length)))
        }
        val focus = remember { FocusRequester() }
        LaunchedEffect(Unit) { focus.requestFocus() }

        fun change(new: TextFieldValue) {
            if (new.text != text.text) onType(text.text, new.text)
            text = new
        }

        LaunchedEffect(dictation) {
            if (dictation == null) return@LaunchedEffect
            val space = if (text.text.isEmpty() || text.text.last().isWhitespace()) "" else " "
            val new = text.text + space + dictation
            change(TextFieldValue(new, TextRange(new.length)))
            onDictationUsed()
        }

        fun submit() {
            sender.press(TvKey.Enter)
            onDismiss()
        }

        TextField(
            value = text,
            onValueChange = ::change,
            modifier = Modifier.fillMaxWidth().focusRequester(focus),
            label = { Text(field?.label?.ifEmpty { null } ?: "Type on the TV") },
            singleLine = true,
            shape = RoundedCornerShape(24.dp),
            colors = TextFieldDefaults.colors(
                focusedIndicatorColor = Color.Transparent,
                unfocusedIndicatorColor = Color.Transparent,
                focusedContainerColor = MaterialTheme.colorScheme.surfaceContainerHighest,
                unfocusedContainerColor = MaterialTheme.colorScheme.surfaceContainerHighest,
            ),
            // Mostly searches and logins, where capitals and corrections get in the way.
            keyboardOptions = KeyboardOptions(
                capitalization = KeyboardCapitalization.None,
                autoCorrectEnabled = false,
                imeAction = ImeAction.Go,
            ),
            keyboardActions = KeyboardActions { submit() },
            trailingIcon = {
                IconButton(onClick = onDictate, modifier = Modifier.semantics { contentDescription = "Speak" }) {
                    Symbol(R.drawable.ic_mic)
                }
            },
        )
        Row(Modifier.fillMaxWidth().height(52.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            val cell = Modifier.weight(1f).fillMaxHeight()
            KeyButton(TvKey.Left, R.drawable.ic_keyboard_arrow_left, "Left", cell, repeats = true)
            KeyButton(TvKey.Right, R.drawable.ic_keyboard_arrow_right, "Right", cell, repeats = true)
            ActionButton(R.drawable.ic_close, "Clear text", cell) { change(TextFieldValue("")) }
            // Works on whatever the TV has, even text this panel doesn't know about.
            ActionButton(R.drawable.ic_backspace, "Delete", cell) {
                val shorter = text.text.dropLastCharacter()
                if (text.text.isEmpty()) sender.press(TvKey.Delete)
                else change(TextFieldValue(shorter, TextRange(shorter.length)))
            }
            ActionButton(
                R.drawable.ic_keyboard_return, "Enter", Modifier.weight(1.6f).fillMaxHeight(),
                color = MaterialTheme.colorScheme.primary, onClick = ::submit,
            )
        }
    }
}

private fun String.dropLastCharacter(): String {
    if (isEmpty()) return this
    val characters = BreakIterator.getCharacterInstance().also { it.setText(this) }
    return substring(0, characters.preceding(length))
}

/** Shows that the TV or the phone is listening, with a blob that swells with the speaker's voice. */
@Composable
fun VoicePanel(state: VoiceState, onDone: () -> Unit) {
    BottomPanel(visible = state != VoiceState.Idle, onDismiss = onDone) {
        val listening = state as? VoiceState.Listening
        val level = listening?.level ?: 0f
        val swell by animateFloatAsState(level, MaterialTheme.motionScheme.fastSpatialSpec(), label = "voice")
        val morph = remember { Morph(MaterialShapes.Cookie9Sided, MaterialShapes.SoftBurst) }
        Column(
            Modifier.fillMaxWidth().padding(vertical = 16.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(24.dp),
        ) {
            Box(Modifier.size(150.dp), contentAlignment = Alignment.Center) {
                Box(
                    Modifier
                        .size(100.dp)
                        .graphicsLayer {
                            scaleX = 1f + swell * 0.5f
                            scaleY = 1f + swell * 0.5f
                            rotationZ = swell * 40f
                        }
                        .clip(MorphShape(morph, swell.coerceIn(0f, 1f)))
                        .background(MaterialTheme.colorScheme.tertiary),
                )
                Symbol(R.drawable.ic_mic, Modifier.size(40.dp), tint = MaterialTheme.colorScheme.onTertiary)
            }
            Text(
                when {
                    listening == null -> "One moment…"
                    listening.text.isEmpty() -> "Speak now"
                    else -> listening.text
                },
                style = MaterialTheme.typography.headlineSmall,
                textAlign = TextAlign.Center,
            )
            Button(
                onClick = onDone,
                shapes = ButtonDefaults.shapes(),
                modifier = Modifier.fillMaxWidth().height(56.dp),
            ) { Text("Done") }
        }
    }
}
