package dev.toolbox.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.isTraversalGroup
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.traversalIndex
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import dev.toolbox.core.catalog.ToolCatalog
import dev.toolbox.core.catalog.ToolEntry

private val gutter = 6.dp

internal fun pinColumns(count: Int, width: Dp, fontScale: Float): Int {
    if (count == 0) return 0
    val minimumWidth = when {
        count <= 2 -> 132.dp
        count <= 5 -> 120.dp
        else -> 100.dp
    } * fontScale.coerceAtLeast(1f)
    return ((width + gutter) / (minimumWidth + gutter)).toInt().coerceIn(1, minOf(count, 5))
}

private fun leadColumns(count: Int, columns: Int): Int {
    // A large board uses compact regular rows. A two-row feature fits one tall pin
    // and two rows of neighbours, leaving either a complete board or a usable tail.
    if (count > 16) return 0
    for (candidate in columns downTo 2) {
        val tail = count - (2 * candidate - 1)
        if (tail >= 0 && tail != 1 && (columns > 2 || tail % 2 == 0)) return candidate
    }
    return 0
}

/** Compose one band at a time so a long collection of pins remains a regular scrolling list. */
internal fun LazyListScope.pinnedTools(tools: List<ToolEntry>, width: Dp, fontScale: Float, open: (String) -> Unit) {
    if (tools.isEmpty()) return
    val columns = pinColumns(tools.size, width, fontScale)
    val featured = leadColumns(tools.size, columns)
    val compact = tools.size > 5
    var start = 0
    if (featured > 0) {
        item(key = "pinned-${tools[0].kind}") {
            val cellWidth = (width - gutter * (featured - 1)) / featured
            Row(Modifier.fillMaxWidth().height(IntrinsicSize.Min).semantics { isTraversalGroup = true },
                horizontalArrangement = Arrangement.spacedBy(gutter)) {
                PinTile(tools[0], first = true, compact = false, modifier = Modifier.width(cellWidth).fillMaxHeight(), open = open)
                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(gutter)) {
                    repeat(2) { row ->
                        Row(Modifier.fillMaxWidth().height(IntrinsicSize.Min), horizontalArrangement = Arrangement.spacedBy(gutter)) {
                            for (column in 0 until featured - 1) {
                                val index = 1 + row * (featured - 1) + column
                                PinTile(tools[index], first = false, compact = true,
                                    modifier = Modifier.weight(1f).fillMaxHeight().semantics { traversalIndex = index.toFloat() },
                                    open = open)
                            }
                        }
                    }
                }
            }
        }
        start = 2 * featured - 1
    }
    // Distribute the short row across the board. For example, five pins in three columns
    // use rows of two and three, giving the earliest pins a little more room.
    val remaining = tools.size - start
    if (remaining == 0) return
    val bands = (remaining + columns - 1) / columns
    val smaller = remaining / bands
    val largerBands = remaining % bands
    for (band in 0 until bands) {
        val cells = smaller + if (band >= bands - largerBands) 1 else 0
        val firstIndex = start
        start += cells
        item(key = "pinned-${tools[firstIndex].kind}") {
            Row(Modifier.fillMaxWidth().height(IntrinsicSize.Min), horizontalArrangement = Arrangement.spacedBy(gutter)) {
                for (index in firstIndex until firstIndex + cells) {
                    PinTile(tools[index], first = index == 0, compact = compact, modifier = Modifier.weight(1f).fillMaxHeight(),
                        open = open, spacious = tools.size <= 2)
                }
            }
        }
    }
}

@Composable
private fun PinTile(tool: ToolEntry, first: Boolean, compact: Boolean, modifier: Modifier, open: (String) -> Unit,
    spacious: Boolean = false) {
    val kind = requireNotNull(tool.kind)
    val group = ToolCatalog.primaryGroup(kind).id
    val scheme = MaterialTheme.colorScheme
    val (background, foreground) = if (first) scheme.primary to scheme.onPrimary else when (group) {
        "image", "video", "audio", "media" -> scheme.tertiaryContainer to scheme.onTertiaryContainer
        "pdf", "text", "convert" -> scheme.primaryContainer to scheme.onPrimaryContainer
        else -> scheme.secondaryContainer to scheme.onSecondaryContainer
    }
    val minHeight = when {
        spacious -> 96.dp
        compact -> 56.dp
        else -> 76.dp
    }
    Surface(onClick = { open(kind) }, modifier = modifier, shape = RoundedCornerShape(if (compact) 10.dp else 14.dp),
        color = background, contentColor = foreground) {
        Column(Modifier.heightIn(min = minHeight).padding(horizontal = if (compact) 10.dp else 14.dp, vertical = 10.dp),
            verticalArrangement = if (compact) Arrangement.Center else Arrangement.SpaceBetween) {
            if (!compact) {
                val icon = when (group) {
                    "pdf" -> Symbol.PAPERS
                    "image" -> Symbol.PICTURE
                    else -> Symbol.GRID
                }
                Mark(icon, Modifier.size(if (spacious) 24.dp else 20.dp), foreground)
            }
            Text(tool.pinTitle, style = when {
                spacious -> MaterialTheme.typography.titleMedium
                compact -> MaterialTheme.typography.labelLarge
                else -> MaterialTheme.typography.titleSmall
            }, fontWeight = FontWeight.SemiBold)
        }
    }
}
