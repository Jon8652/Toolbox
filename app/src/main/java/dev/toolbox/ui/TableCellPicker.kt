package dev.toolbox.ui

import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import dev.toolbox.feature.text.TableData
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext

@Composable
internal fun TableCellPicker(source: String, enabled: Boolean, select: (Int, Int) -> Unit) {
    val rows by produceState<List<List<String>>>(emptyList(), source) {
        value = emptyList()
        if (source.isNotBlank()) {
            delay(120)
            value = withContext(Dispatchers.Default) {
                try { TableData.previewCells(source).take(6) }
                catch (_: IllegalArgumentException) { emptyList() }
            }
        }
    }
    if (rows.isEmpty()) return
    Column {
        SectionTitle("Choose a cell")
        Supporting("Tap a cell in the first six rows and eight columns, or enter its row and column below.")
        Column(Modifier.horizontalScroll(rememberScrollState())) {
            rows.forEachIndexed { row, cells ->
                Row {
                    cells.take(8).forEachIndexed { column, cell ->
                        TextButton(
                            onClick = { select(row + 1, column + 1) },
                            enabled = enabled,
                            modifier = Modifier.width(108.dp).semantics {
                                contentDescription = "Row ${row + 1}, column ${column + 1}: $cell"
                            },
                        ) {
                            Text(cell.ifEmpty { "Empty" }, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        }
                    }
                }
            }
        }
    }
}
