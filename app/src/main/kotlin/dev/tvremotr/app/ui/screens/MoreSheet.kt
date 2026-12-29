package dev.tvremotr.app.ui.screens

import androidx.annotation.DrawableRes
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.InputChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import dev.tvremotr.app.R
import dev.tvremotr.app.data.AppShortcut
import dev.tvremotr.app.protocol.TvKey
import dev.tvremotr.app.ui.components.CaptionedButton
import dev.tvremotr.app.ui.components.LocalKeySender
import dev.tvremotr.app.ui.components.Symbol

private class ExtraKey(val key: TvKey, @DrawableRes val icon: Int, val label: String, val tint: Color? = null)

private val Watching = listOf(
    ExtraKey(TvKey.Input, R.drawable.ic_input, "Input"),
    ExtraKey(TvKey.Tv, R.drawable.ic_live_tv, "Live TV"),
    ExtraKey(TvKey.Guide, R.drawable.ic_event_list, "Guide"),
    ExtraKey(TvKey.Info, R.drawable.ic_info, "Info"),
    ExtraKey(TvKey.Captions, R.drawable.ic_closed_caption, "Captions"),
    ExtraKey(TvKey.AudioTrack, R.drawable.ic_music_note, "Audio"),
    ExtraKey(TvKey.LastChannel, R.drawable.ic_history, "Last ch."),
    ExtraKey(TvKey.Zoom, R.drawable.ic_zoom_in, "Zoom"),
    ExtraKey(TvKey.Stop, R.drawable.ic_stop, "Stop"),
    ExtraKey(TvKey.Record, R.drawable.ic_fiber_manual_record, "Record"),
    ExtraKey(TvKey.Dvr, R.drawable.ic_video_library, "Recordings"),
    ExtraKey(TvKey.Teletext, R.drawable.ic_tv, "Teletext"),
)

private val System = listOf(
    ExtraKey(TvKey.Settings, R.drawable.ic_settings, "TV settings"),
    ExtraKey(TvKey.AllApps, R.drawable.ic_apps, "All apps"),
    ExtraKey(TvKey.AppSwitch, R.drawable.ic_select_window, "Recents"),
    ExtraKey(TvKey.Search, R.drawable.ic_search, "Search"),
    ExtraKey(TvKey.Sleep, R.drawable.ic_bedtime, "Sleep"),
    ExtraKey(TvKey.Wake, R.drawable.ic_light_mode, "Wake"),
    ExtraKey(TvKey.Help, R.drawable.ic_help, "Help"),
)

private val Inputs = listOf(TvKey.Hdmi1, TvKey.Hdmi2, TvKey.Hdmi3, TvKey.Hdmi4)
    .mapIndexed { index, key -> ExtraKey(key, R.drawable.ic_input, "HDMI ${index + 1}") }

private val ColorKeys = listOf(
    ExtraKey(TvKey.Red, R.drawable.ic_fiber_manual_record, "Red", Color(0xFFE5484D)),
    ExtraKey(TvKey.Green, R.drawable.ic_fiber_manual_record, "Green", Color(0xFF30A46C)),
    ExtraKey(TvKey.Yellow, R.drawable.ic_fiber_manual_record, "Yellow", Color(0xFFF5C518)),
    ExtraKey(TvKey.Blue, R.drawable.ic_fiber_manual_record, "Blue", Color(0xFF3E8BFF)),
)

@Composable
fun MoreSheet(
    apps: List<AppShortcut>,
    currentApp: String?,
    onLaunch: (AppShortcut) -> Unit,
    onAddApp: (AppShortcut) -> Unit,
    onRemoveApp: (AppShortcut) -> Unit,
    onDismiss: () -> Unit,
) {
    ModalBottomSheet(onDismissRequest = onDismiss, sheetState = rememberModalBottomSheetState()) {
        MoreContent(apps, currentApp, onLaunch, onAddApp, onRemoveApp)
    }
}

@Composable
internal fun MoreContent(
    apps: List<AppShortcut>,
    currentApp: String?,
    onLaunch: (AppShortcut) -> Unit,
    onAddApp: (AppShortcut) -> Unit,
    onRemoveApp: (AppShortcut) -> Unit,
) {
    Column(
        Modifier
            .verticalScroll(rememberScrollState())
            .navigationBarsPadding()
            .padding(start = 20.dp, end = 20.dp, bottom = 24.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Apps(apps, currentApp, onLaunch, onAddApp, onRemoveApp)
        KeyGrid("Colors", ColorKeys)
        KeyGrid("Watching", Watching)
        KeyGrid("Inputs", Inputs)
        KeyGrid("System", System)
        Text(
            "TVs ignore buttons they don't support.",
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}

@Composable
private fun Apps(
    apps: List<AppShortcut>,
    currentApp: String?,
    onLaunch: (AppShortcut) -> Unit,
    onAddApp: (AppShortcut) -> Unit,
    onRemoveApp: (AppShortcut) -> Unit,
) {
    var editing by remember { mutableStateOf(false) }
    var adding by remember { mutableStateOf(false) }

    Row(verticalAlignment = Alignment.CenterVertically) {
        SectionTitle("Apps", Modifier.weight(1f))
        TextButton(onClick = { editing = !editing }, shapes = ButtonDefaults.shapes()) {
            Text(if (editing) "Done" else "Edit")
        }
    }
    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        apps.forEach { app ->
            if (editing) {
                InputChip(
                    selected = false,
                    onClick = { onRemoveApp(app) },
                    label = { Text(app.name) },
                    trailingIcon = { Symbol(R.drawable.ic_close, Modifier.size(18.dp)) },
                )
            } else {
                AppChip(app) { onLaunch(app) }
            }
        }
    }
    if (editing) {
        FilledTonalButton(onClick = { adding = true }, shapes = ButtonDefaults.shapes()) {
            Symbol(R.drawable.ic_add, Modifier.size(18.dp))
            Spacer(Modifier.size(8.dp))
            Text("Add the app open on the TV")
        }
    }
    if (adding) {
        AddAppDialog(currentApp, onDismiss = { adding = false }) {
            adding = false
            onAddApp(it)
        }
    }
}

/** The TV reports which app is in front, so adding one only takes a name. */
@Composable
private fun AddAppDialog(currentApp: String?, onDismiss: () -> Unit, onAdd: (AppShortcut) -> Unit) {
    if (currentApp == null) {
        TextDialog(
            title = "Add app",
            help = "This TV isn't saying which app is open. Enter the app's package name, for example com.netflix.ninja.",
            label = "Package name",
            initial = "",
            confirm = "Add",
            isValid = { '.' in it && ' ' !in it },
            onDismiss = onDismiss,
        ) { onAdd(AppShortcut(suggestedName(it), it)) }
    } else {
        TextDialog(
            title = "Add app",
            help = "Open now: $currentApp",
            label = "Name",
            initial = suggestedName(currentApp),
            confirm = "Add",
            isValid = { it.isNotBlank() },
            onDismiss = onDismiss,
        ) { onAdd(AppShortcut(it, currentApp)) }
    }
}

private val GenericPackageParts = setOf(
    "com", "org", "net", "tv", "android", "androidtv", "app", "apps", "google", "mobile", "client", "atv", "main",
)

/** The most telling part of a package name, e.g. "Netflix" for com.netflix.ninja. */
internal fun suggestedName(packageName: String): String {
    val parts = packageName.split('.').filter { it.isNotEmpty() }
    val best = parts.firstOrNull { it.lowercase() !in GenericPackageParts } ?: parts.lastOrNull() ?: packageName
    return best.replaceFirstChar { it.uppercase() }
}

@Composable
private fun SectionTitle(text: String, modifier: Modifier = Modifier) {
    Text(text, modifier.padding(vertical = 4.dp), style = MaterialTheme.typography.titleMedium)
}

@Composable
private fun KeyGrid(title: String, keys: List<ExtraKey>) {
    val sender = LocalKeySender.current
    SectionTitle(title)
    for (row in keys.chunked(4)) {
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            row.forEach { extra ->
                CaptionedButton(extra.icon, extra.label, Modifier.weight(1f), extra.tint) { sender.press(extra.key) }
            }
            repeat(4 - row.size) { Spacer(Modifier.weight(1f)) }
        }
    }
}
