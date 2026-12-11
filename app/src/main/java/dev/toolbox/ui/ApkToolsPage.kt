package dev.toolbox.ui

import android.Manifest
import android.content.ActivityNotFoundException
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.provider.Settings
import androidx.activity.ComponentActivity
import androidx.activity.compose.LocalActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import dev.toolbox.core.processing.APK_ANALYZE
import dev.toolbox.core.processing.APK_EXTRACT

private const val APK_MIME = "application/vnd.android.package-archive"

@Composable
internal fun ApkToolsPage(kind: String, back: () -> Unit) {
    val analyze = kind == APK_ANALYZE
    require(analyze || kind == APK_EXTRACT)
    val context = LocalContext.current
    val activity = LocalActivity.current as ComponentActivity
    val model: ApkToolsModel = viewModel(viewModelStoreOwner = activity, key = kind)
    val state by model.state.collectAsStateWithLifecycle()
    val job by model.lastJob.collectAsStateWithLifecycle(initialValue = null)
    val active = job?.status in setOf("queued", "running")
    val enabled = !state.busy && !active
    val selectedApp = state.app
    val mime = if (analyze) "text/plain" else if (selectedApp?.isSplit == true) "application/zip" else APK_MIME
    var search by rememberSaveable { mutableStateOf("") }
    var showSettings by rememberSaveable { mutableStateOf(false) }

    LaunchedEffect(kind) {
        if (!analyze && state.app == null && state.apps == null) model.loadApps()
    }
    val source = rememberLauncherForActivityResult(remember {
        ConversionPicker(Intent.ACTION_OPEN_DOCUMENT, listOf(APK_MIME, "application/octet-stream"))
    }) { it?.let(model::chooseInput) }
    val output = rememberLauncherForActivityResult(remember(mime) {
        ConversionPicker(Intent.ACTION_CREATE_DOCUMENT, listOf(mime))
    }) { if (it != null) model.submit(kind, it) }

    fun chooseDestination() {
        val filename = if (analyze) {
            conversionFileName(state.input?.name ?: return, "apk-report.txt")
        } else {
            val app = selectedApp ?: return
            app.packageName.take(180) + if (app.isSplit) "-apks.zip" else ".apk"
        }
        try { output.launch(filename) }
        catch (_: ActivityNotFoundException) { model.report("The system file picker is unavailable.") }
    }
    val permission = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) {
        if (it && notificationsEnabled(context)) chooseDestination() else showSettings = true
    }
    fun save() {
        if (Build.VERSION.SDK_INT >= 33 && context.checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED)
            permission.launch(Manifest.permission.POST_NOTIFICATIONS)
        else if (notificationsEnabled(context)) chooseDestination() else showSettings = true
    }

    Page {
        item { Heading(if (analyze) "APK analyzer" else "APK extractor", back = back) }
        if (analyze) {
            item {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Supporting("Choose a local APK to inspect its package details, permissions and signing information.")
                    state.input?.let { Text(it.name) }
                    OutlinedButton(enabled = enabled, onClick = {
                        try { source.launch("") }
                        catch (_: ActivityNotFoundException) { model.report("The system file picker is unavailable.") }
                    }) { Text(if (state.input == null) "Choose APK…" else "Change APK…") }
                    Button(enabled = enabled && state.input != null, onClick = ::save) { Text("Save analysis report…") }
                }
            }
        } else if (selectedApp != null) {
            item {
                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    SectionTitle(selectedApp.label)
                    Supporting(selectedApp.packageName)
                    if (selectedApp.isSplit) Supporting("The ZIP contains the base APK and all installed splits.")
                    OutlinedButton(enabled = enabled, onClick = {
                        model.chooseApp(null)
                        model.loadApps()
                    }) { Text("Change app") }
                    Button(enabled = enabled, onClick = ::save) {
                        Text(if (selectedApp.isSplit) "Save APK set as ZIP…" else "Save APK…")
                    }
                }
            }
        }

        state.message?.let { item { Supporting(it, MaterialTheme.colorScheme.error) } }
        job?.let { record ->
            item {
                val uri = remember(record.output) { Uri.parse(record.output) }
                val name by produceState<String?>(null, uri) { value = resolveDocumentName(context, uri) }
                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    SectionTitle("Last job")
                    Text(listOfNotNull(name, record.status).joinToString(" · "))
                    if (active) {
                        LinearProgressIndicator(progress = { record.progress.coerceIn(0, 100) / 100f }, modifier = Modifier.fillMaxWidth())
                        TextButton(onClick = { model.cancel(record.id) }) { Text("Cancel job") }
                    }
                    record.error?.let { Supporting(it, MaterialTheme.colorScheme.error) }
                    if (analyze && record.status == "succeeded") TextButton(enabled = enabled, onClick = { model.openReport(record) }) {
                        Text("Read report")
                    }
                }
            }
        }
        if (!analyze && selectedApp == null) {
            item {
                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Supporting("Select an installed app with a launcher entry on this profile.")
                    OutlinedTextField(search, { search = it }, Modifier.fillMaxWidth(), singleLine = true,
                        label = { Text("Search apps") })
                    TextButton(model::loadApps, enabled = enabled) { Text("Refresh apps") }
                }
            }
            val apps = state.apps.orEmpty().filter {
                it.label.contains(search.trim(), ignoreCase = true) || it.packageName.contains(search.trim(), ignoreCase = true)
            }
            if (state.busy && state.apps == null) item { LinearProgressIndicator(Modifier.fillMaxWidth()) }
            else if (state.apps != null && apps.isEmpty()) item { Supporting("No matching apps.") }
            items(apps, key = { it.packageName }) { app ->
                Surface(onClick = { model.chooseApp(app) }, enabled = enabled, shape = MaterialTheme.shapes.medium,
                    color = MaterialTheme.colorScheme.surfaceContainer) {
                    Column(Modifier.fillMaxWidth().padding(14.dp)) {
                        Text(app.label, style = MaterialTheme.typography.titleMedium)
                        Supporting(app.packageName)
                    }
                }
            }
        }
    }
    state.report?.let { text ->
        AlertDialog(onDismissRequest = model::closeReport, title = { Text("APK analysis report") },
            text = { Column(Modifier.verticalScroll(rememberScrollState())) { SelectionContainer { Text(text) } } },
            confirmButton = { TextButton(onClick = model::closeReport) { Text("Close") } })
    }
    if (showSettings) AlertDialog(onDismissRequest = { showSettings = false },
        title = { Text("Enable processing notifications") },
        text = { Text("Allow notifications to see progress and cancel jobs.") },
        confirmButton = { TextButton(onClick = {
            showSettings = false
            try {
                context.startActivity(Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS)
                    .putExtra(Settings.EXTRA_APP_PACKAGE, context.packageName))
            } catch (_: ActivityNotFoundException) {
                model.report("Open Toolbox notification settings in Android settings.")
            }
        }) { Text("Open settings") } },
        dismissButton = { TextButton(onClick = { showSettings = false }) { Text("Close") } })
}

