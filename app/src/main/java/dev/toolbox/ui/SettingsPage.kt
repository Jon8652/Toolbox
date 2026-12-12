package dev.toolbox.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.Checkbox
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import dev.toolbox.core.catalog.ToolCatalog
import dev.toolbox.core.catalog.ToolEntry

internal val ToolEntry.pinTitle: String get() = if (kind == "image") "Compress image" else title

@Composable
internal fun SettingsPage(state: SettingsState, theme: (ThemeMode) -> Unit, rememberLast: (Boolean) -> Unit,
    editPins: () -> Unit, privacy: () -> Unit, setExperimentalVideoUpscale: (Boolean) -> Unit) {
    Page {
        item { Heading("Settings") }
        item { SectionTitle("Appearance") }
        item {
            Surface(color = MaterialTheme.colorScheme.surfaceContainer, shape = RoundedCornerShape(16.dp)) {
                Column(Modifier.selectableGroup()) {
                    ThemeMode.entries.forEach { option ->
                        val selected = option == state.theme
                        Row(Modifier.fillMaxWidth().selectable(selected, role = Role.RadioButton) { theme(option) }
                            .padding(horizontal = 16.dp, vertical = 14.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                            RadioButton(selected, onClick = null)
                            Text(option.title)
                        }
                    }
                }
            }
        }
        item { SectionTitle("Tool preferences") }
        item { GroupShortcut("Pinned tools", "Choose and order the tools on your home screen.", editPins) }
        item {
            Surface(color = MaterialTheme.colorScheme.surfaceContainer, shape = RoundedCornerShape(16.dp)) {
                Row(Modifier.fillMaxWidth().toggleable(state.rememberLast, role = Role.Switch, onValueChange = rememberLast)
                    .padding(16.dp), verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        Text("Remember last used tool", style = MaterialTheme.typography.titleMedium)
                        Supporting("Show the most recently opened tool first in each category.")
                    }
                    Switch(checked = state.rememberLast, onCheckedChange = null)
                }
            }
        }
        item { GroupShortcut("Privacy", "Review file access and on-device processing.", privacy) }
        if (dev.toolbox.core.processing.VideoOperation.UPSCALE.kind in ToolCatalog.availableByKind) {
            item { SectionTitle("Experimental features") }
            item {
                Surface(color = MaterialTheme.colorScheme.surfaceContainer, shape = RoundedCornerShape(16.dp)) {
                    Row(Modifier.fillMaxWidth().toggleable(state.experimentalVideoUpscale, role = Role.Switch,
                        onValueChange = setExperimentalVideoUpscale).padding(16.dp), verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                        Column(Modifier.weight(1f)) {
                            Text("Video upscaling", style = MaterialTheme.typography.titleMedium)
                            Supporting("Show a 2× upscaler in Video tools. Longer clips take more time and storage.")
                        }
                        Switch(checked = state.experimentalVideoUpscale, onCheckedChange = null)
                    }
                }
            }
        }
    }
}

@Composable
internal fun PinsPage(state: SettingsState, move: (String, Int) -> Unit, remove: (String) -> Unit,
    add: () -> Unit, back: () -> Unit) {
    val pinned = state.visiblePins.mapNotNull(ToolCatalog.availableByKind::get)
    Page {
        item { Heading("Pinned tools", back = back) }
        item { Button(onClick = add) { Text("Add tools") } }
        if (pinned.isEmpty()) item { Supporting("Choose a tool to pin it to the home screen.") }
        itemsIndexed(pinned, key = { _, tool -> requireNotNull(tool.kind) }) { index, tool ->
            val kind = requireNotNull(tool.kind)
            val name = tool.pinTitle
            Surface(color = MaterialTheme.colorScheme.surfaceContainer, shape = RoundedCornerShape(16.dp)) {
                Row(Modifier.fillMaxWidth().padding(start = 16.dp, end = 4.dp, top = 4.dp, bottom = 4.dp),
                    verticalAlignment = Alignment.CenterVertically) {
                    Text(name, Modifier.weight(1f), style = MaterialTheme.typography.titleMedium)
                    LabeledIconButton("Move $name up", Symbol.UP, index > 0) { move(kind, -1) }
                    LabeledIconButton("Move $name down", Symbol.DOWN, index < pinned.lastIndex) { move(kind, 1) }
                    LabeledIconButton("Unpin $name", Symbol.REMOVE, true) { remove(kind) }
                }
            }
        }
    }
}

@Composable
internal fun AddPinsPage(state: SettingsState, pin: (String, Boolean) -> Unit, back: () -> Unit) {
    var query by rememberSaveable { mutableStateOf("") }
    val categories = remember(state.experimentalVideoUpscale) {
        ToolCatalog.availableByKind.filterKeys(state::enabledTool).values.groupBy { tool -> ToolCatalog.primaryGroup(requireNotNull(tool.kind)) }
    }
    val matches = remember(query, categories) {
        val search = query.trim()
        categories.mapValues { (group, tools) ->
            if (group.title.contains(search, ignoreCase = true)) tools
            else tools.filter { it.pinTitle.contains(search, ignoreCase = true) || it.title.contains(search, ignoreCase = true) }
        }.filterValues { it.isNotEmpty() }
    }
    Page {
        item { Heading("Add tools", back = back) }
        item {
            OutlinedTextField(query, { query = it }, Modifier.fillMaxWidth(), label = { Text("Search tools") },
                singleLine = true)
        }
        if (matches.isEmpty()) item { Supporting("No matching tools.") }
        matches.forEach { (group, tools) ->
            item(key = "group/${group.id}") { SectionTitle(group.title) }
            items(tools, key = { requireNotNull(it.kind) }) { tool ->
                val kind = requireNotNull(tool.kind)
                val pinned = kind in state.pins
                Surface(color = MaterialTheme.colorScheme.surfaceContainer, shape = RoundedCornerShape(14.dp)) {
                    Row(Modifier.fillMaxWidth().toggleable(pinned, role = Role.Checkbox) { pin(kind, it) }
                        .padding(horizontal = 16.dp, vertical = 13.dp), verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                        Checkbox(checked = pinned, onCheckedChange = null)
                        Text(tool.pinTitle)
                    }
                }
            }
        }
    }
}
