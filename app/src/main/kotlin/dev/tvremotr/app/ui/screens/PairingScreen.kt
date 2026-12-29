package dev.tvremotr.app.ui.screens

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.ContainedLoadingIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import dev.tvremotr.app.protocol.PAIRING_CODE_LENGTH
import dev.tvremotr.app.ui.PairingState

@Composable
fun PairingScreen(
    tvName: String,
    state: PairingState,
    onSubmit: (String) -> Unit,
    onRetry: () -> Unit,
    onBack: () -> Unit,
) {
    Scaffold { insets ->
        Box(Modifier.fillMaxSize().padding(insets).imePadding(), contentAlignment = Alignment.TopCenter) {
            Column(
                Modifier.widthIn(max = 520.dp).verticalScroll(rememberScrollState()).padding(16.dp),
                verticalArrangement = Arrangement.spacedBy(16.dp),
            ) {
                BackButton(onBack)
                Text(
                    "Pair with\n$tvName",
                    Modifier.padding(start = 8.dp, top = 24.dp),
                    style = MaterialTheme.typography.displaySmall,
                )
                AnimatedContent(
                    targetState = state,
                    // Checking the code keeps the entry field on screen.
                    contentKey = { if (it is PairingState.Verifying) PairingState.EnterCode::class else it::class },
                    label = "pairing",
                ) { current ->
                    when (current) {
                        PairingState.Connecting -> Working("Asking the TV for a code…")
                        is PairingState.EnterCode -> CodeEntry(current.wrongAttempts, busy = false, onSubmit)
                        PairingState.Verifying -> CodeEntry(0, busy = true, onSubmit)
                        is PairingState.Failed -> Failure(current.message, onRetry)
                    }
                }
            }
        }
    }
}

@Composable
private fun Working(text: String) {
    Column(
        Modifier.fillMaxWidth().padding(top = 64.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(24.dp),
    ) {
        ContainedLoadingIndicator(Modifier.size(96.dp))
        Text(text, style = MaterialTheme.typography.bodyLarge)
    }
}

@Composable
private fun Failure(message: String, onRetry: () -> Unit) {
    Column(Modifier.padding(horizontal = 8.dp), verticalArrangement = Arrangement.spacedBy(24.dp)) {
        Text(message, style = MaterialTheme.typography.bodyLarge, color = MaterialTheme.colorScheme.onSurfaceVariant)
        Button(onClick = onRetry, shapes = ButtonDefaults.shapes(), modifier = Modifier.fillMaxWidth().height(56.dp)) {
            Text("Try again")
        }
    }
}

@Composable
private fun CodeEntry(wrongAttempts: Int, busy: Boolean, onSubmit: (String) -> Unit) {
    var code by rememberSaveable { mutableStateOf("") }
    val focus = remember { FocusRequester() }
    val shake = remember { Animatable(0f) }

    LaunchedEffect(Unit) { focus.requestFocus() }
    LaunchedEffect(wrongAttempts) {
        if (wrongAttempts == 0) return@LaunchedEffect
        code = ""
        for (x in listOf(-14f, 12f, -8f, 5f, 0f)) shake.animateTo(x, tween(55))
    }

    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(20.dp)) {
        Text(
            "Enter the 6-character code shown on the TV.",
            Modifier.padding(horizontal = 8.dp),
            style = MaterialTheme.typography.bodyLarge,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        BasicTextField(
            value = code,
            onValueChange = { input ->
                // The code is hexadecimal, so anything else is a typo or a separator.
                val clean = input.uppercase().filter { it in '0'..'9' || it in 'A'..'F' }.take(PAIRING_CODE_LENGTH)
                val completed = clean.length == PAIRING_CODE_LENGTH && clean != code
                if (!busy) {
                    code = clean
                    if (completed) onSubmit(clean)
                }
            },
            modifier = Modifier
                .offset { IntOffset(shake.value.dp.roundToPx(), 0) }
                .focusRequester(focus)
                .semantics { contentDescription = "Pairing code" },
            singleLine = true,
            cursorBrush = SolidColor(Color.Transparent),
            keyboardOptions = KeyboardOptions(
                capitalization = KeyboardCapitalization.Characters,
                autoCorrectEnabled = false,
                // Password keyboards show digits and letters together and skip suggestions.
                keyboardType = KeyboardType.Password,
                imeAction = ImeAction.Done,
            ),
            decorationBox = {
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    repeat(PAIRING_CODE_LENGTH) { index ->
                        CodeCell(code.getOrNull(index), active = index == code.length && !busy, Modifier.weight(1f))
                    }
                }
            },
        )
        Row(
            Modifier.fillMaxWidth().height(48.dp),
            horizontalArrangement = Arrangement.Center,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            when {
                busy -> ContainedLoadingIndicator()
                wrongAttempts > 0 && code.isEmpty() -> Text(
                    "That's not the code on the TV. Try again.",
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.error,
                    textAlign = TextAlign.Center,
                )
            }
        }
    }
}

@Composable
private fun CodeCell(char: Char?, active: Boolean, modifier: Modifier) {
    val colors = MaterialTheme.colorScheme
    val shape = RoundedCornerShape(if (char != null) 20.dp else 14.dp)
    Box(
        modifier
            .aspectRatio(0.8f)
            .clip(shape)
            .background(if (char != null) colors.primaryContainer else colors.surfaceContainerHigh)
            .then(if (active) Modifier.border(2.dp, colors.primary, shape) else Modifier),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            char?.toString().orEmpty(),
            style = MaterialTheme.typography.headlineMedium,
            color = colors.onPrimaryContainer,
        )
    }
}
