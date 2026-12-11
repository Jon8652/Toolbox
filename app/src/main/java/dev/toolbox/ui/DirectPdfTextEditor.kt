package dev.toolbox.ui

import android.net.Uri
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.detectTransformGestures
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.LocalSaveableStateRegistry
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import dev.toolbox.core.processing.PdfRunEdit
import dev.toolbox.feature.pdf.PdfTextHit
import dev.toolbox.feature.pdf.PdfTextPage
import dev.toolbox.feature.pdf.PdfTextPreview
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext

@Composable
internal fun DirectPdfTextEditor(source: Uri?, edits: List<PdfRunEdit>, enabled: Boolean, commit: (List<PdfRunEdit>) -> Unit) {
    var open by remember(source) { mutableStateOf(false) }
    Button({ open = true }, enabled = enabled && source != null) { Text("Edit on page…") }
    if (edits.isNotEmpty()) Supporting("${edits.size} text ${if (edits.size == 1) "change" else "changes"} ready to save.")
    if (open && source != null) {
        Dialog(onDismissRequest = { open = false }, properties = DialogProperties(usePlatformDefaultWidth = false)) {
            CompositionLocalProvider(LocalSaveableStateRegistry provides null) {
                Surface(Modifier.fillMaxSize()) { TextPageDialog(source, edits, commit) { open = false } }
            }
        }
    }
}

@Composable
private fun TextPageDialog(source: Uri, edits: List<PdfRunEdit>, commit: (List<PdfRunEdit>) -> Unit, close: () -> Unit) {
    val context = LocalContext.current.applicationContext
    var session by remember(source) { mutableStateOf<PdfTextPreview?>(null) }
    var openError by remember(source) { mutableStateOf<String?>(null) }
    LaunchedEffect(source) {
        try {
            withContext(Dispatchers.IO) {
                val opened = PdfTextPreview.open(context, source)
                try {
                    withContext(Dispatchers.Main.immediate) { session = opened }
                    awaitCancellation()
                } finally {
                    withContext(NonCancellable) { opened.close() }
                }
            }
        } catch (cancelled: CancellationException) { throw cancelled }
        catch (error: Exception) { openError = error.message ?: "Could not open this PDF." }
        catch (_: OutOfMemoryError) { openError = "Insufficient memory to preview this PDF." }
    }
    var page by remember(source) { mutableIntStateOf(1) }
    var selected by remember(source) { mutableStateOf<PdfRunEdit?>(null) }
    var picker by remember { mutableStateOf(false) }
    var changes by remember { mutableStateOf(false) }
    var frame by remember(source, page) { mutableStateOf<PdfTextPage?>(null) }
    var error by remember(source, page) { mutableStateOf<String?>(null) }
    var working by remember(source, page) { mutableStateOf(true) }
    val latestCommit by rememberUpdatedState(commit)
    val candidate = remember(edits, selected) {
        selected?.let { entry ->
            val old = edits.firstOrNull(entry::sameRun)
            when {
                old == entry || old == null && entry.original == entry.replacement -> edits
                entry.original == entry.replacement -> edits - listOfNotNull(old).toSet()
                old == null -> edits + entry
                else -> edits.map { if (entry.sameRun(it)) entry else it }
            }
        } ?: edits
    }
    val pending = candidate != edits
    LaunchedEffect(session, page, candidate) {
        val current = session ?: return@LaunchedEffect
        error = null
        working = true
        try {
            if (pending) delay(240)
            require(candidate.size <= 256) { "Save up to 256 text changes at a time." }
            val rendered = current.render(page, candidate.filter { it.page == page })
            frame = rendered
            if (pending) latestCommit(candidate)
        } catch (cancelled: CancellationException) { throw cancelled }
        catch (problem: Exception) { error = problem.message ?: "Could not preview this page." }
        catch (_: OutOfMemoryError) { error = "This page exceeds the device's preview memory." }
        finally { working = false }
    }
    val current = session
    Column(Modifier.fillMaxSize().safeDrawingPadding().imePadding().padding(12.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
            Text("Edit PDF text", style = MaterialTheme.typography.titleLarge)
            if (edits.isNotEmpty()) TextButton({ changes = true }, enabled = !pending) { Text("Changes (${edits.size})") }
            TextButton(close, enabled = !pending) { Text("Done") }
        }
        if (current != null) Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
            TextButton({ selected = null; page-- }, enabled = page > 1 && !pending) { Text("Previous") }
            Text("Page $page of ${current.pages}")
            TextButton({ selected = null; page++ }, enabled = page < current.pages && !pending) { Text("Next") }
        }
        val shown = frame
        Box(Modifier.weight(1f).fillMaxWidth(), contentAlignment = Alignment.Center) {
            if (shown != null) HitPage(shown, page, selected, !working && !pending) { selected = it.target }
            else if (openError == null && error == null) CircularProgressIndicator()
        }
        val message = openError ?: error
        if (message != null) Text(message, color = MaterialTheme.colorScheme.error)
        else if (working || pending) Supporting("Updating page preview…")
        else if (shown?.hits?.isEmpty() == true) Supporting("This page has no visible editable text.")
        else Supporting("Tap text on the page to change it. The preview updates as you type.")
        val target = selected
        if (target != null) {
            val focus = remember { FocusRequester() }
            val keyboard = LocalSoftwareKeyboardController.current
            LaunchedEffect(target.page, target.operatorIndex, target.stringIndex) {
                focus.requestFocus()
                keyboard?.show()
            }
            OutlinedTextField(target.replacement, { if (it.length <= 512) selected = target.copy(replacement = it) },
                singleLine = true, label = { Text("Selected text") }, modifier = Modifier.fillMaxWidth().focusRequester(focus))
        }
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
            TextButton({ picker = true }, enabled = !working && !pending && !shown?.hits.isNullOrEmpty()) { Text("Choose text") }
            if (target != null) TextButton({ selected = target.copy(replacement = target.original) },
                enabled = target.original != target.replacement) { Text("Restore original") }
        }
    }
    if (changes) AlertDialog(onDismissRequest = { changes = false }, title = { Text("Pending changes") },
        text = { LazyColumn { items(edits) { edit ->
            TextButton({ page = edit.page; selected = edit; changes = false }, modifier = Modifier.fillMaxWidth()) {
                Text("Page ${edit.page} · ${edit.original} → ${edit.replacement.ifEmpty { "(deleted)" }}")
            }
        } } },
        confirmButton = { TextButton({ changes = false }) { Text("Close") } })
    if (picker) AlertDialog(onDismissRequest = { picker = false }, title = { Text("Text on page $page") },
        text = { LazyColumn { items(frame?.hits.orEmpty()) { hit ->
            TextButton({ selected = hit.target; picker = false }, modifier = Modifier.fillMaxWidth()) { Text(hit.target.replacement) }
        } } },
        confirmButton = { TextButton({ picker = false }) { Text("Close") } })
}

@Composable
private fun HitPage(frame: PdfTextPage, page: Int, selected: PdfRunEdit?, enabled: Boolean, select: (PdfTextHit) -> Unit) {
    val color = MaterialTheme.colorScheme.primary
    val onSelect by rememberUpdatedState(select)
    val ratio = frame.image.width.toFloat() / frame.image.height
    var zoom by remember(page) { mutableFloatStateOf(1f) }
    var pan by remember(page) { mutableStateOf(Offset.Zero) }
    BoxWithConstraints(Modifier.fillMaxSize().clipToBounds(), contentAlignment = Alignment.Center) {
        val width = minOf(maxWidth, maxHeight * ratio)
        val density = LocalDensity.current
        val imageWidth = with(density) { width.toPx() }
        val imageHeight = imageWidth / ratio
        val viewport = constraints
        Box(Modifier.fillMaxSize().pointerInput(page, imageWidth, imageHeight, viewport) {
            detectTransformGestures { center, move, scale, _ ->
                val next = (zoom * scale).coerceIn(1f, 5f)
                val relativeCenter = center - Offset(size.width / 2f, size.height / 2f)
                val translated = relativeCenter + (pan - relativeCenter) * (next / zoom) + move
                val limitX = ((imageWidth * next - size.width) / 2f).coerceAtLeast(0f)
                val limitY = ((imageHeight * next - size.height) / 2f).coerceAtLeast(0f)
                pan = Offset(translated.x.coerceIn(-limitX, limitX), translated.y.coerceIn(-limitY, limitY))
                zoom = next
            }
        }, contentAlignment = Alignment.Center) {
            Box(Modifier.size(width, width / ratio).graphicsLayer {
                scaleX = zoom
                scaleY = zoom
                translationX = pan.x
                translationY = pan.y
            }) {
                Image(frame.image.asImageBitmap(), "Editable PDF page $page", Modifier.fillMaxSize(), contentScale = ContentScale.FillBounds)
                Canvas(Modifier.fillMaxSize().pointerInput(frame, enabled) {
                    if (enabled) detectTapGestures { tap ->
                        val x = tap.x / size.width
                        val y = tap.y / size.height
                        val hit = frame.hits.asReversed().firstOrNull { it.bounds.contains(x, y) }
                        if (hit != null) onSelect(hit)
                    }
                }) {
                    val r = selected?.let { id -> frame.hits.firstOrNull { id.sameRun(it.target) }?.bounds }
                    if (r != null) drawRect(color, Offset(r.left * size.width, r.top * size.height),
                        Size(r.width() * size.width, r.height() * size.height), style = Stroke(1.5.dp.toPx() / zoom))
                }
            }
        }
        TextButton({
            zoom = if (zoom > 1.01f) 1f else 2f
            pan = Offset.Zero
        }, modifier = Modifier.align(Alignment.TopEnd)) { Text(if (zoom > 1.01f) "Fit page" else "Zoom in") }
    }
}
