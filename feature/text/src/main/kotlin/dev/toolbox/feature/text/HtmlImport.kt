package dev.toolbox.feature.text

import org.commonmark.node.*
import org.jsoup.nodes.Element
import org.jsoup.nodes.Node as HtmlNode
import org.jsoup.nodes.TextNode
import org.jsoup.parser.Parser

private val htmlSpaces = Regex("[\\t\\n\\u000C\\r ]+")
private val omittedTags = setOf("script", "style", "noscript", "template", "iframe", "object", "embed",
    "canvas", "audio", "video", "source", "track", "head", "svg", "math", "input", "button", "textarea", "select")

internal fun importHtml(source: String): Document {
    val body = Parser.htmlParser().setMaxDepth(128).parseInput(source, "").body()
    return Document().also { appendBlocks(body, it, 0) }
}

private fun omitted(element: Element) = element.normalName() in omittedTags || element.hasAttr("hidden")

private fun appendBlocks(container: Element, parent: Node, depth: Int) {
    require(depth <= 64) { "HTML conversion supports up to 64 levels of nesting." }
    var paragraph: Paragraph? = null
    fun finishParagraph() {
        paragraph?.let {
            trimTrailingSpace(it)
            if (it.firstChild != null) parent.appendChild(it)
        }
        paragraph = null
    }
    for (child in container.childNodes()) {
        if (child is Element && omitted(child)) continue
        if (child is Element && child.tag().isBlock) {
            finishParagraph()
            when (child.normalName()) {
                "h1", "h2", "h3", "h4", "h5", "h6" -> {
                    val heading = Heading().apply { level = child.normalName().last().digitToInt() }
                    child.childNodes().forEach { appendInline(it, heading, depth + 1) }
                    trimTrailingSpace(heading)
                    parent.appendChild(heading)
                }
                "ul", "ol" -> {
                    val list: ListBlock = if (child.normalName() == "ul") BulletList().apply { marker = "-" }
                    else OrderedList().apply {
                        markerStartNumber = child.attr("start").toIntOrNull()?.coerceIn(0, 999_999_999) ?: 1
                        markerDelimiter = "."
                    }
                    list.isTight = true
                    child.children().filter { it.normalName() == "li" && !omitted(it) }.forEach {
                        val item = ListItem()
                        appendBlocks(it, item, depth + 1)
                        list.appendChild(item)
                    }
                    if (list.firstChild != null) parent.appendChild(list)
                }
                "blockquote" -> parent.appendChild(BlockQuote().also { appendBlocks(child, it, depth + 1) })
                "hr" -> parent.appendChild(ThematicBreak())
                "pre" -> {
                    val content = child.wholeText().replace("\r\n", "\n").replace('\r', '\n')
                    parent.appendChild(FencedCodeBlock().apply { literal = content.removeSuffix("\n") + "\n" })
                }
                "tr" -> {
                    val row = Paragraph()
                    val cells = child.children().filter { it.normalName() in setOf("th", "td") && !omitted(it) }
                    for ((index, cell) in cells.withIndex()) {
                        if (index > 0) row.appendChild(Text(" | "))
                        cell.childNodes().forEach { appendInline(it, row, depth + 1) }
                    }
                    if (row.firstChild != null) parent.appendChild(row)
                }
                else -> appendBlocks(child, parent, depth + 1)
            }
        } else {
            val current = paragraph ?: Paragraph().also { paragraph = it }
            appendInline(child, current, depth + 1)
        }
    }
    finishParagraph()
}

private fun appendInline(source: HtmlNode, parent: Node, depth: Int) {
    require(depth <= 64) { "HTML conversion supports up to 64 levels of nesting." }
    if (source is TextNode) {
        appendText(parent, source.wholeText.replace(htmlSpaces, " "))
        return
    }
    if (source !is Element || omitted(source)) return
    val decorated: Node? = when (source.normalName()) {
        "br" -> {
            trimTrailingSpace(parent)
            parent.appendChild(HardLineBreak())
            return
        }
        "img" -> {
            appendText(parent, source.attr("alt").replace(htmlSpaces, " "))
            return
        }
        "code", "kbd", "samp" -> {
            parent.appendChild(Code(source.wholeText().replace(htmlSpaces, " ")))
            return
        }
        "b", "strong" -> StrongEmphasis()
        "i", "em" -> Emphasis()
        "a" -> source.attr("href").takeIf(::safeLink)?.let { Link(it, source.attr("title").ifBlank { null }) }
        else -> null
    }
    val target = decorated ?: parent
    source.childNodes().forEach { appendInline(it, target, depth + 1) }
    if (decorated == null) return
    val first = decorated.firstChild as? Text
    if (first != null && first.literal.startsWith(' ')) {
        appendText(parent, " ")
        first.literal = first.literal.trimStart(' ')
        if (first.literal.isEmpty()) first.unlink()
    }
    val trailing = trimTrailingSpace(decorated)
    if (decorated.firstChild != null) parent.appendChild(decorated)
    if (trailing) appendText(parent, " ")
}

private fun appendText(parent: Node, text: String) {
    val previous = parent.lastChild
    val trim = (previous == null && parent is Block) || previous is HardLineBreak ||
        (previous is Text && previous.literal.endsWith(' '))
    val value = if (trim) text.trimStart(' ') else text
    if (value.isNotEmpty()) parent.appendChild(Text(value))
}

private fun trimTrailingSpace(parent: Node): Boolean {
    val last = parent.lastChild as? Text ?: return false
    if (!last.literal.endsWith(' ')) return false
    last.literal = last.literal.trimEnd(' ')
    if (last.literal.isEmpty()) last.unlink()
    return true
}
