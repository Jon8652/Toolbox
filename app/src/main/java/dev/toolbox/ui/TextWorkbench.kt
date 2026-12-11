package dev.toolbox.ui

import android.Manifest
import android.app.Activity
import android.app.NotificationManager
import android.content.ClipData
import android.content.ClipDescription
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.os.PersistableBundle
import android.provider.Settings
import androidx.activity.ComponentActivity
import androidx.activity.compose.LocalActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContract
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import dev.toolbox.core.processing.TextOperation
import dev.toolbox.core.processing.SubtitleCue
import dev.toolbox.core.processing.Subtitles
import dev.toolbox.core.processing.TEXT_INPUT_LIMIT
import dev.toolbox.core.processing.textEncodings
import dev.toolbox.feature.text.description

private class TextPicker(private val create: Boolean, private val mime: String) :
    ActivityResultContract<String, DocumentSelection?>() {
    override fun createIntent(context: Context, input: String) =
        Intent(if (create) Intent.ACTION_CREATE_DOCUMENT else Intent.ACTION_OPEN_DOCUMENT).apply {
            addCategory(Intent.CATEGORY_OPENABLE)
            putExtra(Intent.EXTRA_LOCAL_ONLY, true)
            addFlags(
                Intent.FLAG_GRANT_PERSISTABLE_URI_PERMISSION or
                    Intent.FLAG_GRANT_READ_URI_PERMISSION
            )
            type = mime
            if (create) {
                addFlags(Intent.FLAG_GRANT_WRITE_URI_PERMISSION)
                putExtra(Intent.EXTRA_TITLE, input)
            }
        }

    override fun parseResult(resultCode: Int, intent: Intent?): DocumentSelection? {
        if (resultCode != Activity.RESULT_OK) return null
        val uri = intent?.data ?: return null
        return DocumentSelection(listOf(uri), intent.flags)
    }
}

@Composable
internal fun TextWorkbench(kind: String, back: () -> Unit) {
    val operation = TextOperation.fromKind(kind) ?: return
    val activity = LocalActivity.current as ComponentActivity
    val context = LocalContext.current
    val model: TextWorkbenchViewModel = viewModel(viewModelStoreOwner = activity, key = kind)
    LaunchedEffect(kind) { model.open(operation) }
    val state by model.state.collectAsStateWithLifecycle()
    val request = state.request ?: return
    val history by model.history.collectAsStateWithLifecycle(initialValue = emptyList())
    val record = history.firstOrNull { it.id == state.jobId }
    val inputContract = remember(request.readsWorkbook) {
        TextPicker(false, if (request.readsWorkbook) "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet" else "*/*")
    }
    val outputContract = remember(request.outputMime) { TextPicker(true, request.outputMime) }
    val first =
        rememberLauncherForActivityResult(inputContract) {
            it?.let { pick -> model.importFile(pick, false) }
        }
    val second =
        rememberLauncherForActivityResult(inputContract) {
            it?.let { pick -> model.importFile(pick, true) }
        }
    val output = rememberLauncherForActivityResult(outputContract) { it?.let(model::export) }
    var settings by remember { mutableStateOf(false) }
    val filename = operation.kind.removePrefix("text_") + "." + request.outputExtension
    fun chooseOutput() {
        try {
            output.launch(filename)
        } catch (_: android.content.ActivityNotFoundException) {
            model.report("The system file picker is unavailable.")
        }
    }
    val permission =
        rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) {
            if (it) chooseOutput() else settings = true
        }
    fun chooseSource(isSecond: Boolean) {
        try {
            (if (isSecond) second else first).launch("")
        } catch (_: android.content.ActivityNotFoundException) {
            model.report("The system file picker is unavailable.")
        }
    }
    Page {
        item { Heading(operation.title, operation.description, back) }
        if (operation == TextOperation.ENCODING) item {
            TextModeChoice("File input encoding", request.inputEncoding, textEncodings, !state.busy) {
                model.change(request.copy(inputEncoding = it))
            }
        }
        if (operation.modes.isNotEmpty()) item {
            TextModeChoice(if (operation == TextOperation.ENCODING) "Output encoding" else "Mode",
                request.mode, operation.modes, !state.busy) { model.change(request.copy(mode = it)) }
        }
        if (operation == TextOperation.SUBTITLES) item {
            CueEditor(!state.busy) { cue ->
                val updated = runCatching {
                    val previous = if (request.source.isBlank()) emptyList() else Subtitles.read(request.source)
                    Subtitles.render(previous + cue, request.mode == "WebVTT").also { Subtitles.read(it) }
                }
                updated.onSuccess { model.change(request.copy(source = it)) }
                    .onFailure { model.report(it.message ?: "Check the cue times and text.") }
                updated.isSuccess
            }
        }
        item {
            TextInput(
                if (request.readsWorkbook) "Worksheet cells (CSV)" else "Source text",
                request.source,
                !state.busy,
                { model.change(request.copy(source = it)) },
                fileLabel = when {
                    request.readsWorkbook -> "Open XLSX workbook…"
                    operation == TextOperation.ENCODING -> "Open encoded file…"
                    else -> "Open UTF-8 file…"
                },
            ) {
                chooseSource(false)
            }
        }
        if (operation == TextOperation.DIFF)
            item {
                TextInput(
                    "Comparison text",
                    request.comparison,
                    !state.busy,
                    { model.change(request.copy(comparison = it)) },
                ) {
                    chooseSource(true)
                }
            }
        if (operation == TextOperation.MARKDOWN) item { MarkdownPreview(request.source) }
        if (operation == TextOperation.CLEAN_TABLE) item {
            TableCellPicker(request.source, !state.busy) { row, column ->
                model.change(request.copy(mode = "Set cell", find = "$row,$column"))
            }
        }
        if (
            operation == TextOperation.REPLACE || operation == TextOperation.REGEX ||
                operation == TextOperation.CLEAN_TABLE && request.mode in listOf("Set cell", "Delete row", "Delete column") ||
                operation == TextOperation.JOIN_SPLIT && request.mode == "Split"
        )
            item {
                OutlinedTextField(
                    request.find,
                    { if (it.length <= 512) model.change(request.copy(find = it)) },
                    label = {
                        Text(when (operation) {
                            TextOperation.REGEX -> "Pattern"
                            TextOperation.REPLACE -> "Find"
                            TextOperation.CLEAN_TABLE -> when (request.mode) {
                                "Set cell" -> "Cell (row,column)"
                                "Delete row" -> "Row number"
                                else -> "Column number"
                            }
                            else -> "Separator"
                        })
                    },
                    enabled = !state.busy,
                    modifier = Modifier.fillMaxWidth(),
                )
            }
        if (
            operation == TextOperation.REPLACE || operation == TextOperation.REGEX && request.mode == "Replace" ||
                operation == TextOperation.CLEAN_TABLE && request.mode == "Set cell" ||
                operation == TextOperation.JOIN_SPLIT && request.mode == "Join"
        )
            item {
                OutlinedTextField(
                    request.replacement,
                    { if (it.length <= 1024) model.change(request.copy(replacement = it)) },
                    label = {
                        Text(
                            when (operation) {
                                TextOperation.CLEAN_TABLE -> "New cell value"
                                TextOperation.JOIN_SPLIT -> "Separator"
                                else -> "Replace with"
                            }
                        )
                    },
                    enabled = !state.busy,
                    modifier = Modifier.fillMaxWidth(),
                )
            }
        if (operation == TextOperation.WRAP && request.mode == "Wrap")
            item {
                OutlinedTextField(
                    if (request.width > 0) request.width.toString() else "",
                    {
                        if (it.length <= 4 && it.all(Char::isDigit))
                            model.change(request.copy(width = it.toIntOrNull() ?: 0))
                    },
                    label = { Text("Characters per line") },
                    singleLine = true,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                    enabled = !state.busy,
                )
            }
        item {
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Button(model::runTool, enabled = !state.busy) { Text("Run tool") }
                if (state.busy) TextButton({ model.cancel(null) }) { Text("Cancel") }
            }
        }
        state.error?.let { error -> item { Text(error, color = MaterialTheme.colorScheme.error) } }
        state.result?.let { result ->
            if (operation == TextOperation.CLEAN_TABLE) item {
                OutlinedButton(
                    { model.change(request.copy(source = result)) },
                    enabled = !state.busy && result.length <= TEXT_INPUT_LIMIT && result != request.source,
                ) { Text("Use result for next edit") }
            }
            item { SectionTitle("Result") }
            item {
                if (request.writesWorkbook) Supporting("The preview shows worksheet cells as CSV. Save to create the XLSX workbook.")
                if (operation == TextOperation.ENCODING) Supporting("Save to write ${request.mode} bytes. Copy uses the displayed text.")
                if (result.isEmpty()) Supporting("The result is empty.")
                else SelectionContainer { Text(result.take(4096)) }
                if (result.length > 4096)
                    Supporting(
                        "Showing the first 4,096 UTF-16 units. Copy or save for the full result."
                    )
            }
            item {
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedButton({
                        val clip = ClipData.newPlainText("Toolbox result", result)
                        if (Build.VERSION.SDK_INT >= 33)
                            clip.description.extras =
                                PersistableBundle().apply {
                                    putBoolean(ClipDescription.EXTRA_IS_SENSITIVE, true)
                                }
                        try {
                            context.getSystemService(ClipboardManager::class.java)?.setPrimaryClip(clip)
                        } catch (_: RuntimeException) {
                            model.report("Android could not copy this result. Use Save result… to write the full text.")
                        }
                    }) {
                        Text("Copy result")
                    }
                    Button(
                        {
                            if (
                                Build.VERSION.SDK_INT >= 33 &&
                                    context.checkSelfPermission(
                                        Manifest.permission.POST_NOTIFICATIONS
                                    ) != PackageManager.PERMISSION_GRANTED
                            )
                                permission.launch(Manifest.permission.POST_NOTIFICATIONS)
                            else if (
                                context
                                    .getSystemService(NotificationManager::class.java)
                                    ?.areNotificationsEnabled() == true
                            )
                                chooseOutput()
                            else settings = true
                        },
                        enabled = !state.busy && record?.status !in listOf("queued", "running"),
                    ) {
                        Text("Save result…")
                    }
                }
            }
        }
        if (record != null)
            item {
                Supporting(
                    when (record.status) {
                        "succeeded" -> "Export completed."
                        "failed" -> record.error ?: "Export failed."
                        "cancelled" -> "Export cancelled."
                        else -> "Export ${record.progress}%"
                    }
                )
                if (record.status == "queued" || record.status == "running")
                    TextButton({ model.cancel(record.id) }) { Text("Cancel export") }
            }
    }
    if (settings)
        AlertDialog(
            onDismissRequest = { settings = false },
            title = { Text("Enable export notifications") },
            text = {
                Text("Toolbox shows progress and cancellation in a notification while exporting.")
            },
            confirmButton = {
                TextButton({
                    settings = false
                    context.startActivity(
                        Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS)
                            .putExtra(Settings.EXTRA_APP_PACKAGE, context.packageName)
                    )
                }) {
                    Text("Open settings")
                }
            },
            dismissButton = { TextButton({ settings = false }) { Text("Close") } },
        )
}

@Composable
private fun TextInput(
    label: String,
    value: String,
    enabled: Boolean,
    change: (String) -> Unit,
    fileLabel: String = "Open UTF-8 file…",
    open: () -> Unit,
) {
    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        OutlinedTextField(
            value,
            change,
            Modifier.fillMaxWidth(),
            enabled = enabled,
            label = { Text(label) },
            minLines = 3,
            maxLines = 7,
        )
        TextButton(open, enabled = enabled) { Text(fileLabel) }
    }
}

@Composable
private fun CueEditor(enabled: Boolean, add: (SubtitleCue) -> Boolean) {
    var start by remember { mutableStateOf("0") }
    var end by remember { mutableStateOf("1000") }
    var caption by remember { mutableStateOf("") }
    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            OutlinedTextField(start, { if (it.length <= 9 && it.all(Char::isDigit)) start = it },
                Modifier.weight(1f), enabled = enabled, label = { Text("Start (ms)") }, singleLine = true,
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number))
            OutlinedTextField(end, { if (it.length <= 9 && it.all(Char::isDigit)) end = it },
                Modifier.weight(1f), enabled = enabled, label = { Text("End (ms)") }, singleLine = true,
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number))
        }
        OutlinedTextField(caption, { if (it.length <= 1024) caption = it }, Modifier.fillMaxWidth(),
            enabled = enabled, label = { Text("Cue text") }, maxLines = 4)
        OutlinedButton({
            if (add(SubtitleCue(start.toLong(), end.toLong(), caption))) {
                start = end
                end = (start.toLong() + 1000).toString()
                caption = ""
            }
        }, enabled = enabled && start.isNotEmpty() && end.isNotEmpty() && caption.isNotBlank()) { Text("Add cue") }
    }
}

@Composable
private fun TextModeChoice(label: String, selected: String, choices: List<String>, enabled: Boolean, change: (String) -> Unit) {
    var expanded by remember { mutableStateOf(false) }
    Column {
        SectionTitle(label)
        Box {
            OutlinedButton({ expanded = true }, enabled = enabled) { Text(selected) }
            DropdownMenu(expanded, { expanded = false }) {
                choices.forEach { choice ->
                    DropdownMenuItem(text = { Text(choice) }, onClick = { expanded = false; change(choice) })
                }
            }
        }
    }
}
