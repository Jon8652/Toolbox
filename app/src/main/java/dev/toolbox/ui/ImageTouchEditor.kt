package dev.toolbox.ui

import android.graphics.Bitmap
import android.net.Uri
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.size
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import dev.toolbox.core.processing.ImageOperation
import dev.toolbox.feature.image.decodeToolPreview
import dev.toolbox.feature.image.drawImageCaption
import dev.toolbox.feature.image.previewImageAdjustment
import java.util.Locale
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.coroutines.delay
import kotlin.math.roundToInt

private val cornerTools = setOf(ImageOperation.PERSPECTIVE, ImageOperation.SCAN)
private val sampleTools = setOf(ImageOperation.COLOR_PICKER, ImageOperation.CHROMA_KEY)
internal val pointEditTools = cornerTools + setOf(ImageOperation.COLOR_PICKER, ImageOperation.DRAW, ImageOperation.MASK)
internal val interactiveImageTools = boxTools + cornerTools + sampleTools +
    setOf(ImageOperation.MASK, ImageOperation.DRAW, ImageOperation.HISTOGRAM, ImageOperation.ADJUST)

private fun decodePaths(text: String): List<List<Offset>> =
    text.splitToSequence(';').take(1024).map { stroke ->
        stroke.trim().splitToSequence(' ').take(2048).mapNotNull { pair ->
            val x = pair.substringBefore(',').toFloatOrNull()
            val y = pair.substringAfter(',', "").toFloatOrNull()
            if (x != null && y != null && x in 0f..1f && y in 0f..1f) Offset(x, y) else null
        }.toList()
    }.filter { it.isNotEmpty() }.toList()

private fun encode(points: List<Offset>) = points.joinToString(" ") { "${fraction(it.x)},${fraction(it.y)}" }

private fun hexPixel(bitmap: Bitmap, at: Offset): String {
    val x = (at.x.coerceIn(0f, 1f) * (bitmap.width - 1)).roundToInt()
    val y = (at.y.coerceIn(0f, 1f) * (bitmap.height - 1)).roundToInt()
    return String.format(Locale.ROOT, "#%06X", bitmap.getPixel(x, y) and 0xffffff)
}

@Composable
internal fun ImageTouchEditor(uri: Uri, operation: ImageOperation, draft: ImageDraft, change: (ImageDraft) -> Unit, enabled: Boolean) {
    val context = LocalContext.current
    var error by remember(uri) { mutableStateOf<String?>(null) }
    val loaded by produceState<Bitmap?>(null, uri) {
        value = null
        try {
            value = decodeToolPreview(context, uri, 900)
        } catch (cancelled: CancellationException) { throw cancelled }
        catch (_: Exception) { error = "Preview unavailable. Check that the source is a supported still image." }
        catch (_: OutOfMemoryError) { error = "The device has insufficient memory for this preview." }
    }
    val bitmap = loaded
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        SectionTitle("Image preview")
        if (bitmap == null) {
            Supporting(error ?: "Loading preview…")
        } else {
            val instruction = when (operation) {
                ImageOperation.ADJUST -> "The preview uses a sampled image. Blur and sharpening use full-resolution pixels in the saved file."
                ImageOperation.MASK -> "Draw a lasso, or tap vertices around the area. The outline closes automatically."
                ImageOperation.DRAW -> "Draw on the image. Lift your finger to start another stroke."
                ImageOperation.PERSPECTIVE, ImageOperation.SCAN -> "Tap the top-left, top-right, bottom-right and bottom-left corners in order. Drag a corner to refine it."
                ImageOperation.COLOR_PICKER -> "Tap a pixel to preview its color. The saved report measures the source pixel."
                ImageOperation.CHROMA_KEY -> "Tap to sample the color to remove, or enter its hex value above."
                ImageOperation.HISTOGRAM -> "The preview samples the displayed image. The saved report uses full pixel counts."
                else -> "Drag across the image to set the rectangle, or enter exact coordinates above."
            }
            Supporting(instruction)
            if (operation == ImageOperation.ADJUST) AdjustmentPreview(bitmap,draft) else InteractiveCanvas(bitmap, operation, draft, change, enabled)
            if (operation == ImageOperation.HISTOGRAM) Histogram(bitmap)
            if (operation in sampleTools) {
                decodePaths(draft.points).firstOrNull()?.firstOrNull()?.let { point ->
                    Text("Preview color · ${hexPixel(bitmap, point)}")
                }
            }
        }
        if (operation in pointEditTools || operation == ImageOperation.CHROMA_KEY) {
            PointControls(operation, draft, enabled, change)
        }
    }
}

@Composable
private fun AdjustmentPreview(bitmap: Bitmap, draft: ImageDraft) {
    var error by remember(bitmap, draft.mode, draft.amount) { mutableStateOf(false) }
    val edited by produceState(bitmap, bitmap, draft.mode, draft.amount) {
        try {
            delay(90)
            value = previewImageAdjustment(bitmap, draft.mode, draft.amount)
        } catch (cancelled: CancellationException) { throw cancelled }
        catch (_: Exception) { value = bitmap; error = true }
        catch (_: OutOfMemoryError) { value = bitmap; error = true }
    }
    val aspect = bitmap.width.toFloat()/bitmap.height
    BoxWithConstraints(Modifier.fillMaxWidth(), contentAlignment = Alignment.Center) {
        val width = minOf(maxWidth, 360.dp*aspect)
        Image(edited.asImageBitmap(), "Adjusted image preview", Modifier.size(width, width/aspect), contentScale = ContentScale.FillBounds)
    }
    if (error) Supporting("The adjusted preview is unavailable. Showing the source image.")
}

@Composable
private fun PointControls(operation: ImageOperation, draft: ImageDraft, enabled: Boolean, change: (ImageDraft) -> Unit) {
    var coordinates by remember(operation) { mutableStateOf(false) }
    val drawing = operation == ImageOperation.DRAW
    Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
        if (drawing || operation in cornerTools || operation == ImageOperation.MASK) {
            TextButton({
                val delimiter = if (drawing) ';' else ' '
                change(draft.copy(points = draft.points.trim().substringBeforeLast(delimiter, "")))
            }, enabled = enabled && draft.points.isNotBlank()) { Text(if (drawing) "Undo stroke" else "Undo point") }
        }
        TextButton({ change(draft.copy(points = "")) }, enabled = enabled && draft.points.isNotBlank()) { Text("Clear") }
        TextButton({ coordinates = !coordinates }) { Text(if (coordinates) "Hide coordinates" else "Coordinates") }
    }
    if (coordinates) OutlinedTextField(draft.points, { change(draft.copy(points = it.take(65_537))) }, Modifier.fillMaxWidth(),
        label = { Text("Normalized points") }, supportingText = { Text("Enter x,y pairs from 0 to 1 separated by spaces. For separate strokes, use a semicolon.") },
        minLines = 1, maxLines = 4, enabled = enabled)
}

@Composable
private fun InteractiveCanvas(bitmap: Bitmap, operation: ImageOperation, draft: ImageDraft, change: (ImageDraft) -> Unit, enabled: Boolean) {
    val stored = remember(draft.points) { decodePaths(draft.points) }
    val box = remember(draft.region) { try { parsedRegion(draft.region) } catch (_: IllegalArgumentException) { null } }
    val latest by rememberUpdatedState(draft)
    val latestPaths by rememberUpdatedState(stored)
    val commit by rememberUpdatedState(change)
    var active by remember(bitmap) { mutableStateOf<List<Offset>>(emptyList()) }
    val aspect = bitmap.width.toFloat() / bitmap.height
    val ink = remember(draft.color) { try { Color(android.graphics.Color.parseColor(draft.color)) } catch (_: IllegalArgumentException) { Color.Red } }
    val accent = Color(0xFF0EAA99)
    BoxWithConstraints(Modifier.fillMaxWidth(), contentAlignment = Alignment.Center) {
        val width = minOf(maxWidth, 360.dp * aspect)
        Box(Modifier.size(width, width / aspect).background(Color.LightGray)) {
            Image(bitmap.asImageBitmap(), "Oriented source image", Modifier.fillMaxSize(), contentScale = ContentScale.FillBounds)
            Canvas(Modifier.fillMaxSize().semantics { contentDescription = "Image selection surface" }
                .pointerInput(bitmap, operation, enabled) {
                    if (!enabled || operation == ImageOperation.HISTOGRAM) return@pointerInput
                    fun unit(p: Offset) = Offset((p.x / size.width).coerceIn(0f, 1f), (p.y / size.height).coerceIn(0f, 1f))
                    awaitEachGesture {
                        val down = awaitFirstDown()
                        val start = unit(down.position)
                        down.consume()
                        val prior = latestPaths
                        val polygon = prior.firstOrNull().orEmpty()
                        val nearest = if (operation in cornerTools && polygon.size == 4)
                            polygon.indices.minBy { (polygon[it] - start).getDistanceSquared() } else -1
                        val stroke = mutableListOf(start)
                        val limit = if (operation == ImageOperation.MASK) 512 else 2048 - prior.sumOf { it.size }
                        var end = start
                        try {
                            do {
                                val pointer = awaitPointerEvent().changes.firstOrNull { it.id == down.id } ?: break
                                end = unit(pointer.position)
                                pointer.consume()
                                if ((operation == ImageOperation.DRAW || operation == ImageOperation.MASK) &&
                                    stroke.size < limit && (end - stroke.last()).getDistance() >= .003f) stroke.add(end)
                                active = when {
                                    operation in boxTools -> listOf(start, end)
                                    operation in sampleTools -> listOf(end)
                                    operation in cornerTools -> if (nearest >= 0) polygon.toMutableList().apply { this[nearest] = end } else (polygon + end).take(4)
                                    else -> stroke.toList()
                                }
                            } while (pointer.pressed)
                            val current = latest
                            when {
                                operation in boxTools && kotlin.math.abs(start.x-end.x) > .002f && kotlin.math.abs(start.y-end.y) > .002f ->
                                    commit(current.copy(region = listOf(minOf(start.x,end.x), minOf(start.y,end.y), maxOf(start.x,end.x), maxOf(start.y,end.y)).map(::fraction)))
                                operation in sampleTools -> commit(current.copy(points = encode(listOf(end)), color = if (operation == ImageOperation.CHROMA_KEY) hexPixel(bitmap, end) else current.color))
                                operation in cornerTools -> commit(current.copy(points = encode(active)))
                                operation == ImageOperation.DRAW && stroke.size >= 2 && limit >= 2 ->
                                    commit(current.copy(points = listOf(current.points, encode(stroke)).filter { it.isNotBlank() }.joinToString(";")))
                                operation == ImageOperation.MASK -> {
                                    val vertices = if (stroke.size >= 3) {
                                        if ((stroke.first() - stroke.last()).getDistance() < .004f) stroke.dropLast(1) else stroke
                                    } else (polygon + end).take(512)
                                    commit(current.copy(points = encode(vertices)))
                                }
                            }
                        } finally { active = emptyList() }
                    }
                }) {
                fun pos(p: Offset) = Offset(p.x * size.width, p.y * size.height)
                if (operation in boxTools) {
                    val r = if (active.size == 2) listOf(minOf(active[0].x,active[1].x), minOf(active[0].y,active[1].y), maxOf(active[0].x,active[1].x), maxOf(active[0].y,active[1].y)) else box
                    r?.let {
                        val at = Offset(it[0]*size.width, it[1]*size.height)
                        val extent = Size((it[2]-it[0])*size.width, (it[3]-it[1])*size.height)
                        val lettering = operation == ImageOperation.WATERMARK || operation == ImageOperation.TEXT_OVERLAY
                        if (lettering && draft.value.isNotBlank() && draft.value.length <= 256 && draft.value.none(Char::isISOControl) && extent.width > 0f && extent.height > 0f) {
                            val bounds = android.graphics.RectF(at.x, at.y, at.x + extent.width, at.y + extent.height)
                            try {
                                drawImageCaption(drawContext.canvas.nativeCanvas, bounds, draft.value, ink.toArgb(),
                                    if (operation == ImageOperation.WATERMARK) draft.amount.coerceIn(0f, 1f) else 1f)
                            } catch (_: IllegalArgumentException) {
                                // Invalid or invisible draft text leaves only the editable bounds.
                            }
                        } else {
                            drawRect(accent.copy(alpha = .18f), at, extent)
                        }
                        drawRect(accent, at, extent, style = Stroke(2.dp.toPx()))
                    }
                } else {
                    val overlay = if (operation == ImageOperation.DRAW) stored + listOf(active) else if (active.isNotEmpty()) listOf(active) else stored
                    for (stroke in overlay.filter { it.isNotEmpty() }) {
                        val p = Path().apply {
                            val first = pos(stroke.first())
                            moveTo(first.x,first.y)
                            for (point in stroke.drop(1)) { val next = pos(point); lineTo(next.x,next.y) }
                            if ((operation in cornerTools || operation == ImageOperation.MASK) && stroke.size > 2) close()
                        }
                        if (operation == ImageOperation.MASK) drawPath(p, accent.copy(alpha=.22f))
                        drawPath(p, if (operation == ImageOperation.DRAW) ink else accent, style = Stroke(2.dp.toPx(), cap = StrokeCap.Round))
                        if (operation in sampleTools || operation in cornerTools || stroke.size < 3) {
                            for (point in stroke) {
                                drawCircle(Color.White, 6.dp.toPx(), pos(point))
                                drawCircle(accent, 4.dp.toPx(), pos(point))
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun Histogram(bitmap: Bitmap) {
    val bins by produceState<Array<IntArray>?>(null, bitmap) {
        value = withContext(Dispatchers.Default) {
            val result = Array(3) { IntArray(256) }
            val row = IntArray(bitmap.width)
            for (y in 0 until bitmap.height) {
                bitmap.getPixels(row,0,row.size,0,y,row.size,1)
                for (pixel in row) {
                    result[0][pixel ushr 16 and 255]++
                    result[1][pixel ushr 8 and 255]++
                    result[2][pixel and 255]++
                }
            }
            result
        }
    }
    val channels = bins ?: return
    val maximum = channels.maxOf { it.maxOrNull() ?: 1 }.coerceAtLeast(1)
    val colors = listOf(Color(0xFFC54D47), Color(0xFF397A42), Color(0xFF306BAA))
    Canvas(Modifier.fillMaxWidth().height(96.dp).background(MaterialTheme.colorScheme.surfaceContainer)
        .semantics { contentDescription = "Sampled red, green and blue histograms from dark to light" }) {
        channels.forEachIndexed { channel, counts ->
            val line = Path()
            counts.forEachIndexed { i, n ->
                val x = i * size.width / 255f
                val y = size.height * (1f - n.toFloat() / maximum)
                if (i == 0) line.moveTo(x,y) else line.lineTo(x,y)
            }
            drawPath(line, colors[channel], style = Stroke(1.5.dp.toPx()))
        }
    }
    Supporting("Red, green and blue channel counts · dark to light")
}
