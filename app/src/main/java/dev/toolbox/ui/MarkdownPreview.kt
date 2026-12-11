package dev.toolbox.ui

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.em
import dev.toolbox.feature.text.MarkdownPage
import dev.toolbox.feature.text.MarkdownStyle
import dev.toolbox.feature.text.MarkupTools
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext

@Composable
internal fun MarkdownPreview(source: String) {
    val preview by produceState<MarkdownPage?>(null, source) {
        if (source.isEmpty()) {
            value = null
            return@produceState
        }
        delay(120)
        value = withContext(Dispatchers.Default) {
            try {
                MarkupTools.preview(source)
            } catch (invalid: IllegalArgumentException) {
                MarkdownPage(invalid.message ?: "This preview could not be rendered.", emptyList(), false)
            }
        }
    }
    Column {
        SectionTitle("Live preview")
        preview?.let { page ->
            val content = remember(page) {
                buildAnnotatedString {
                    append(page.text)
                    for (span in page.spans) {
                        val style = when (span.style) {
                            MarkdownStyle.HEADING -> SpanStyle(
                                fontSize = (1.65f - .10f * (span.level - 1)).em,
                                fontWeight = FontWeight.Bold,
                            )
                            MarkdownStyle.BOLD -> SpanStyle(fontWeight = FontWeight.Bold)
                            MarkdownStyle.ITALIC -> SpanStyle(fontStyle = FontStyle.Italic)
                            MarkdownStyle.CODE -> SpanStyle(fontFamily = FontFamily.Monospace)
                            MarkdownStyle.LINK -> SpanStyle(textDecoration = TextDecoration.Underline)
                        }
                        addStyle(style, span.start, span.end)
                    }
                }
            }
            Surface(shape = MaterialTheme.shapes.medium, color = MaterialTheme.colorScheme.surfaceContainer) {
                SelectionContainer {
                    Text(content, Modifier.fillMaxWidth().padding(12.dp), style = MaterialTheme.typography.bodyMedium)
                }
            }
            if (page.truncated) Supporting("Showing a partial preview. Run the tool for the full result.")
        }
    }
}
