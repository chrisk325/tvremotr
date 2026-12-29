package dev.tvremotr.app.ui.screens

import androidx.compose.animation.animateContentSize
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.IconButton
import androidx.compose.material3.IconButtonDefaults
import androidx.compose.material3.LoadingIndicator
import androidx.compose.material3.MaterialShapes
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.toShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import dev.tvremotr.app.R
import dev.tvremotr.app.data.DiscoveredTv
import dev.tvremotr.app.data.SavedTv
import dev.tvremotr.app.ui.components.Symbol

@Composable
fun DevicesScreen(
    saved: List<SavedTv>,
    activeId: String?,
    nearby: List<DiscoveredTv>,
    onLan: Boolean,
    onBack: (() -> Unit)?,
    onUseSaved: (SavedTv) -> Unit,
    onUseNearby: (DiscoveredTv) -> Unit,
    onRename: (SavedTv, String) -> Unit,
    onForget: (SavedTv) -> Unit,
) {
    var enteringAddress by rememberSaveable { mutableStateOf(false) }
    var renaming by remember { mutableStateOf<SavedTv?>(null) }
    val unpaired = nearby.filter { tv -> saved.none { it.id == tv.id } }

    Scaffold { insets ->
        Box(Modifier.fillMaxSize().padding(insets), contentAlignment = Alignment.TopCenter) {
            LazyColumn(
                Modifier.widthIn(max = 600.dp).fillMaxWidth(),
                contentPadding = PaddingValues(16.dp),
                verticalArrangement = Arrangement.spacedBy(3.dp),
            ) {
                item {
                    if (onBack != null) BackButton(onBack)
                    Text(
                        if (saved.isEmpty()) "Let's find\nyour TV" else "Your TVs",
                        Modifier.padding(start = 8.dp, top = 24.dp, bottom = 24.dp),
                        style = MaterialTheme.typography.displaySmall,
                    )
                }
                itemsIndexed(saved, key = { _, tv -> "saved-${tv.id}" }) { index, tv ->
                    TvRow(
                        name = tv.name,
                        detail = if (tv.id == activeId) "Active · ${tv.host}" else tv.host,
                        shape = connectedShape(index, saved.size),
                        highlighted = tv.id == activeId,
                        modifier = Modifier.animateItem(),
                        onClick = { onUseSaved(tv) },
                    ) {
                        TvMenu(tv.name, onRename = { renaming = tv }, onForget = { onForget(tv) })
                    }
                }
                item { ScanningHeader(onLan) }
                itemsIndexed(unpaired, key = { _, tv -> "near-${tv.id}" }) { index, tv ->
                    TvRow(
                        name = tv.name,
                        detail = tv.host,
                        shape = connectedShape(index, unpaired.size),
                        highlighted = false,
                        modifier = Modifier.animateItem(),
                        onClick = { onUseNearby(tv) },
                    ) {
                        Text(
                            "Pair",
                            Modifier.padding(end = 12.dp),
                            style = MaterialTheme.typography.labelLarge,
                            color = MaterialTheme.colorScheme.primary,
                        )
                    }
                }
                item {
                    Column(Modifier.padding(top = 16.dp), verticalArrangement = Arrangement.spacedBy(16.dp)) {
                        if (unpaired.isEmpty()) ScanTips()
                        FilledTonalButton(
                            onClick = { enteringAddress = true },
                            shapes = ButtonDefaults.shapes(),
                            modifier = Modifier.fillMaxWidth().height(56.dp),
                        ) {
                            Symbol(R.drawable.ic_dialpad, Modifier.size(20.dp))
                            Spacer(Modifier.size(8.dp))
                            Text("Enter IP address")
                        }
                    }
                }
            }
        }
    }

    if (enteringAddress) {
        TextDialog(
            title = "TV's IP address",
            help = "On the TV, look in Settings → Network & internet → your network.",
            label = "192.168.1.20",
            initial = "",
            confirm = "Connect",
            keyboardType = KeyboardType.Uri,
            isValid = ::isAddress,
            onDismiss = { enteringAddress = false },
        ) { address ->
            enteringAddress = false
            val known = nearby.firstOrNull { it.host == address }
            onUseNearby(known ?: DiscoveredTv(id = address, name = "TV at $address", host = address))
        }
    }
    renaming?.let { tv ->
        TextDialog(
            title = "Rename TV",
            label = "Name",
            initial = tv.name,
            confirm = "Save",
            isValid = { it.isNotBlank() },
            onDismiss = { renaming = null },
        ) { name ->
            renaming = null
            onRename(tv, name)
        }
    }
}

/** An IP address or a host name; anything that can't be one is rejected before trying to connect. */
internal fun isAddress(text: String): Boolean {
    if (text.isEmpty() || !text.all { it.isLetterOrDigit() || it in ".-:" }) return false
    val looksNumeric = text.all { it.isDigit() || it == '.' }
    if (!looksNumeric) return true
    val parts = text.split('.')
    return parts.size == 4 && parts.all { (it.toIntOrNull() ?: -1) in 0..255 }
}

@Composable
private fun ScanningHeader(onLan: Boolean) {
    Row(
        Modifier.padding(start = 8.dp, top = 24.dp, bottom = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        if (onLan) {
            LoadingIndicator(Modifier.size(32.dp))
            Text("Looking for TVs nearby", style = MaterialTheme.typography.titleMedium)
        } else {
            Symbol(R.drawable.ic_wifi_off, tint = MaterialTheme.colorScheme.error)
            Text("Connect this phone to your TV's Wi-Fi", style = MaterialTheme.typography.titleMedium)
        }
    }
}

@Composable
private fun ScanTips() {
    Column(
        Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(28.dp))
            .background(MaterialTheme.colorScheme.surfaceContainer)
            .animateContentSize()
            .padding(20.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp),
    ) {
        Tip(R.drawable.ic_tv, "Works with Android TV and Google TV. There's nothing to install on the TV.")
        Tip(R.drawable.ic_wifi, "The TV can be on Wi-Fi or Ethernet, as long as it's the same home network.")
        Tip(R.drawable.ic_power_settings_new, "Turn the TV on so it can show the pairing code.")
    }
}

@Composable
private fun Tip(icon: Int, text: String) {
    Row(horizontalArrangement = Arrangement.spacedBy(16.dp), verticalAlignment = Alignment.CenterVertically) {
        Symbol(icon, Modifier.size(24.dp), tint = MaterialTheme.colorScheme.primary)
        Text(text, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

@Composable
private fun TvRow(
    name: String,
    detail: String,
    shape: RoundedCornerShape,
    highlighted: Boolean,
    modifier: Modifier = Modifier,
    onClick: () -> Unit,
    trailing: @Composable () -> Unit,
) {
    val colors = MaterialTheme.colorScheme
    val foreground = if (highlighted) colors.onSecondaryContainer else colors.onSurface
    Row(
        modifier
            .fillMaxWidth()
            .clip(shape)
            .background(if (highlighted) colors.secondaryContainer else colors.surfaceContainer)
            .clickable(role = Role.Button, onClick = onClick)
            .padding(start = 16.dp, top = 14.dp, bottom = 14.dp, end = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(16.dp),
    ) {
        Box(
            Modifier.size(48.dp).clip(MaterialShapes.Cookie9Sided.toShape()).background(colors.primary),
            contentAlignment = Alignment.Center,
        ) {
            Symbol(R.drawable.ic_tv, Modifier.size(24.dp), tint = colors.onPrimary)
        }
        Column(Modifier.weight(1f)) {
            Text(name, style = MaterialTheme.typography.titleMedium, color = foreground, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Text(detail, style = MaterialTheme.typography.bodyMedium, color = colors.onSurfaceVariant, maxLines = 1)
        }
        trailing()
    }
}

@Composable
private fun TvMenu(name: String, onRename: () -> Unit, onForget: () -> Unit) {
    var open by remember { mutableStateOf(false) }
    Box {
        IconButton(
            onClick = { open = true },
            shapes = IconButtonDefaults.shapes(),
            modifier = Modifier.semantics { contentDescription = "Options for $name" },
        ) { Symbol(R.drawable.ic_more_horiz) }
        DropdownMenu(open, onDismissRequest = { open = false }, shape = RoundedCornerShape(20.dp)) {
            DropdownMenuItem(
                text = { Text("Rename") },
                leadingIcon = { Symbol(R.drawable.ic_edit) },
                onClick = { open = false; onRename() },
            )
            DropdownMenuItem(
                text = { Text("Forget") },
                leadingIcon = { Symbol(R.drawable.ic_delete) },
                onClick = { open = false; onForget() },
            )
        }
    }
}

@Composable
internal fun BackButton(onBack: () -> Unit) {
    IconButton(
        onClick = onBack,
        shapes = IconButtonDefaults.shapes(),
        colors = IconButtonDefaults.filledTonalIconButtonColors(
            containerColor = MaterialTheme.colorScheme.surfaceContainerHigh,
        ),
        modifier = Modifier.semantics { contentDescription = "Back" },
    ) { Symbol(R.drawable.ic_arrow_back) }
}

/** Rounds the outside of a group of rows and leaves small corners where they meet. */
internal fun connectedShape(index: Int, count: Int): RoundedCornerShape {
    val top = if (index == 0) 28.dp else 6.dp
    val bottom = if (index == count - 1) 28.dp else 6.dp
    return RoundedCornerShape(topStart = top, topEnd = top, bottomStart = bottom, bottomEnd = bottom)
}

@Composable
internal fun TextDialog(
    title: String,
    label: String,
    initial: String,
    confirm: String,
    help: String? = null,
    keyboardType: KeyboardType = KeyboardType.Text,
    isValid: (String) -> Boolean,
    onDismiss: () -> Unit,
    onConfirm: (String) -> Unit,
) {
    var text by rememberSaveable { mutableStateOf(initial) }
    val value = text.trim()
    val submit = { if (isValid(value)) onConfirm(value) }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(title) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(16.dp)) {
                if (help != null) Text(help)
                OutlinedTextField(
                    value = text,
                    onValueChange = { text = it },
                    label = { Text(label) },
                    singleLine = true,
                    shape = RoundedCornerShape(16.dp),
                    keyboardOptions = KeyboardOptions(keyboardType = keyboardType, imeAction = ImeAction.Done),
                    keyboardActions = KeyboardActions { submit() },
                )
            }
        },
        confirmButton = {
            Button(onClick = submit, enabled = isValid(value), shapes = ButtonDefaults.shapes()) { Text(confirm) }
        },
        dismissButton = { TextButton(onClick = onDismiss, shapes = ButtonDefaults.shapes()) { Text("Cancel") } },
    )
}
