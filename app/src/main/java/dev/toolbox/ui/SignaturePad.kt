package dev.toolbox.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import java.util.Locale

internal fun fraction(value: Float): String = String.format(Locale.ROOT, "%.4f", value.coerceIn(0f, 1f)).trimEnd('0').trimEnd('.')

@Composable
internal fun SignaturePad(encoded: String, enabled: Boolean, update: (String) -> Unit) {
    val strokes = remember(encoded) {
        if (encoded.isBlank()) emptyList() else encoded.split(';').map { stroke ->
            stroke.split(' ').map { coordinate ->
                Offset(coordinate.substringBefore(',').toFloat(), coordinate.substringAfter(',').toFloat())
            }
        }
    }
    val latestStrokes by rememberUpdatedState(strokes)
    val latestEncoded by rememberUpdatedState(encoded)
    val commit by rememberUpdatedState(update)
    var active by remember { mutableStateOf(emptyList<Offset>()) }
    val shape = RoundedCornerShape(12.dp)
    Supporting("Draw with a finger or stylus. Lift to start another stroke.")
    Canvas(Modifier.fillMaxWidth().height(150.dp).clip(shape).background(Color.White)
        .border(1.dp, MaterialTheme.colorScheme.outlineVariant, shape)
        .semantics { contentDescription = "Draw signature here" }
        .pointerInput(enabled) {
            if (!enabled) return@pointerInput
            fun unit(point: Offset) = Offset((point.x / size.width).coerceIn(0f, 1f), (point.y / size.height).coerceIn(0f, 1f))
            awaitEachGesture {
                val down = awaitFirstDown()
                val remaining = 2048 - latestStrokes.sumOf { it.size }
                if (remaining < 2) return@awaitEachGesture
                down.consume()
                val stroke = mutableListOf(unit(down.position))
                active = stroke.toList()
                try {
                    do {
                        val change = awaitPointerEvent().changes.firstOrNull { it.id == down.id } ?: break
                        val next = unit(change.position)
                        if (stroke.size < remaining && (next - stroke.last()).getDistance() >= 0.002f) {
                            stroke.add(next)
                            active = stroke.toList()
                        }
                        change.consume()
                    } while (change.pressed)
                    if (stroke.size >= 2) {
                        val line = stroke.joinToString(" ") { "${fraction(it.x)},${fraction(it.y)}" }
                        commit(if (latestEncoded.isEmpty()) line else "$latestEncoded;$line")
                    }
                } finally { active = emptyList() }
            }
        }) {
        for (stroke in strokes + listOf(active)) {
            for (i in 1 until stroke.size) {
                val a = stroke[i - 1]
                val b = stroke[i]
                drawLine(Color.Black, Offset(a.x * size.width, a.y * size.height), Offset(b.x * size.width, b.y * size.height),
                    strokeWidth = 2.dp.toPx(), cap = StrokeCap.Round)
            }
        }
    }
    if (strokes.sumOf { it.size } >= 2047) Supporting("The signature reached the 2,048-point limit.")
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        TextButton({ update(encoded.substringBeforeLast(';', "")) }, enabled = enabled && encoded.isNotBlank()) { Text("Undo stroke") }
        TextButton({ update("") }, enabled = enabled && encoded.isNotBlank()) { Text("Clear signature") }
    }
}
