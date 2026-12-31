package dev.tvremotr.app.ui.screens

import android.os.Build
import androidx.annotation.DrawableRes
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import dev.tvremotr.app.BuildConfig
import dev.tvremotr.app.R
import dev.tvremotr.app.RemoteTileService
import dev.tvremotr.app.data.Settings
import dev.tvremotr.app.data.ThemeMode
import dev.tvremotr.app.data.TypingMode
import dev.tvremotr.app.ui.components.ChoiceRow
import dev.tvremotr.app.ui.components.Symbol

@Composable
fun SettingsScreen(settings: Settings, onChange: ((Settings) -> Settings) -> Unit, onBack: () -> Unit) {
    Scaffold { insets ->
        Box(Modifier.fillMaxSize().padding(insets), contentAlignment = Alignment.TopCenter) {
            Column(
                Modifier.widthIn(max = 600.dp).verticalScroll(rememberScrollState()).padding(16.dp),
                verticalArrangement = Arrangement.spacedBy(3.dp),
            ) {
                BackButton(onBack)
                Text(
                    "Settings",
                    Modifier.padding(start = 8.dp, top = 24.dp, bottom = 8.dp),
                    style = MaterialTheme.typography.displaySmall,
                )

                val hasWallpaperColors = Build.VERSION.SDK_INT >= Build.VERSION_CODES.S
                GroupTitle("Look")
                SettingCard(0, if (hasWallpaperColors) 2 else 1) {
                    SettingText(R.drawable.ic_dark_mode, "Theme")
                    ChoiceRow(
                        options = ThemeMode.entries,
                        selected = settings.theme,
                        label = { it.name },
                        onSelect = { mode -> onChange { it.copy(theme = mode) } },
                        color = MaterialTheme.colorScheme.surfaceContainerHighest,
                    )
                }
                if (hasWallpaperColors) {
                    Toggle(1, 2, R.drawable.ic_palette, "Wallpaper colors", "Match your home screen", settings.wallpaperColors) { on ->
                        onChange { it.copy(wallpaperColors = on) }
                    }
                }

                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                    val context = LocalContext.current
                    GroupTitle("Quick settings")
                    SettingCard(0, 1) {
                        SettingText(R.drawable.ic_remote, "Remote tile", detail = "Open the remote from the quick settings panel")
                        FilledTonalButton(
                            onClick = { RemoteTileService.offer(context) },
                            shapes = ButtonDefaults.shapes(),
                            modifier = Modifier.fillMaxWidth(),
                        ) { Text("Add tile") }
                    }
                }

                GroupTitle("Buttons")
                Toggle(0, 3, R.drawable.ic_vibration, "Vibrate on press", null, settings.haptics) { on ->
                    onChange { it.copy(haptics = on) }
                }
                Toggle(1, 3, R.drawable.ic_volume_up, "Volume buttons control the TV", "While the remote is open", settings.volumeKeys) { on ->
                    onChange { it.copy(volumeKeys = on) }
                }
                Toggle(2, 3, R.drawable.ic_visibility, "Keep screen on", "While the remote is open", settings.keepScreenOn) { on ->
                    onChange { it.copy(keepScreenOn = on) }
                }

                GroupTitle("Keyboard")
                Toggle(0, 2, R.drawable.ic_keyboard, "Open automatically", "When a text field is selected on the TV", settings.autoKeyboard) { on ->
                    onChange { it.copy(autoKeyboard = on) }
                }
                SettingCard(1, 2) {
                    SettingText(
                        R.drawable.ic_send,
                        "Send typing as",
                        detail = "Text works in most apps. Key presses help with apps that have their own on-screen keyboard, " +
                            "but can't type capitals or every symbol.",
                    )
                    ChoiceRow(
                        options = TypingMode.entries,
                        selected = settings.typingMode,
                        label = { if (it == TypingMode.Text) "Text" else "Key presses" },
                        onSelect = { mode -> onChange { it.copy(typingMode = mode) } },
                        color = MaterialTheme.colorScheme.surfaceContainerHighest,
                    )
                }

                Text(
                    "TV Remotr ${BuildConfig.VERSION_NAME}\nTalks to the TV directly over your network. Only voice typing may go online, through your phone's own speech service.",
                    Modifier.padding(horizontal = 8.dp, vertical = 24.dp),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
    }
}

@Composable
private fun GroupTitle(text: String) {
    Text(
        text,
        Modifier.padding(start = 8.dp, top = 20.dp, bottom = 8.dp),
        style = MaterialTheme.typography.titleSmall,
        color = MaterialTheme.colorScheme.primary,
    )
}

@Composable
private fun SettingCard(index: Int, count: Int, content: @Composable () -> Unit) {
    Column(
        Modifier
            .fillMaxWidth()
            .clip(connectedShape(index, count))
            .background(MaterialTheme.colorScheme.surfaceContainer)
            .padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp),
    ) { content() }
}

@Composable
private fun SettingText(@DrawableRes icon: Int, title: String, modifier: Modifier = Modifier, detail: String? = null) {
    Row(modifier, horizontalArrangement = Arrangement.spacedBy(16.dp), verticalAlignment = Alignment.CenterVertically) {
        Symbol(icon, Modifier.size(24.dp), tint = MaterialTheme.colorScheme.onSurfaceVariant)
        Column {
            Text(title, style = MaterialTheme.typography.titleMedium)
            if (detail != null) {
                Text(detail, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
    }
}

@Composable
private fun Toggle(
    index: Int,
    count: Int,
    @DrawableRes icon: Int,
    title: String,
    detail: String?,
    checked: Boolean,
    onChange: (Boolean) -> Unit,
) {
    Row(
        Modifier
            .fillMaxWidth()
            .clip(connectedShape(index, count))
            .background(MaterialTheme.colorScheme.surfaceContainer)
            .toggleable(checked, role = Role.Switch, onValueChange = onChange)
            .padding(16.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        SettingText(icon, title, Modifier.weight(1f), detail)
        Switch(checked, onCheckedChange = null)
    }
}
