package dev.tvremotr.app.ui.components

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import dev.tvremotr.app.R
import dev.tvremotr.app.protocol.TvKey

/** Digits for channel numbers and PINs, plus delete and enter. */
@Composable
fun NumberPad(modifier: Modifier = Modifier) {
    Column(modifier, verticalArrangement = Arrangement.spacedBy(6.dp)) {
        for (row in listOf(listOf(1, 2, 3), listOf(4, 5, 6), listOf(7, 8, 9))) {
            Row(Modifier.fillMaxWidth().weight(1f), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                row.forEach { DigitKey(it, Modifier.weight(1f).fillMaxHeight()) }
            }
        }
        Row(Modifier.fillMaxWidth().weight(1f), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            val cell = Modifier.weight(1f).fillMaxHeight()
            KeyButton(TvKey.Delete, R.drawable.ic_backspace, "Delete", cell, repeats = true,
                color = MaterialTheme.colorScheme.secondaryContainer)
            DigitKey(0, cell)
            KeyButton(TvKey.Enter, R.drawable.ic_keyboard_return, "Enter", cell,
                color = MaterialTheme.colorScheme.primaryContainer)
        }
    }
}

@Composable
private fun DigitKey(digit: Int, modifier: Modifier) {
    var pressed by remember { mutableStateOf(false) }
    KeySurface(
        pressed = pressed,
        modifier = modifier.remoteKey(TvKey.digit(digit), digit.toString()) { pressed = it },
    ) {
        Text(digit.toString(), style = MaterialTheme.typography.headlineSmall)
    }
}
