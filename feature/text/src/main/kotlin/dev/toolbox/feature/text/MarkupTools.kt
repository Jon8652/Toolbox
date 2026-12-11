package dev.toolbox.feature.text

import dev.toolbox.core.processing.TEXT_INPUT_LIMIT
import dev.toolbox.core.processing.TEXT_OUTPUT_LIMIT
import java.net.URI
import java.util.Locale
import org.commonmark.node.Code
import org.commonmark.node.Image
import org.commonmark.node.Link
import org.commonmark.node.Node
import org.commonmark.parser.Parser
import org.commonmark.renderer.Renderer
import org.commonmark.renderer.NodeRenderer
import org.commonmark.renderer.html.HtmlRenderer
import org.commonmark.renderer.markdown.MarkdownRenderer
import org.commonmark.renderer.text.LineBreakRendering
import org.commonmark.renderer.text.TextContentRenderer

object MarkupTools {
    private val parser = Parser.builder().maxOpenBlockParsers(48).maxInlineNesting(48).build()
    private val htmlRenderer = HtmlRenderer.builder().escapeHtml(true).sanitizeUrls(true).build()
    private val plainRenderer = TextContentRenderer.builder()
        .lineBreakRendering(LineBreakRendering.SEPARATE_BLOCKS)
        .nodeRendererFactory { context ->
            object : NodeRenderer {
                override fun getNodeTypes(): Set<Class<out Node>> = setOf(Code::class.java)
                override fun render(node: Node) = context.writer.write((node as Code).literal)
            }
        }.build()
    private val markdownRenderer = MarkdownRenderer.builder().build()

    fun markdown(source: String, mode: String): String {
        require(source.length <= TEXT_INPUT_LIMIT) { "Markdown input exceeds the editor limit." }
        val document = parseMarkdown(source)
        return when (mode) {
            "HTML" -> render(htmlRenderer, document)
            "Plain text" -> render(plainRenderer, document)
            else -> throw IllegalArgumentException("Choose HTML or Plain text.")
        }
    }

    /** Full local print representation with the same styling and inert resource handling as preview. */
    fun printable(source: String, html: Boolean): MarkdownPage {
        require(source.length <= TEXT_INPUT_LIMIT) { "Markup is limited to 131,072 characters per document or chapter." }
        return renderPreview(if (html) importHtml(source) else parseMarkdown(source), false, TEXT_OUTPUT_LIMIT).also {
            require(!it.truncated && it.text.isNotBlank()) { "The markup has no printable text or exceeds its output limit." }
        }
    }

    fun preview(source: String): MarkdownPage {
        require(source.length <= TEXT_INPUT_LIMIT) { "Markdown input exceeds the editor limit." }
        var end = minOf(source.length, 4096)
        if (end < source.length && source[end - 1].isHighSurrogate()) end--
        return renderPreview(parseMarkdown(source.substring(0, end)), end != source.length)
    }

    private fun parseMarkdown(source: String): Node = parser.parse(source).also {
        makeLinksInertOrSafe(it, 0)
    }

    fun html(source: String, mode: String): String {
        require(source.length <= TEXT_INPUT_LIMIT) { "HTML input exceeds the editor limit." }
        val document = importHtml(source)
        return when (mode) {
            "Markdown" -> render(markdownRenderer, document)
            "Plain text" -> render(plainRenderer, document)
            else -> throw IllegalArgumentException("Choose Markdown or Plain text.")
        }
    }

    /** Remote image references become their alternative text. Keep ordinary link labels and drop unsafe targets. */
    private fun makeLinksInertOrSafe(parent: Node, depth: Int) {
        require(depth <= 96) { "The markup nesting exceeds 96 levels." }
        var node = parent.firstChild
        while (node != null) {
            val next = node.next
            makeLinksInertOrSafe(node, depth + 1)
            if (node is Image || node is Link && !safeLink(node.destination)) {
                while (node.firstChild != null) node.insertBefore(node.firstChild)
                node.unlink()
            }
            node = next
        }
    }

    private fun render(renderer: Renderer, document: Node): String {
        val output = LimitedMarkupOutput()
        renderer.render(document, output)
        return output.toString()
    }
}

internal fun safeLink(raw: String): Boolean {
    if (raw.isBlank() || raw.any { it.code < 32 || it == '\\' } || raw.startsWith("//")) return false
    val uri = try { URI(raw) } catch (_: java.net.URISyntaxException) { return false }
    return uri.scheme?.lowercase(Locale.ROOT) in setOf(null, "https", "http", "mailto")
}

/** Reference-style links can repeat a long destination many times. Enforce the bound during rendering. */
private class LimitedMarkupOutput : Appendable {
    private val buffer = StringBuilder()
    override fun append(csq: CharSequence?): Appendable {
        val sequence = csq ?: "null"
        return append(sequence, 0, sequence.length)
    }
    override fun append(csq: CharSequence?, start: Int, end: Int): Appendable {
        require(end - start <= TEXT_OUTPUT_LIMIT - buffer.length) { "The rendered markup exceeds the output limit." }
        buffer.append(csq ?: "null", start, end)
        return this
    }
    override fun append(c: Char): Appendable {
        require(buffer.length < TEXT_OUTPUT_LIMIT) { "The rendered markup exceeds the output limit." }
        buffer.append(c)
        return this
    }
    override fun toString(): String = buffer.toString()
}
