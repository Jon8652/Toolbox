package dev.toolbox.ui

import android.content.ContentResolver
import android.graphics.Bitmap
import android.graphics.pdf.PdfRenderer
import android.net.Uri
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.size
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import dev.toolbox.core.processing.ProcessingLimits
import dev.toolbox.core.processing.validateRegion
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlin.math.roundToInt

internal fun parsedRegion(values: List<String>): List<Float> = values.map {
    it.trim().replace(',', '.').toFloatOrNull() ?: throw IllegalArgumentException("Enter four numeric rectangle coordinates.")
}.also(::validateRegion)

@Composable
internal fun RegionFields(values: List<String>, enabled: Boolean, change: (List<String>) -> Unit) {
    SectionTitle("Rectangle")
    Supporting("Use fractions of the visible width and height. The top-left corner is 0, 0 and the bottom-right is 1, 1.")
    val labels = listOf("Left", "Top", "Right", "Bottom")
    for (pair in listOf(0..1, 2..3)) {
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            for (index in pair) {
                NumberField(labels[index], values[index], enabled, Modifier.weight(1f), KeyboardType.Decimal) { text ->
                    change(values.toMutableList().apply { this[index] = text })
                }
            }
        }
    }
}

private data class PageImage(val bitmap: Bitmap, val count: Int)

private fun renderPreview(resolver: ContentResolver, uri: Uri, number: Int): PageImage {
    require(number > 0) { "Enter an existing page number to preview the placement." }
    val descriptor = requireNotNull(resolver.openFileDescriptor(uri, "r"))
    return descriptor.use { fd ->
        require(fd.statSize <= ProcessingLimits.PDF_BYTES) { "Choose a PDF smaller than 2 GiB." }
        val renderer = PdfRenderer(fd)
        try {
            require(renderer.pageCount in 1..2000 && number <= renderer.pageCount) { "Choose an existing page in a PDF of up to 2,000 pages." }
            val page = renderer.openPage(number - 1)
            try {
                val scale = 900f / maxOf(page.width, page.height).coerceAtLeast(1)
                val image = Bitmap.createBitmap((page.width * scale).roundToInt().coerceAtLeast(1),
                    (page.height * scale).roundToInt().coerceAtLeast(1), Bitmap.Config.ARGB_8888)
                image.eraseColor(android.graphics.Color.WHITE)
                page.render(image, null, null, PdfRenderer.Page.RENDER_MODE_FOR_DISPLAY)
                PageImage(image, renderer.pageCount)
            } finally { page.close() }
        } finally { renderer.close() }
    }
}

@Composable
internal fun PdfRegionPreview(uri: Uri, firstPage: Int, values: List<String>, enabled: Boolean, change: (List<String>) -> Unit) {
    val resolver = LocalContext.current.contentResolver
    var number by remember(uri, firstPage) { mutableIntStateOf(firstPage) }
    var error by remember(uri, number) { mutableStateOf<String?>(null) }
    val image by produceState<PageImage?>(null, uri, number) {
        value = null
        try {
            value = withContext(Dispatchers.IO) { renderPreview(resolver, uri, number) }
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            error = "This page could not be previewed. Check the page selection and file access."
        } catch (_: OutOfMemoryError) {
            error = "The device has insufficient memory for this preview."
        }
    }
    val preview = image
    if (preview == null) {
        Supporting(error ?: "Loading page preview…")
        return
    }
    SectionTitle("Placement preview")
    Supporting("Drag across page $number to set the rectangle. Changes apply to all selected pages.")
    val bitmap = preview.bitmap
    val ratio = bitmap.width.toFloat() / bitmap.height
    val shown = remember(values) { try { parsedRegion(values) } catch (_: IllegalArgumentException) { null } }
    val commit by rememberUpdatedState(change)
    var dragging by remember(uri, number) { mutableStateOf<List<Float>?>(null) }
    val color = MaterialTheme.colorScheme.primary
    BoxWithConstraints(Modifier.fillMaxWidth(), contentAlignment = Alignment.Center) {
        val width = minOf(maxWidth, 320.dp * ratio)
        Box(Modifier.size(width, width / ratio)) {
            Image(bitmap.asImageBitmap(), "Preview of PDF page $number", Modifier.fillMaxSize(), contentScale = ContentScale.FillBounds)
            Canvas(Modifier.fillMaxSize().pointerInput(uri, number, enabled) {
                if (!enabled) return@pointerInput
                var start = Offset.Zero
                fun unit(point: Offset) = Offset((point.x / size.width).coerceIn(0f, 1f), (point.y / size.height).coerceIn(0f, 1f))
                detectDragGestures(
                    onDragStart = { start = unit(it) },
                    onDragCancel = { dragging = null },
                    onDragEnd = {
                        dragging?.takeIf { it[2] > it[0] && it[3] > it[1] }?.let { commit(it.map(::fraction)) }
                        dragging = null
                    },
                ) { pointer, _ ->
                    pointer.consume()
                    val end = unit(pointer.position)
                    dragging = listOf(minOf(start.x, end.x), minOf(start.y, end.y), maxOf(start.x, end.x), maxOf(start.y, end.y))
                }
            }) {
                (dragging ?: shown)?.let { r ->
                    val origin = Offset(r[0] * size.width, r[1] * size.height)
                    val box = Size((r[2] - r[0]) * size.width, (r[3] - r[1]) * size.height)
                    drawRect(color.copy(alpha = 0.24f), origin, box)
                    drawRect(color, origin, box, style = Stroke(2.dp.toPx()))
                }
            }
        }
    }
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
        TextButton({ number-- }, enabled = number > 1) { Text("Previous") }
        Text("Page $number of ${preview.count}")
        TextButton({ number++ }, enabled = number < preview.count) { Text("Next") }
    }
}
