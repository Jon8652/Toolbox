package dev.toolbox.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.size
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.withTransform
import androidx.compose.ui.unit.dp

private val Light = lightColorScheme(
    primary = Color(0xFF37593B), onPrimary = Color.White,
    primaryContainer = Color(0xFFDDF0BF), onPrimaryContainer = Color(0xFF20351C),
    secondaryContainer = Color(0xFFE6E8DF), onSecondaryContainer = Color(0xFF263026),
    tertiaryContainer = Color(0xFFF2DCC9), onTertiaryContainer = Color(0xFF4A3325),
    background = Color(0xFFF7F8F2), surface = Color(0xFFF7F8F2),
    onBackground = Color(0xFF1D261F), onSurface = Color(0xFF1D261F),
    surfaceContainer = Color(0xFFEFF1E9), onSurfaceVariant = Color(0xFF4D584F),
    outlineVariant = Color(0xFFCED5CA),
)

private val Dark = darkColorScheme(
    primary = Color(0xFFB2D6A7), onPrimary = Color(0xFF203820),
    primaryContainer = Color(0xFF334C30), onPrimaryContainer = Color(0xFFDDF0BF),
    secondaryContainer = Color(0xFF384336), onSecondaryContainer = Color(0xFFE2E9DD),
    tertiaryContainer = Color(0xFF594234), onTertiaryContainer = Color(0xFFF9E4D5),
    background = Color(0xFF151B16), surface = Color(0xFF151B16),
    onBackground = Color(0xFFE2E7DF), onSurface = Color(0xFFE2E7DF),
    surfaceContainer = Color(0xFF202821), onSurfaceVariant = Color(0xFFBEC8BB),
    outlineVariant = Color(0xFF424C42),
)

@Composable
fun ToolboxTheme(dark: Boolean = isSystemInDarkTheme(), content: @Composable () -> Unit) {
    MaterialTheme(colorScheme = if (dark) Dark else Light, content = content)
}

internal enum class Symbol { BOX, PAPERS, PICTURE, GRID, HISTORY, SETTINGS, RIGHT, BACK, UP, DOWN, REMOVE }

@Composable
internal fun Mark(type: Symbol, modifier: Modifier = Modifier, color: Color = MaterialTheme.colorScheme.onSurface) {
    Canvas(modifier.size(24.dp)) {
        val pen = Stroke(width = 1.7f, cap = StrokeCap.Round)
        fun path(vararg points: Pair<Float, Float>): Path = Path().apply {
            moveTo(points.first().first, points.first().second)
            for (point in points.drop(1)) lineTo(point.first, point.second)
        }
        withTransform({ scale(size.width / 24f, size.height / 24f, Offset.Zero) }) {
            when (type) {
                Symbol.BOX -> {
                    drawRoundRect(color, Offset(2f, 7f), Size(20f, 14f), CornerRadius(2f), style = pen)
                    drawPath(path(8f to 7f, 8f to 4f, 16f to 4f, 16f to 7f), color, style = pen)
                    drawLine(color, Offset(2f, 12f), Offset(22f, 12f), 1.7f)
                    drawLine(color, Offset(12f, 11f), Offset(12f, 14f), 2.2f, cap = StrokeCap.Round)
                }
                Symbol.PAPERS -> {
                    drawRoundRect(color, Offset(8f, 2f), Size(13f, 16f), CornerRadius(1.5f), style = pen)
                    drawPath(path(4f to 6f, 4f to 22f, 17f to 22f), color, style = pen)
                    drawLine(color, Offset(11f, 7f), Offset(18f, 7f), 1.5f)
                    drawLine(color, Offset(11f, 11f), Offset(16f, 11f), 1.5f)
                }
                Symbol.PICTURE -> {
                    drawRoundRect(color, Offset(2f, 3f), Size(20f, 18f), CornerRadius(2f), style = pen)
                    drawCircle(color, 1.7f, Offset(8f, 8.5f))
                    drawPath(path(3f to 17f, 8.5f to 12f, 12f to 15f, 16f to 10f, 21f to 16f), color, style = pen)
                }
                Symbol.GRID -> for (x in listOf(3f, 13f)) for (y in listOf(3f, 13f)) {
                    drawRoundRect(color, Offset(x, y), Size(8f, 8f), CornerRadius(1.5f), style = pen)
                }
                Symbol.HISTORY -> {
                    drawCircle(color, 9f, Offset(12f, 12f), style = pen)
                    drawPath(path(12f to 6.5f, 12f to 12f, 16f to 14f), color, style = pen)
                }
                Symbol.SETTINGS -> {
                    drawLine(color, Offset(3f, 7f), Offset(6f, 7f), 1.7f)
                    drawCircle(color, 3f, Offset(9f, 7f), style = pen)
                    drawLine(color, Offset(12f, 7f), Offset(21f, 7f), 1.7f)
                    drawLine(color, Offset(3f, 17f), Offset(12f, 17f), 1.7f)
                    drawCircle(color, 3f, Offset(15f, 17f), style = pen)
                    drawLine(color, Offset(18f, 17f), Offset(21f, 17f), 1.7f)
                }
                Symbol.RIGHT -> drawPath(path(9f to 5f, 16f to 12f, 9f to 19f), color, style = pen)
                Symbol.BACK -> drawPath(path(15f to 5f, 8f to 12f, 15f to 19f), color, style = pen)
                Symbol.UP -> drawPath(path(5f to 15f, 12f to 8f, 19f to 15f), color, style = pen)
                Symbol.DOWN -> drawPath(path(5f to 9f, 12f to 16f, 19f to 9f), color, style = pen)
                Symbol.REMOVE -> {
                    drawLine(color, Offset(6f, 6f), Offset(18f, 18f), 1.7f, StrokeCap.Round)
                    drawLine(color, Offset(6f, 18f), Offset(18f, 6f), 1.7f, StrokeCap.Round)
                }
            }
        }
    }
}
