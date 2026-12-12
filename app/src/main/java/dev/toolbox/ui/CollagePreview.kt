package dev.toolbox.ui

import android.graphics.Paint
import android.net.Uri
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.size
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Slider
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.saveable.mapSaver
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import dev.toolbox.core.processing.CollagePlacement
import dev.toolbox.feature.image.ToolImagePreview
import dev.toolbox.feature.image.drawCollagePhoto
import kotlin.math.roundToInt

internal class CollageFraming {
    private val placements = mutableStateMapOf<Uri, CollagePlacement>()

    operator fun get(uri: Uri) = placements[uri] ?: CollagePlacement()
    operator fun set(uri: Uri, position: CollagePlacement) {
        if (position == CollagePlacement()) placements.remove(uri) else placements[uri] = position
    }

    fun remove(uri: Uri) { placements.remove(uri) }

    companion object {
        val Saver = mapSaver(
            save = { framing: CollageFraming ->
                framing.placements.entries.associate { (uri, p) ->
                    uri.toString() to floatArrayOf(p.x, p.y, p.zoom, p.quarterTurns.toFloat())
                }
            },
            restore = { saved ->
                CollageFraming().also { framing ->
                    saved.forEach { (uri, value) ->
                        val p = value as FloatArray
                        framing[Uri.parse(uri)] = CollagePlacement(p[0], p[1], p[2], p.getOrNull(3)?.toInt() ?: 0)
                    }
                }
            },
        )
    }
}

@Composable
internal fun CollagePreview(
    sources: List<SelectedDocument>, images: Map<Uri, ToolImagePreview?>, framing: CollageFraming,
    columns: Int, ratio: Float, background: Color, enabled: Boolean,
) {
    var selected by rememberSaveable { mutableStateOf<Uri?>(null) }
    val active = sources.firstOrNull { it.uri == selected } ?: sources.first()
    val rows = sources.chunked(columns)
    BoxWithConstraints(Modifier.fillMaxWidth(), contentAlignment = Alignment.Center) {
        val width = minOf(maxWidth, 300.dp * ratio)
        // The renderer writes columns from the left edge for every device locale.
        CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Ltr) {
            Column(Modifier.size(width, width / ratio).background(background)) {
                for (row in rows) {
                    Row(Modifier.fillMaxWidth().weight(1f)) {
                        for (photo in row) key(photo.uri) {
                            CollageCell(photo, images[photo.uri], framing, photo.uri == active.uri, enabled,
                                select = { selected = photo.uri }, modifier = Modifier.weight(1f).fillMaxHeight())
                        }
                        if (row.size < columns) Spacer(Modifier.weight((columns - row.size).toFloat()))
                    }
                }
            }
        }
    }
    Text("Tap a photo to adjust it, or drag it inside its tile.", style = MaterialTheme.typography.bodySmall)
    val placement = framing[active.uri]
    Row(verticalAlignment = Alignment.CenterVertically) {
        Text("${active.name} · ${(100 * placement.zoom).roundToInt()}% · ${placement.quarterTurns * 90}°", Modifier.weight(1f))
        TextButton(onClick = { framing.remove(active.uri) }, enabled = enabled && placement != CollagePlacement()) {
            Text("Reset framing")
        }
    }
    val canAdjust = enabled && images[active.uri] != null
    Row {
        TextButton(onClick = { framing[active.uri] = framing[active.uri].rotated(clockwise = false) }, enabled = canAdjust) {
            Text("Rotate left")
        }
        TextButton(onClick = { framing[active.uri] = framing[active.uri].rotated(clockwise = true) }, enabled = canAdjust) {
            Text("Rotate right")
        }
    }
    Slider(value = placement.zoom, onValueChange = { framing[active.uri] = placement.copy(zoom = it) },
        valueRange = 1f..4f, enabled = canAdjust,
        modifier = Modifier.fillMaxWidth().semantics { contentDescription = "Photo zoom" })
    if (images.containsKey(active.uri) && images[active.uri] == null) {
        Text("Preview unavailable for ${active.name}.", style = MaterialTheme.typography.bodySmall)
    }
}

@Composable
private fun CollageCell(
    photo: SelectedDocument, image: ToolImagePreview?, framing: CollageFraming,
    active: Boolean, enabled: Boolean, select: () -> Unit, modifier: Modifier,
) {
    val currentSelect by rememberUpdatedState(select)
    val placement = framing[photo.uri]
    var tileSize by remember { mutableStateOf(IntSize.Zero) }
    val paint = remember { Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG) }
    Canvas(modifier.onSizeChanged { tileSize = it }.clipToBounds()
        .then(if (active) Modifier.border(2.dp, MaterialTheme.colorScheme.primary) else Modifier)
        .clickable(enabled = enabled, onClickLabel = "Select photo", onClick = select)
        .semantics {
            contentDescription = "Frame ${photo.name}"
            selected = active
            if (enabled && image != null) {
                fun pan(dx: Float, dy: Float): Boolean {
                    currentSelect()
                    val w = tileSize.width.toFloat()
                    val h = tileSize.height.toFloat()
                    if (w <= 0f || h <= 0f) return false
                    val p = framing[photo.uri]
                    val moved = p.frame(image.sourceWidth, image.sourceHeight, w, h).drag(p, dx * w, dy * h)
                    framing[photo.uri] = moved
                    return p != moved
                }
                customActions = listOf(
                    CustomAccessibilityAction("Move photo left") { pan(-.2f, 0f) },
                    CustomAccessibilityAction("Move photo right") { pan(.2f, 0f) },
                    CustomAccessibilityAction("Move photo up") { pan(0f, -.2f) },
                    CustomAccessibilityAction("Move photo down") { pan(0f, .2f) },
                )
            }
        }
        .pointerInput(photo.uri, image, enabled) {
            if (!enabled || image == null) return@pointerInput
            detectDragGestures(onDragStart = { currentSelect() }) { change, delta ->
                change.consume()
                val p = framing[photo.uri]
                val frame = p.frame(image.sourceWidth, image.sourceHeight, size.width.toFloat(), size.height.toFloat())
                framing[photo.uri] = frame.drag(p, delta.x, delta.y)
            }
        }
    ) {
        if (image != null && size.width > 0f && size.height > 0f) {
            drawContext.canvas.nativeCanvas.drawCollagePhoto(image.bitmap, image.sourceWidth, image.sourceHeight,
                size.width, size.height, placement, paint)
        }
    }
}
