package dev.toolbox.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import dev.toolbox.core.processing.ImageOperation

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun SharedFileSheet(
    files: List<SharedFile>,
    busyMessage: String?,
    dismiss: () -> Unit,
    choose: (SharedAction) -> Unit,
) {
    val actions = remember(files) { sharedActions(files.map { it.mimeType }) }
    val photos = files.all { it.mimeType.startsWith("image/") }
    val videos = files.all { it.mimeType.startsWith("video/") }
    val audio = files.all { it.mimeType.startsWith("audio/") }
    val selectionLabel = when {
        files.size == 1 -> files.first().displayName
        photos -> "${files.size} photos"
        videos -> "${files.size} videos"
        audio -> "${files.size} audio files"
        files.all { it.mimeType == "application/pdf" } -> "${files.size} PDFs"
        else -> "${files.size} files"
    }
    ModalBottomSheet(onDismissRequest = dismiss, sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)) {
        LazyColumn(
            Modifier.fillMaxWidth().testTag("shared-file-sheet"),
            contentPadding = PaddingValues(start = 20.dp, end = 20.dp, bottom = 16.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            item {
                Column(Modifier.padding(bottom = 10.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Text("What do you want to do?", Modifier.semantics { heading() }, style = MaterialTheme.typography.headlineSmall)
                    Text(selectionLabel, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 2, overflow = TextOverflow.Ellipsis)
                    if (files.size > 1) {
                        Text(files.joinToString(limit = 3, truncated = "…") { it.displayName },
                            style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 2, overflow = TextOverflow.Ellipsis)
                    }
                }
            }
            if (actions.isEmpty()) item {
                Supporting(when {
                    files.size == 1 -> "Toolbox has no compatible tools for this file on this device."
                    photos && files.size > ImageOperation.BATCH.maxInputs -> "Choose up to ${ImageOperation.BATCH.maxInputs} photos at a time."
                    videos && files.size > CONVERT_BATCH_LIMIT -> "Choose up to $CONVERT_BATCH_LIMIT videos at a time."
                    audio && files.size > CONVERT_BATCH_LIMIT -> "Choose up to $CONVERT_BATCH_LIMIT audio files at a time."
                    photos || videos || audio -> "Toolbox has no compatible tools for these files on this device."
                    else -> "Share PDFs, photos, videos or audio files in separate groups."
                })
            }
            items(actions, key = { it.kind }) { action ->
                Surface(onClick = { choose(action) }, shape = MaterialTheme.shapes.medium, color = MaterialTheme.colorScheme.surfaceContainer) {
                    Row(Modifier.fillMaxWidth().heightIn(min = 52.dp).padding(horizontal = 16.dp, vertical = 10.dp),
                        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                        Column(Modifier.weight(1f)) {
                            Text(action.label, style = MaterialTheme.typography.titleMedium)
                            action.detail?.let { Supporting(it) }
                        }
                        Mark(Symbol.RIGHT, Modifier.size(16.dp), MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                }
            }
            if (busyMessage != null) item { Supporting(busyMessage, MaterialTheme.colorScheme.error) }
            item { TextButton(onClick = dismiss) { Text("Cancel") } }
        }
    }
}
