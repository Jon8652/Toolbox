package dev.toolbox.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import dev.toolbox.feature.security.LockMethod
import dev.toolbox.feature.security.extendPattern
import kotlin.math.hypot

@Composable
internal fun LockInput(method: LockMethod, input: String, enabled: Boolean, change: (String) -> Unit) {
    Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(4.dp)) {
        if (method == LockMethod.PATTERN) {
            Supporting("Connect or tap 4–9 dots.")
            PatternPad(input, enabled, change)
            TextButton({ change("") }, enabled = enabled && input.isNotEmpty()) { Text("Clear pattern") }
        } else {
            Supporting("Enter 6–12 digits.")
            Text("●".repeat(input.length).ifEmpty { "—" }, modifier = Modifier.semantics {
                contentDescription = "${input.length} digits entered"
            })
            for (row in listOf("123", "456", "789", "×0⌫")) {
                Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                    for (key in row) {
                        OutlinedButton({
                            change(when (key) {
                                '×' -> ""
                                '⌫' -> input.dropLast(1)
                                else -> if (input.length < 12) input + key else input
                            })
                        }, enabled = enabled, modifier = Modifier.width(68.dp).semantics {
                            if (key == '×') contentDescription = "Clear PIN"
                            if (key == '⌫') contentDescription = "Delete last digit"
                        }) { Text(key.toString()) }
                    }
                }
            }
        }
    }
}

@Composable
private fun PatternPad(input: String, enabled: Boolean, change: (String) -> Unit) {
    val latestInput by rememberUpdatedState(input)
    val onChange by rememberUpdatedState(change)
    val active = MaterialTheme.colorScheme.primary
    val normal = MaterialTheme.colorScheme.onSurfaceVariant
    Box(Modifier.size(216.dp).testTag("app-pattern-pad").pointerInput(enabled) {
        if (!enabled) return@pointerInput
        awaitEachGesture {
            // Read the selection at pointer down, after any previous gesture has recomposed.
            val first = awaitFirstDown(requireUnconsumed = false)
            var path = latestInput
            val cell = size.width / 3f
            fun hit(p: Offset) {
                for (i in 0..8) {
                    val center = Offset((i % 3 + .5f) * cell, (i / 3 + .5f) * cell)
                    if (hypot(p.x - center.x, p.y - center.y) <= cell * .33f) {
                        val next = extendPattern(path, i + 1)
                        if (next != path) { path = next; onChange(path) }
                        break
                    }
                }
            }
            hit(first.position); first.consume()
            do {
                val event = awaitPointerEvent()
                val finger = event.changes.firstOrNull { it.id == first.id } ?: break
                hit(finger.position); finger.consume()
            } while (finger.pressed)
        }
    }) {
        Canvas(Modifier.fillMaxSize()) {
            fun center(i: Int) = Offset(((i - 1) % 3 + .5f) * size.width / 3, ((i - 1) / 3 + .5f) * size.height / 3)
            input.zipWithNext().forEach { (a, b) -> drawLine(active, center(a.digitToInt()), center(b.digitToInt()), 3.dp.toPx()) }
            for (i in 1..9) drawCircle(if (i.digitToChar() in input) active else normal, 8.dp.toPx(), center(i))
        }
        Column {
            for (row in 0..2) Row {
                for (column in 0..2) {
                    val node = row * 3 + column + 1
                    Spacer(Modifier.size(72.dp).semantics {
                        contentDescription = "Pattern dot $node"
                        role = Role.Button
                        onClick {
                            if (enabled) onChange(extendPattern(latestInput, node))
                            enabled
                        }
                    })
                }
            }
        }
    }
}
