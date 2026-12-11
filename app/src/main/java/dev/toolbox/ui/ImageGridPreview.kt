package dev.toolbox.ui

import android.net.Uri
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import dev.toolbox.feature.image.ToolImagePreview
import dev.toolbox.feature.image.decodeToolPreviewWithSize
import kotlin.math.roundToInt
import kotlinx.coroutines.CancellationException

@Composable
internal fun ImageGridPreview(
    sources: List<SelectedDocument>, draft: ImageDraft, numbered: Boolean,
    framing: CollageFraming, enabled: Boolean,
) {
    val context = LocalContext.current
    val images = remember { mutableStateMapOf<Uri, ToolImagePreview?>() }
    val uris = sources.map { it.uri }
    LaunchedEffect(uris) {
        for (old in images.keys.toList() - uris.toSet()) images.remove(old)
        // Sequential thumbnail decoding bounds the memory footprint for a full 16-image selection.
        for (uri in uris) if (uri !in images) {
            images[uri] = try { decodeToolPreviewWithSize(context, uri, if (numbered) 160 else 384) }
            catch (cancelled: CancellationException) { throw cancelled }
            catch (_: Exception) { null }
            catch (_: OutOfMemoryError) { null }
        }
    }
    val w = draft.width.toIntOrNull()?.takeIf { it in 32..1024 } ?: return
    val h = draft.height.toIntOrNull()?.takeIf { it in 32..1024 } ?: return
    val columns = draft.columns.toIntOrNull()?.takeIf { it in 1..8 }?.coerceAtMost(uris.size) ?: return
    if (columns == 0) return
    val rows = (uris.size + columns - 1) / columns
    val ratio = (columns*w).toFloat() / (rows*h)
    val background = try { Color(android.graphics.Color.parseColor(draft.color)) } catch (_: IllegalArgumentException) { Color.LightGray }
    SectionTitle("Layout preview")
    if (!numbered) {
        CollagePreview(sources, images, framing, columns, ratio, background, enabled)
        return
    }
    BoxWithConstraints(Modifier.fillMaxWidth(), contentAlignment = Alignment.Center) {
        val width = minOf(maxWidth, 300.dp * ratio)
        Canvas(Modifier.size(width, width/ratio).semantics { contentDescription = "Preview of ${uris.size} images in $columns columns" }) {
            drawRect(background)
            val tileW = size.width/columns
            val tileH = size.height/rows
            for ((i,uri) in uris.withIndex()) {
                val left = (i%columns)*tileW
                val top = (i/columns)*tileH
                val footer = tileH * .15f
                val contentH = tileH-footer
                images[uri]?.let { image ->
                    val scale = minOf(tileW/image.sourceWidth, contentH/image.sourceHeight)
                    val dw = (image.sourceWidth*scale).roundToInt().coerceAtLeast(1)
                    val dh = (image.sourceHeight*scale).roundToInt().coerceAtLeast(1)
                    clipRect(left,top,left+tileW,top+contentH) {
                        drawImage(image.bitmap.asImageBitmap(), dstOffset = IntOffset((left+(tileW-dw)/2).roundToInt(),(top+(contentH-dh)/2).roundToInt()), dstSize = IntSize(dw,dh))
                    }
                }
                drawRect(Color.DarkGray, Offset(left,top+contentH), Size(tileW,footer))
                val paint = android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG).apply {
                    color = android.graphics.Color.WHITE
                    textSize = footer*.75f
                }
                drawContext.canvas.nativeCanvas.drawText((i+1).toString(),left+2.dp.toPx(),top+tileH-footer*.18f,paint)
            }
        }
    }
}
