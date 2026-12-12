package dev.toolbox.ui

import androidx.activity.ComponentActivity
import androidx.activity.compose.LocalActivity
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.navigation.NavType
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.currentBackStackEntryAsState
import androidx.navigation.compose.rememberNavController
import androidx.navigation.navArgument
import dev.toolbox.core.catalog.ToolCatalog
import dev.toolbox.core.catalog.ToolEntry
import dev.toolbox.core.catalog.ToolGroup
import dev.toolbox.core.catalog.ToolStatus
import dev.toolbox.core.processing.ConvertOperation
import dev.toolbox.core.processing.ImageOperation
import dev.toolbox.core.processing.PdfOperation
import dev.toolbox.feature.media.MEDIA_ANNOTATE_SCAN
import dev.toolbox.feature.media.MEDIA_BATCH_WATERMARK

// Keep the saved-state key used for the original Blur shortcut.
private const val SHARED_IMAGE_MODE = "sharedImageAdjustment"

private enum class Destination(val route: String, val label: String, val icon: Symbol) {
    HOME("home", "Tools", Symbol.GRID),
    HISTORY("history", "History", Symbol.HISTORY),
    SETTINGS("settings", "Settings", Symbol.SETTINGS),
}

@Composable
internal fun ToolboxApp(
    model: ToolboxViewModel,
    settings: SettingsModel,
    sharedFiles: List<SharedFile>?,
    onShareHandled: (List<SharedFile>) -> Unit,
) {
    val activity = LocalActivity.current as ComponentActivity
    val preferences by settings.state.collectAsStateWithLifecycle()
    val nav = rememberNavController()
    val entry by nav.currentBackStackEntryAsState()
    val state by model.workbench.collectAsStateWithLifecycle()
    fun topLevel(route: String) {
        nav.navigate(route) {
            popUpTo("home")
            launchSingleTop = true
        }
    }

    fun openTool(kind: String, groupId: String = ToolCatalog.primaryGroup(kind).id, fromShare: Boolean = false, batch: SharedMediaBatch? = null) {
        if (!preferences.enabledTool(kind)) {
            topLevel("settings")
            return
        }
        settings.opened(groupId, kind)
        nav.navigate(when {
            batch != null -> "separate/${batch.kind}"
            kind == MEDIA_BATCH_WATERMARK || kind == MEDIA_ANNOTATE_SCAN -> kind
            ConvertOperation.fromKind(kind) != null || kind in setOf("convert_batch", "convert_presets", "audio_batch", "audio_batch_tags") -> "convert/$kind"
            kind == "files_recent" -> "used-files"
            kind == dev.toolbox.core.processing.APK_ANALYZE || kind == dev.toolbox.core.processing.APK_EXTRACT -> "apk/$kind"
            kind in setOf("security_no_tracking", "security_local") -> "privacy"
            kind.startsWith("security_") -> kind
            dev.toolbox.core.processing.TextOperation.fromKind(kind) != null -> "text/$kind"
            kind in setOf("video_camera_record", "video_screen_record", "audio_record") -> "capture/$kind"
            else -> "work/$kind"
        }) {
            // Shared inputs replace the editor's selection. Back must not reopen an old draft against the new file.
            if (fromShare) popUpTo("home")
        }
    }

    LaunchedEffect(state.queuedId) {
        if (state.queuedId != null) {
            topLevel("history")
            model.acknowledgedQueue()
        }
    }
    Scaffold(
        bottomBar = {
            NavigationBar(containerColor = MaterialTheme.colorScheme.surface) {
                Destination.entries.forEach { destination ->
                    val route = entry?.destination?.route
                    val selected = destination == when {
                        route == "history" -> Destination.HISTORY
                        route == "privacy" || route?.startsWith("settings") == true -> Destination.SETTINGS
                        else -> Destination.HOME
                    }
                    NavigationBarItem(
                        selected = selected,
                        onClick = { topLevel(destination.route) },
                        icon = { Mark(destination.icon, color = MaterialTheme.colorScheme.onSurface) },
                        label = { Text(destination.label) },
                    )
                }
            }
        },
    ) { padding ->
        NavHost(nav, startDestination = "home", modifier = Modifier.fillMaxSize().padding(padding)) {
            composable("home") {
                Dashboard(preferences, { openTool(it) }, { nav.navigate("group/$it") }) { nav.navigate("settings/pins") }
            }
            composable("group/{id}", arguments = listOf(navArgument("id") { type = NavType.StringType })) {
                val group = ToolCatalog.groups.first { group -> group.id == it.arguments?.getString("id") }
                CatalogPage(group, preferences.toolsFor(group), { nav.popBackStack() }) { kind -> openTool(kind, group.id) }
            }
            composable("work/{kind}", arguments = listOf(navArgument("kind") { type = NavType.StringType })) {
                WorkbenchPage(requireNotNull(it.arguments?.getString("kind")), model, state,
                    initialImageMode = it.savedStateHandle.get<String>(SHARED_IMAGE_MODE)) { nav.popBackStack() }
            }
            composable(MEDIA_BATCH_WATERMARK) {
                WorkbenchPage(ImageOperation.BATCH.kind, model, state, batchWatermark = true) { nav.popBackStack() }
            }
            composable(MEDIA_ANNOTATE_SCAN) {
                Page {
                    item { Heading("Annotate scanned documents", back = { nav.popBackStack() }) }
                    item {
                        GroupShortcut("Mark up a scanned PDF", "Choose the pages, select a region on the preview and save an annotated copy.") {
                            openTool(PdfOperation.ANNOTATE.kind)
                        }
                    }
                    item { SectionTitle("Start from photos") }
                    item {
                        GroupShortcut("Straighten a page", "Mark the four corners of a photographed page and save the corrected image.") {
                            openTool(ImageOperation.SCAN.kind)
                        }
                    }
                    item {
                        GroupShortcut("Make a PDF from pages", "Choose your page images in order. Save the PDF, then open it in Mark up a scanned PDF.") {
                            openTool(ConvertOperation.IMAGE_PDF.kind)
                        }
                    }
                }
            }
            composable("convert/{kind}", arguments = listOf(navArgument("kind") { type = NavType.StringType })) {
                ConvertWorkbench(requireNotNull(it.arguments?.getString("kind"))) { nav.popBackStack() }
            }
            composable("separate/{kind}", arguments = listOf(navArgument("kind") { type = NavType.StringType })) {
                val batch = SharedMediaBatch.entries.first { mode -> mode.kind == it.arguments?.getString("kind") }
                ConvertWorkbench(batch.kind, batch) { nav.popBackStack() }
            }
            composable("capture/{kind}", arguments = listOf(navArgument("kind") { type = NavType.StringType })) {
                CaptureWorkbench(requireNotNull(it.arguments?.getString("kind"))) { nav.popBackStack() }
            }
            composable("text/{kind}", arguments = listOf(navArgument("kind") { type = NavType.StringType })) {
                TextWorkbench(requireNotNull(it.arguments?.getString("kind"))) { nav.popBackStack() }
            }
            composable("history") {
                val jobs by model.history.collectAsStateWithLifecycle()
                HistoryPage(jobs, model::displayName, model::readTextReport, model::cancel,
                    openTool = { openTool(it) }, openTools = { topLevel("home") })
            }
            composable("used-files") { UsedFilesPage { nav.popBackStack() } }
            composable("apk/{kind}", arguments = listOf(navArgument("kind") { type = NavType.StringType })) {
                ApkToolsPage(requireNotNull(it.arguments?.getString("kind"))) { nav.popBackStack() }
            }
            composable("security_password") { PasswordGeneratorPage { nav.popBackStack() } }
            composable("security_lock") { AppLockSettings { nav.popBackStack() } }
            composable("security_notes") { SecureNotesPage { nav.popBackStack() } }
            composable("security_clipboard") { ClipboardPage { nav.popBackStack() } }
            composable("settings") {
                SettingsPage(preferences, settings::setTheme, settings::setRememberLast,
                    { nav.navigate("settings/pins") }, { nav.navigate("privacy") }, settings::setExperimentalVideoUpscale)
            }
            composable("settings/pins") {
                PinsPage(preferences, settings::movePin, { settings.pin(it, false) },
                    { nav.navigate("settings/pins/add") }, { nav.popBackStack() })
            }
            composable("settings/pins/add") { AddPinsPage(preferences, settings::pin) { nav.popBackStack() } }
            composable("privacy") { PrivacyPage({ nav.popBackStack() }) { nav.navigate("group/security") } }
        }
    }
    if (sharedFiles != null) key(sharedFiles) {
        var busyMessage by remember { mutableStateOf<String?>(null) }
        SharedFileSheet(sharedFiles, busyMessage, { onShareHandled(sharedFiles) }) { action ->
            if (prepareSharedAction(activity, model, sharedFiles, action)) {
                openTool(action.kind, fromShare = true, batch = action.batch)
                action.imageMode?.let { nav.currentBackStackEntry?.savedStateHandle?.set(SHARED_IMAGE_MODE, it) }
                onShareHandled(sharedFiles)
            } else {
                busyMessage = "Toolbox is preparing another file. Try again in a moment."
            }
        }
    }
    state.error?.takeIf { sharedFiles == null }?.let { message ->
        AlertDialog(
            onDismissRequest = { model.report(null) },
            title = { Text("Couldn’t complete the action") },
            text = { Text(message) },
            confirmButton = { TextButton(onClick = { model.report(null) }) { Text("Dismiss") } },
        )
    }
}

@Composable
internal fun Page(content: LazyListScope.() -> Unit) {
    PageWithWidth { content() }
}

@Composable
private fun PageWithWidth(content: LazyListScope.(Dp) -> Unit) {
    BoxWithConstraints(Modifier.fillMaxSize(), contentAlignment = Alignment.TopCenter) {
        val pageWidth = minOf(maxWidth, 760.dp)
        val horizontalPadding = 20.dp
        LazyColumn(
            Modifier.widthIn(max = 760.dp).fillMaxWidth(),
            contentPadding = PaddingValues(start = horizontalPadding, end = horizontalPadding, top = 20.dp, bottom = 28.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
            content = { content((pageWidth - horizontalPadding * 2).coerceAtLeast(0.dp)) },
        )
    }
}

@Composable
internal fun Heading(title: String, summary: String? = null, back: (() -> Unit)? = null) {
    Column(verticalArrangement = Arrangement.spacedBy(5.dp)) {
        if (back != null) {
            TextButton(onClick = back) {
                Mark(Symbol.BACK, Modifier.size(16.dp), MaterialTheme.colorScheme.primary)
                Text("Back", Modifier.padding(start = 4.dp))
            }
        }
        Text(title, style = MaterialTheme.typography.headlineLarge, fontWeight = FontWeight.SemiBold)
        if (summary != null) Supporting(summary)
    }
}

@Composable
internal fun SectionTitle(text: String) {
    Text(text, Modifier.padding(top = 10.dp), style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
}

@Composable
internal fun Supporting(text: String, color: Color = MaterialTheme.colorScheme.onSurfaceVariant) {
    Text(text, color = color, style = MaterialTheme.typography.bodyMedium)
}

@Composable
internal fun LabeledIconButton(label: String, icon: Symbol, enabled: Boolean, onClick: () -> Unit) {
    IconButton(onClick = onClick, enabled = enabled, modifier = Modifier.semantics { contentDescription = label }) {
        Mark(icon, Modifier.size(18.dp), MaterialTheme.colorScheme.onSurface.copy(alpha = if (enabled) 1f else .32f))
    }
}

@Composable
private fun Dashboard(preferences: SettingsState, openTool: (String) -> Unit, openGroup: (String) -> Unit, editPins: () -> Unit) {
    val fontScale = LocalDensity.current.fontScale
    PageWithWidth { width ->
        item {
            Row(horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.CenterVertically) {
                Surface(shape = RoundedCornerShape(14.dp), color = MaterialTheme.colorScheme.onSurface) {
                    Mark(Symbol.BOX, Modifier.padding(11.dp).size(30.dp), MaterialTheme.colorScheme.surface)
                }
                Column {
                    Text("Toolbox", style = MaterialTheme.typography.headlineLarge, fontWeight = FontWeight.Bold)
                    Supporting("On-device file tools")
                }
            }
        }
        item {
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                Text("Pinned tools", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
                TextButton(onClick = editPins) { Text("Edit pins") }
            }
        }
        pinnedTools(preferences.visiblePins.mapNotNull(ToolCatalog.availableByKind::get), width, fontScale, openTool)
        item { SectionTitle("All tools") }
        item { GroupShortcut("All PDF tools", "Organize, mark up and protect documents.") { openGroup("pdf") } }
        item { GroupShortcut("All image tools", "Edit, annotate, scan and arrange photos.") { openGroup("image") } }
        item { GroupShortcut("All text tools", "Edit text, format data and convert between formats.") { openGroup("text") } }
        item { GroupShortcut("All video tools", "Edit, caption, convert and record video.") { openGroup("video") } }
        item { GroupShortcut("All conversion tools", "Convert files, queue a batch and reuse saved settings.") { openGroup("convert") } }
        item { GroupShortcut("All audio tools", "Record, edit, mix and export local audio.") { openGroup("audio") } }
        item { SectionTitle("Tool catalog") }
        items(ToolCatalog.groups, key = { it.id }) { group ->
            val tools = preferences.toolsFor(group)
            val ready = tools.count { it.status == ToolStatus.AVAILABLE }
            Surface(onClick = { openGroup(group.id) }, shape = RoundedCornerShape(14.dp), color = MaterialTheme.colorScheme.surfaceContainer) {
                Row(
                    Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 14.dp),
                    verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    Column(Modifier.weight(1f)) {
                        Text(group.title, style = MaterialTheme.typography.titleMedium)
                        Supporting(if (ready > 0) "$ready available · ${tools.size} listed" else "${tools.size} listed")
                    }
                    Mark(Symbol.RIGHT, Modifier.size(16.dp))
                }
            }
        }
    }
}

@Composable
internal fun GroupShortcut(title: String, summary: String, open: () -> Unit) {
    Surface(onClick = open, shape = RoundedCornerShape(16.dp), color = MaterialTheme.colorScheme.secondaryContainer) {
        Row(Modifier.fillMaxWidth().padding(16.dp), verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text(title, style = MaterialTheme.typography.titleMedium)
                Supporting(summary)
            }
            Mark(Symbol.RIGHT, Modifier.size(16.dp))
        }
    }
}

@Composable
private fun CatalogPage(group: ToolGroup, tools: List<ToolEntry>, back: () -> Unit, open: (String) -> Unit) {
    Page {
        item { Heading(group.title, back = back) }
        items(tools) { tool ->
            if (tool.status == ToolStatus.AVAILABLE) {
                Surface(
                    onClick = { open(tool.kind ?: group.id) }, shape = RoundedCornerShape(14.dp),
                    color = MaterialTheme.colorScheme.surfaceContainer,
                ) {
                    Row(
                        Modifier.fillMaxWidth().padding(16.dp), verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(12.dp),
                    ) {
                        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                            Text(tool.title, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
                            Supporting(tool.detail)
                        }
                        Mark(Symbol.RIGHT, Modifier.size(16.dp))
                    }
                }
                return@items
            }
            Column(Modifier.fillMaxWidth().padding(vertical = 4.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                val status = when (tool.status) {
                    ToolStatus.AVAILABLE -> "Available"
                    ToolStatus.PLANNED -> "Planned"
                    ToolStatus.UNSUPPORTED -> "Unsupported"
                }
                Text(status, style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.primary)
                Text(tool.title, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
                if (tool.detail.isNotBlank()) Supporting(tool.detail)
                HorizontalDivider(Modifier.padding(top = 6.dp), color = MaterialTheme.colorScheme.outlineVariant)
            }
        }
    }
}

@Composable
private fun PrivacyPage(back: () -> Unit, openSecurity: () -> Unit) {
    Page {
        item { Heading("Privacy", "File access and processing on this device.", back) }
        item {
            PrivacyItem("Local-only processing", "Files, passwords and notes are processed on this device. This build has no internet permission.")
        }
        item {
            PrivacyItem("No ads or tracking", "Toolbox includes no ads, analytics or tracking SDKs and collects no usage telemetry.")
        }
        item {
            GroupShortcut("Security tools", "Manage your app lock, notes, passwords and clipboard.", openSecurity)
        }
        item {
            PrivacyItem("Document access", "Choose files in Android’s picker or share a file from another app. Toolbox uses the access Android grants for that file. You choose where to save the result.")
        }
        item {
            PrivacyItem("Job history", "The local database records each job, its selected documents, and its result. Clearing app storage in Android settings removes Toolbox data and grants.")
        }
        item {
            PrivacyItem("Microphone", "Record audio asks for microphone access when you start a recording.")
        }
        item {
            PrivacyItem("Files", "Files shows successful editor imports, sources submitted to tools and completed outputs. You can reopen a document while Android grants read access.")
        }
        item {
            PrivacyItem("Notifications", "Active jobs show progress and a cancel action in a foreground notification.")
        }
    }
}

@Composable
private fun PrivacyItem(title: String, body: String) {
    Surface(color = MaterialTheme.colorScheme.surfaceContainer, shape = RoundedCornerShape(16.dp)) {
        Column(Modifier.fillMaxWidth().padding(18.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Text(title, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
            Supporting(body)
        }
    }
}
