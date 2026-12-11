package dev.toolbox.feature.text

import org.commonmark.node.*

enum class MarkdownStyle { HEADING, BOLD, ITALIC, CODE, LINK }
data class MarkdownSpan(val style: MarkdownStyle, val start: Int, val end: Int, val level: Int = 0)
data class MarkdownPage(val text: String, val spans: List<MarkdownSpan>, val truncated: Boolean)

internal fun renderPreview(document: Node, partial: Boolean, maxChars: Int = 8192): MarkdownPage {
    val writer = PreviewWriter(maxChars)
    writer.blocks(document, 0)
    return MarkdownPage(writer.text.toString(), writer.spans, partial || writer.truncated)
}

/** Visual content only. Link destinations, image sources and raw HTML are never interpreted by the UI. */
private class PreviewWriter(private val maxChars: Int) {
    val text = StringBuilder()
    val spans = mutableListOf<MarkdownSpan>()
    var truncated = false

    fun blocks(parent: Node, indent: Int) {
        var child = parent.firstChild
        while (child != null && !truncated) {
            if (child.previous != null) append(if (parent is ListItem) "\n" else "\n\n")
            when (child) {
                is Heading -> withStyle(MarkdownStyle.HEADING, child.level) { inlines(child) }
                is FencedCodeBlock -> withStyle(MarkdownStyle.CODE) { append(child.literal.removeSuffix("\n")) }
                is IndentedCodeBlock -> withStyle(MarkdownStyle.CODE) { append(child.literal.removeSuffix("\n")) }
                is HtmlBlock -> append(child.literal.removeSuffix("\n"))
                is BlockQuote -> {
                    append("│ ")
                    blocks(child, indent)
                }
                is ListBlock -> writeList(child, indent)
                is ThematicBreak -> append("────")
                else -> inlines(child)
            }
            child = child.next
        }
    }

    private fun writeList(list: ListBlock, indent: Int) {
        var item = list.firstChild
        var number = (list as? OrderedList)?.markerStartNumber ?: 1
        while (item != null && !truncated) {
            if (item.previous != null) append(if (list.isTight) "\n" else "\n\n")
            append("  ".repeat(indent))
            append(if (list is OrderedList) "${number++}. " else "• ")
            blocks(item, indent + 1)
            item = item.next
        }
    }

    private fun inlines(parent: Node) {
        var child = parent.firstChild
        while (child != null && !truncated) {
            when (child) {
                is Text -> append(child.literal)
                is Code -> withStyle(MarkdownStyle.CODE) { append(child.literal) }
                is HtmlInline -> append(child.literal)
                is HardLineBreak -> append("\n")
                is SoftLineBreak -> append(" ")
                is StrongEmphasis -> withStyle(MarkdownStyle.BOLD) { inlines(child) }
                is Emphasis -> withStyle(MarkdownStyle.ITALIC) { inlines(child) }
                is Link -> withStyle(MarkdownStyle.LINK) { inlines(child) }
                else -> inlines(child)
            }
            child = child.next
        }
    }

    private inline fun withStyle(style: MarkdownStyle, level: Int = 0, body: () -> Unit) {
        val start = text.length
        body()
        if (start < text.length) spans.add(MarkdownSpan(style, start, text.length, level))
    }

    private fun append(value: String) {
        var count = minOf(value.length, maxChars - text.length)
        if (count < value.length) {
            if (count > 0 && value[count - 1].isHighSurrogate()) count--
            truncated = true
        }
        text.append(value, 0, count)
    }
}
