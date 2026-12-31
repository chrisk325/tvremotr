package dev.tvremotr.app.ui.screens

import androidx.annotation.DrawableRes
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Checkbox
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.InputChip
import androidx.compose.material3.LoadingIndicator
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
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import dev.tvremotr.app.R
import dev.tvremotr.app.data.AppShortcut
import dev.tvremotr.app.remote.RemoteState
import dev.tvremotr.app.ui.components.CaptionedButton
import dev.tvremotr.app.ui.components.LocalKeySender
import dev.tvremotr.app.ui.components.Symbol
import dev.tvremotr.protocol.CaptureAction
import dev.tvremotr.protocol.TvKey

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
    choices: AppChoices,
    onChoose: () -> Unit,
    recording: Boolean,
    onCapture: (CaptureAction) -> Unit,
    casting: Boolean,
    onCast: () -> Unit,
    onLaunch: (AppShortcut) -> Unit,
    onAddApp: (AppShortcut) -> Unit,
    onRemoveApp: (AppShortcut) -> Unit,
    onDismiss: () -> Unit,
) {
    ModalBottomSheet(onDismissRequest = onDismiss, sheetState = rememberModalBottomSheetState()) {
        MoreContent(apps, choices, onChoose, recording, onCapture, casting, onCast, onLaunch, onAddApp, onRemoveApp)
    }
}

@Composable
internal fun MoreContent(
    apps: List<AppShortcut>,
    choices: AppChoices,
    onChoose: () -> Unit,
    recording: Boolean,
    onCapture: (CaptureAction) -> Unit,
    casting: Boolean,
    onCast: () -> Unit,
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
        Apps(apps, choices, onChoose, onLaunch, onAddApp, onRemoveApp)
        TvScreen(recording, onCapture, casting, onCast)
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
    choices: AppChoices,
    onChoose: () -> Unit,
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
    FilledTonalButton(
        onClick = {
            onChoose()
            adding = true
        },
        shapes = ButtonDefaults.shapes(),
    ) {
        Symbol(R.drawable.ic_add, Modifier.size(18.dp))
        Spacer(Modifier.size(8.dp))
        Text("Add apps from the TV")
    }
    if (adding) AppPicker(apps, choices, onAddApp, onRemoveApp, onDismiss = { adding = false })
}

/** Apps on the TV that could become shortcuts. */
class AppChoices(
    val apps: List<AppShortcut>,
    /** Whether [apps] is the TV's own list, as opposed to the apps it was seen using. */
    val complete: Boolean,
    val loading: Boolean,
)

internal fun appChoices(state: RemoteState, seen: List<String>): AppChoices {
    val installed = state.installedApps
    return AppChoices(
        apps = installed?.map { AppShortcut(it.name, it.packageName) }
            ?: seen.filterNot { "launcher" in it }.map { AppShortcut(suggestedName(it), it) },
        complete = state.canListApps,
        loading = state.canListApps && installed == null,
    )
}

@Composable
private fun AppPicker(
    shortcuts: List<AppShortcut>,
    choices: AppChoices,
    onAdd: (AppShortcut) -> Unit,
    onRemove: (AppShortcut) -> Unit,
    onDismiss: () -> Unit,
) {
    var typing by remember { mutableStateOf(false) }
    if (typing) {
        TextDialog(
            title = "Add by package name",
            help = "For example com.netflix.ninja. It's in the app's Play Store link, after \"id=\".",
            label = "Package name",
            initial = "",
            confirm = "Add",
            isValid = { '.' in it && ' ' !in it },
            onDismiss = { typing = false },
        ) {
            onAdd(AppShortcut(suggestedName(it), it))
            onDismiss()
        }
        return
    }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Apps on the TV") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                if (!choices.complete) {
                    Text(
                        "This TV doesn't share its app list. Open an app on the TV and it will show up here.",
                        style = MaterialTheme.typography.bodyMedium,
                    )
                }
                if (choices.loading) {
                    LoadingIndicator(Modifier.align(Alignment.CenterHorizontally))
                } else {
                    LazyColumn(Modifier.heightIn(max = 420.dp)) {
                        items(choices.apps, key = { it.link }) { app ->
                            AppChoice(app, added = shortcuts.any { it.link == app.link }) { add ->
                                if (add) onAdd(app) else onRemove(shortcuts.first { it.link == app.link })
                            }
                        }
                    }
                }
            }
        },
        confirmButton = { Button(onClick = onDismiss, shapes = ButtonDefaults.shapes()) { Text("Done") } },
        dismissButton = {
            TextButton(onClick = { typing = true }, shapes = ButtonDefaults.shapes()) { Text("Type a name") }
        },
    )
}

@Composable
private fun AppChoice(app: AppShortcut, added: Boolean, onChange: (Boolean) -> Unit) {
    Row(
        Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(16.dp))
            .toggleable(added, role = Role.Checkbox, onValueChange = onChange)
            .padding(vertical = 10.dp, horizontal = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Column(Modifier.weight(1f)) {
            Text(app.name, style = MaterialTheme.typography.titleMedium, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Text(
                app.link, style = MaterialTheme.typography.bodySmall, maxLines = 1, overflow = TextOverflow.Ellipsis,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        Checkbox(added, onCheckedChange = null)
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
private fun TvScreen(recording: Boolean, onCapture: (CaptureAction) -> Unit, casting: Boolean, onCast: () -> Unit) {
    SectionTitle("TV screen")
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
        CaptionedButton(
            if (casting) R.drawable.ic_stop else R.drawable.ic_cast,
            if (casting) "Stop casting" else "Cast phone",
            Modifier.weight(1f),
            onClick = onCast,
        )
        CaptionedButton(R.drawable.ic_screenshot, "Screenshot", Modifier.weight(1f)) {
            onCapture(CaptureAction.Screenshot)
        }
        CaptionedButton(
            if (recording) R.drawable.ic_stop else R.drawable.ic_screen_record,
            if (recording) "Stop recording" else "Record screen",
            Modifier.weight(1f),
        ) { onCapture(if (recording) CaptureAction.StopRecording else CaptureAction.StartRecording) }
    }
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
