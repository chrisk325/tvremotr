package dev.tvremotr.app.ui.screens

import android.os.SystemClock
import android.text.format.DateUtils
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.LinearWavyProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Slider
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import dev.tvremotr.app.R
import dev.tvremotr.app.remote.NowPlaying
import dev.tvremotr.app.ui.components.ActionButton
import dev.tvremotr.app.ui.components.Symbol
import dev.tvremotr.protocol.MediaCommand
import kotlinx.coroutines.delay

/** What's playing on the TV, in one line; tapping it opens [NowPlayingSheet]. */
@Composable
fun NowPlayingCard(playing: NowPlaying?, onOpen: () -> Unit, onCommand: (MediaCommand) -> Unit) {
    // Remembers the last one so that it doesn't vanish while the card animates away.
    var shown by remember { mutableStateOf(playing) }
    if (playing != null) shown = playing
    AnimatedVisibility(playing != null) {
        val current = shown ?: return@AnimatedVisibility
        val media = current.media
        Row(
            Modifier
                .fillMaxWidth()
                .height(68.dp)
                .clip(RoundedCornerShape(24.dp))
                .background(MaterialTheme.colorScheme.secondaryContainer)
                .clickable(onClickLabel = "Show details", role = Role.Button, onClick = onOpen)
                .padding(8.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Artwork(current, corner = 16.dp, Modifier.size(52.dp))
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text(
                    media.title,
                    style = MaterialTheme.typography.titleSmall,
                    color = MaterialTheme.colorScheme.onSecondaryContainer,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                Text(
                    subtitle(current),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                if (media.durationMs > 0) {
                    val position = positionOf(current)
                    LinearWavyProgressIndicator(
                        progress = { position.toFloat() / media.durationMs },
                        modifier = Modifier.fillMaxWidth().padding(top = 2.dp),
                        amplitude = { if (media.isPlaying) 0.6f else 0f },
                    )
                }
            }
            PlayPauseButton(media.isPlaying, Modifier.size(48.dp)) { onCommand(MediaCommand.PlayPause) }
        }
    }
}

/** The full view, with artwork, seeking and skipping. */
@Composable
fun NowPlayingSheet(playing: NowPlaying, onCommand: (MediaCommand, Long) -> Unit, onDismiss: () -> Unit) {
    ModalBottomSheet(onDismissRequest = onDismiss, sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)) {
        Column(
            Modifier.fillMaxWidth().navigationBarsPadding().padding(start = 24.dp, end = 24.dp, bottom = 24.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(20.dp),
        ) {
            Artwork(playing, corner = 32.dp, Modifier.widthIn(max = 320.dp).fillMaxWidth().height(220.dp))
            Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Text(
                    playing.media.title,
                    style = MaterialTheme.typography.headlineSmall,
                    textAlign = TextAlign.Center,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
                Text(
                    subtitle(playing),
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    textAlign = TextAlign.Center,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            if (playing.media.durationMs > 0) SeekBar(playing) { onCommand(MediaCommand.Seek, it) }
            Row(Modifier.fillMaxWidth().height(72.dp), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                val side = Modifier.weight(1f).fillMaxHeight()
                ActionButton(R.drawable.ic_skip_previous, "Previous", side) { onCommand(MediaCommand.Previous, 0) }
                PlayPauseButton(playing.media.isPlaying, Modifier.weight(1.6f).fillMaxHeight()) {
                    onCommand(MediaCommand.PlayPause, 0)
                }
                ActionButton(R.drawable.ic_skip_next, "Next", side) { onCommand(MediaCommand.Next, 0) }
            }
        }
    }
}

@Composable
private fun SeekBar(playing: NowPlaying, onSeek: (Long) -> Unit) {
    val duration = playing.media.durationMs
    val position = positionOf(playing)
    var dragged by remember { mutableStateOf<Float?>(null) }
    val shown = dragged ?: position.toFloat()
    Column {
        Slider(
            value = shown.coerceIn(0f, duration.toFloat()),
            onValueChange = { dragged = it },
            onValueChangeFinished = {
                dragged?.let { onSeek(it.toLong()) }
                dragged = null
            },
            valueRange = 0f..duration.toFloat(),
            enabled = playing.media.canSeek,
            modifier = Modifier.semantics { contentDescription = "Position" },
        )
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
            for (time in listOf(shown.toLong(), duration)) {
                Text(
                    DateUtils.formatElapsedTime(time / 1_000),
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
    }
}

@Composable
private fun PlayPauseButton(isPlaying: Boolean, modifier: Modifier, onClick: () -> Unit) = ActionButton(
    icon = if (isPlaying) R.drawable.ic_pause else R.drawable.ic_play_arrow,
    label = if (isPlaying) "Pause" else "Play",
    modifier = modifier,
    color = MaterialTheme.colorScheme.primary,
    onClick = onClick,
)

@Composable
private fun Artwork(playing: NowPlaying, corner: Dp, modifier: Modifier) {
    Box(
        modifier.clip(RoundedCornerShape(corner)).background(MaterialTheme.colorScheme.surfaceContainerHighest),
        contentAlignment = Alignment.Center,
    ) {
        val image = remember(playing.artwork) { playing.artwork?.asImageBitmap() }
        if (image != null) {
            Image(image, contentDescription = null, Modifier.fillMaxSize(), contentScale = ContentScale.Crop)
        } else {
            Symbol(R.drawable.ic_music_note, tint = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}

/** The artist and the app, leaving out whatever the title already says. */
private fun subtitle(playing: NowPlaying): String {
    val media = playing.media
    val parts = listOf(media.artist, media.app).filter { it.isNotEmpty() && it != media.title }.distinct()
    return parts.joinToString(" · ").ifEmpty { if (media.isPlaying) "Playing" else "Paused" }
}

/** The current position, moving along while the TV plays. */
@Composable
private fun positionOf(playing: NowPlaying): Long {
    var now by remember { mutableLongStateOf(SystemClock.elapsedRealtime()) }
    LaunchedEffect(playing) {
        now = SystemClock.elapsedRealtime()
        while (playing.media.isPlaying) {
            delay(500)
            now = SystemClock.elapsedRealtime()
        }
    }
    return playing.positionAt(now)
}
