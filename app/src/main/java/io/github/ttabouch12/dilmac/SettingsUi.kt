package io.github.ttabouch12.dilmac

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.ListItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import java.util.Locale

/** Building blocks shared by the main screen and the settings screen. */

internal fun flag(tag: String): String {
    val region = Locale.forLanguageTag(tag).country.takeIf { it.length == 2 } ?: return "🌐"
    return region.uppercase().map { String(Character.toChars(0x1F1E6 + (it - 'A'))) }.joinToString("")
}


internal fun voiceLabel(name: String?, options: List<ConversationEngine.VoiceOption>) =
    options.firstOrNull { it.name == name }?.let { it.label + if (it.online) " · HD online" else "" } ?: "Phone default"


@Composable
internal fun Section(title: String) {
    Text(
        title.uppercase(),
        style = MaterialTheme.typography.labelMedium,
        color = MaterialTheme.colorScheme.primary,
        modifier = Modifier.padding(start = 24.dp, top = 16.dp, bottom = 4.dp),
    )
}


@Composable
internal fun SwitchRow(title: String, detail: String, checked: Boolean, onChange: (Boolean) -> Unit) {
    ListItem(
        headlineContent = { Text(title) },
        supportingContent = { Text(detail) },
        trailingContent = { Switch(checked = checked, onCheckedChange = onChange) },
        modifier = Modifier.clickable { onChange(!checked) },
    )
}


@Composable
internal fun VoicePicker(
    title: String,
    options: List<ConversationEngine.VoiceOption>,
    selected: String?,
    onPreview: (String?) -> Unit,
    onPick: (String?) -> Unit,
    onDismiss: () -> Unit,
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(title) },
        text = {
            LazyColumn(Modifier.heightIn(max = 460.dp)) {
                item {
                    VoiceRow("Phone default", null, selected == null, { onPreview(null) }) { onPick(null) }
                }
                items(options, key = { it.name }) { v ->
                    VoiceRow(v.label, if (v.online) "HD · natural · needs internet" else "Offline", selected == v.name, { onPreview(v.name) }) { onPick(v.name) }
                }
                if (options.isEmpty()) item { Text("No extra voices found. Install more in Android Settings → Text-to-speech → Google → Install voice data.") }
            }
        },
        confirmButton = { TextButton(onClick = onDismiss) { Text("Done") } },
    )
}


@Composable
internal fun VoiceRow(label: String, detail: String?, selected: Boolean, onPreview: () -> Unit, onPick: () -> Unit) {
    val sub: (@Composable () -> Unit)? = detail?.let { { Text(it) } }
    val tick: (@Composable () -> Unit)? = if (selected) { { Icon(Icons.Default.Check, "Selected") } } else null
    ListItem(
        leadingContent = { IconButton(onClick = onPreview) { Icon(Icons.Default.PlayArrow, "Preview $label") } },
        headlineContent = { Text(label) },
        supportingContent = sub,
        trailingContent = tick,
        modifier = Modifier.clickable(onClick = onPick),
    )
}


@Composable
internal fun LanguagePicker(title: String, languages: List<Lang>, selected: Lang, onPick: (Lang) -> Unit, onDismiss: () -> Unit) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(title) },
        text = {
            LazyColumn(Modifier.heightIn(max = 420.dp)) {
                items(languages, key = { it.code }) { lang ->
                    val note: (@Composable () -> Unit)? = if (lang.installed) null else { { Text("Downloads on first use") } }
                    val tick: (@Composable () -> Unit)? = if (lang.code != selected.code) null else { { Icon(Icons.Default.Check, "Selected") } }
                    ListItem(
                        leadingContent = { Text(flag(lang.tag), style = MaterialTheme.typography.titleLarge) },
                        headlineContent = { Text(lang.name) },
                        supportingContent = note,
                        trailingContent = tick,
                        modifier = Modifier.clickable { onPick(lang) },
                    )
                }
            }
        },
        confirmButton = { TextButton(onClick = onDismiss) { Text("Close") } },
    )
}
