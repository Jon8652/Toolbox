package dev.toolbox.ui

import android.content.ActivityNotFoundException
import android.content.Intent
import android.text.format.Formatter
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import dev.toolbox.feature.files.DocumentRole
import dev.toolbox.feature.files.filterUsedFiles
import kotlinx.coroutines.launch

@Composable
internal fun UsedFilesPage(back: () -> Unit) {
    val owner = LocalLifecycleOwner.current
    val activity = androidx.activity.compose.LocalActivity.current as androidx.activity.ComponentActivity
    val model: UsedFilesModel = viewModel(viewModelStoreOwner = activity)
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var search by rememberSaveable { mutableStateOf("") }
    var role by rememberSaveable { mutableStateOf<DocumentRole?>(null) }
    var message by remember { mutableStateOf<String?>(null) }
    DisposableEffect(owner, model) {
        val events = LifecycleEventObserver { _, event -> if (event == Lifecycle.Event.ON_RESUME) model.refresh() }
        owner.lifecycle.addObserver(events)
        onDispose { owner.lifecycle.removeObserver(events) }
    }
    val rows by model.rows.collectAsStateWithLifecycle()
    val visible = remember(rows, search, role) { filterUsedFiles(rows.orEmpty(), search, role) }
    Page {
        item { Heading("Files used by Toolbox", "Editor imports, sources submitted to tools, and outputs from completed jobs.", back) }
        item { OutlinedTextField(search, { search = it }, Modifier.fillMaxWidth(), singleLine = true, label = { Text("Search file names") }) }
        item {
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                for ((filter, title) in listOf(null to "All", DocumentRole.SOURCE to "Sources", DocumentRole.OUTPUT to "Outputs"))
                    FilterChip(role == filter, { role = filter }, label = { Text(title) })
            }
        }
        message?.let { item { Supporting(it, MaterialTheme.colorScheme.error) } }
        if (visible.isEmpty()) item { Supporting(when {
            rows == null -> "Loading files…"
            rows.isNullOrEmpty() -> "Import a document in an editor or submit a tool job to see its files here."
            rows.orEmpty().any { it.loading && (role == null || role in it.document.roles) } -> "Checking file names…"
            else -> "No matching files."
        }) }
        items(visible, key = { it.document.references.first().uri }) { file ->
            Surface(shape = MaterialTheme.shapes.medium, color = MaterialTheme.colorScheme.surfaceContainer) {
                Column(Modifier.fillMaxWidth().padding(16.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Text(file.name, style = MaterialTheme.typography.titleMedium)
                    val roles = file.document.roles.sortedBy { it.ordinal }.joinToString(" · ") { if (it == DocumentRole.SOURCE) "Source" else "Output" }
                    Supporting(listOfNotNull(roles, file.mime, file.size?.let { Formatter.formatShortFileSize(context, it) }).joinToString(" · "))
                    val uri = file.readableUri
                    if (file.loading) Supporting("Checking file details…")
                    else if (uri == null) Supporting("File or read access unavailable")
                    else TextButton({
                        scope.launch {
                            try {
                                val intent = model.open(uri)
                                if (intent == null) {
                                    message = "This file is no longer readable."
                                    model.refresh()
                                } else {
                                    message = null
                                    context.startActivity(Intent.createChooser(intent, "Open document"))
                                }
                            } catch (_: ActivityNotFoundException) { message = "No installed app can open this file." }
                            catch (_: SecurityException) { message = "Read access has expired."; model.refresh() }
                        }
                    }) { Text("Open file") }
                }
            }
        }
    }
}
