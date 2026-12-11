package dev.toolbox.feature.text

import org.w3c.dom.Document
import org.w3c.dom.Element
import org.w3c.dom.Node
import org.xml.sax.InputSource
import org.xml.sax.SAXParseException
import org.xml.sax.helpers.DefaultHandler
import java.io.StringReader
import javax.xml.parsers.DocumentBuilderFactory

/** Limit the tree before asking Android's DOM implementation to allocate its nodes. */
fun readLocalXml(source: String, maxElements: Int): Document {
    var pos = 0
    var elements = 0
    var depth = 0
    while (true) {
        val start = source.indexOf('<', pos)
        if (start < 0) break
        val terminator = when {
            source.startsWith("<!--", start) -> "-->"
            source.startsWith("<![CDATA[", start) -> "]]>"
            source.startsWith("<?", start) -> "?>"
            else -> null
        }
        if (terminator != null) {
            val end = source.indexOf(terminator, start + 2)
            require(end >= 0) { "Unterminated XML comment, CDATA or processing instruction." }
            pos = end + terminator.length
            continue
        }
        require(!source.startsWith("<!", start)) { "DTD and entity declarations are unsupported." }
        val closing = source.startsWith("</", start)
        if (!closing) {
            require(++elements <= maxElements && ++depth <= 64) { "XML exceeds the element or nesting limit." }
        }
        var quote = '\u0000'
        var attributes = 0
        var end = start + 1
        while (end < source.length) {
            val ch = source[end]
            if (quote != '\u0000') {
                if (ch == quote) quote = '\u0000'
            } else if (ch == '"' || ch == '\'') quote = ch
            else if (ch == '>') break
            else if (ch == '=') require(++attributes <= 128) { "An XML element exceeds 128 attributes." }
            else require(ch != '<') { "Unexpected opening bracket in an XML tag." }
            end++
        }
        require(end < source.length) { "Unterminated XML tag." }
        if (closing || source[end - 1] == '/') depth--
        require(depth >= 0) { "Unexpected closing XML tag." }
        pos = end + 1
    }
    val builder = DocumentBuilderFactory.newInstance().apply { isNamespaceAware = true }.newDocumentBuilder()
    builder.setEntityResolver { _, _ -> throw IllegalArgumentException("External XML resources are unsupported.") }
    builder.setErrorHandler(object : DefaultHandler() {
        override fun error(e: SAXParseException): Nothing = throw e
        override fun fatalError(e: SAXParseException): Nothing = throw e
    })
    return try {
        builder.parse(InputSource(StringReader(source)))
    } catch (e: SAXParseException) {
        throw IllegalArgumentException("Invalid XML at line ${e.lineNumber}, column ${e.columnNumber}.", e)
    }
}

internal fun xmlEscape(text: String, attribute: Boolean = false): String = buildString {
    for (ch in text) append(when (ch) {
        '&' -> "&amp;"
        '<' -> "&lt;"
        '>' -> "&gt;"
        '"' -> if (attribute) "&quot;" else ch.toString()
        '\n' -> if (attribute) "&#10;" else ch.toString()
        '\t' -> if (attribute) "&#9;" else ch.toString()
        '\r' -> "&#13;"
        else -> ch.toString()
    })
}

internal fun Node.children(): Sequence<Node> = sequence {
    var child = firstChild
    while (child != null) {
        yield(child)
        child = child.nextSibling
    }
}

internal fun Element.elements(ns: String, name: String) =
    children().filterIsInstance<Element>().filter { it.namespaceURI == ns && it.localName == name }

internal fun formatXml(document: Document) = buildString {
    fun write(node: Node, level: Int, inheritedSpace: Boolean) {
        when (node.nodeType) {
            Node.ELEMENT_NODE -> {
                val element = node as Element
                append('<').append(element.tagName)
                for (i in 0 until element.attributes.length) {
                    val attr = element.attributes.item(i)
                    append(' ').append(attr.nodeName).append("=\"").append(xmlEscape(attr.nodeValue, true)).append('"')
                }
                if (!element.hasChildNodes()) { append("/>"); return }
                append('>')
                val preserve = when (element.getAttributeNS("http://www.w3.org/XML/1998/namespace", "space")) {
                    "preserve" -> true
                    "default" -> false
                    else -> inheritedSpace
                }
                val indent = !preserve && element.children().any { it.nodeType == Node.ELEMENT_NODE } &&
                    element.children().none { it.nodeType == Node.CDATA_SECTION_NODE ||
                        it.nodeType == Node.TEXT_NODE && it.nodeValue.any { c -> c !in " \t\r\n" } }
                for (child in element.children()) {
                    if (indent && child.nodeType == Node.TEXT_NODE) continue
                    if (indent) append('\n').append("  ".repeat(level + 1))
                    write(child, level + 1, preserve)
                }
                if (indent) append('\n').append("  ".repeat(level))
                append("</").append(element.tagName).append('>')
            }
            Node.TEXT_NODE -> append(xmlEscape(node.nodeValue))
            Node.CDATA_SECTION_NODE -> append("<![CDATA[").append(node.nodeValue).append("]]>")
            Node.COMMENT_NODE -> append("<!--").append(node.nodeValue).append("-->")
            Node.PROCESSING_INSTRUCTION_NODE -> {
                append("<?").append(node.nodeName)
                if (node.nodeValue.isNotEmpty()) append(' ').append(node.nodeValue)
                append("?>")
            }
        }
        require(length <= dev.toolbox.core.processing.TEXT_OUTPUT_LIMIT) { "Formatted XML exceeds the output limit." }
    }
    for (node in document.children()) {
        if (isNotEmpty()) append('\n')
        write(node, 0, false)
    }
}
