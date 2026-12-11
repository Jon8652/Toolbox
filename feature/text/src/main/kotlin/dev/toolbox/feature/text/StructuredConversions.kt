package dev.toolbox.feature.text

import com.google.gson.JsonArray
import com.google.gson.JsonElement
import com.google.gson.JsonNull
import com.google.gson.JsonObject
import com.google.gson.JsonParser
import com.google.gson.JsonPrimitive
import dev.toolbox.core.processing.TEXT_INPUT_LIMIT
import dev.toolbox.core.processing.TEXT_OUTPUT_LIMIT
import org.snakeyaml.engine.v2.common.FlowStyle
import org.snakeyaml.engine.v2.common.ScalarStyle
import org.snakeyaml.engine.v2.nodes.MappingNode
import org.snakeyaml.engine.v2.nodes.Node
import org.snakeyaml.engine.v2.nodes.NodeTuple
import org.snakeyaml.engine.v2.nodes.ScalarNode
import org.snakeyaml.engine.v2.nodes.SequenceNode
import org.snakeyaml.engine.v2.nodes.Tag
import org.w3c.dom.Element
import javax.xml.XMLConstants

/** Local UTF-8 file conversions. CSV is a table of text cells. XML uses the W3C JSON vocabulary. */
object StructuredConversions {
    private val formats = setOf("csv", "json", "xml", "yaml")
    private const val namespace = "http://www.w3.org/2005/xpath-functions"
    private val decimal = Regex("""-?(?:0|[1-9][0-9]*)(?:\.[0-9]+)?(?:[eE][+-]?[0-9]+)?""")

    fun convert(source: String, from: String, to: String): String {
        require(from in formats && to in formats && from != to) { "Choose two different supported formats." }
        require(source.length <= TEXT_INPUT_LIMIT) { "Structured input exceeds 131,072 characters." }
        val text = source.removePrefix("\uFEFF")
        val value = when (from) {
            "json" -> {
                processJson(text, false)
                JsonParser.parseString(text)
            }
            "xml" -> {
                val root = readLocalXml(text, 16_384).documentElement
                if (root.namespaceURI == namespace) readXmlValue(root, keyed = false)
                else recordTable(root)
            }
            "yaml" -> readYamlValue(readYamlDocument(text))
            else -> JsonArray().apply {
                readDelimited(text, ',').forEach { row -> add(JsonArray().apply { row.forEach(::add) }) }
            }
        }
        val result = when (to) {
            "csv" -> TableData.convert(value.toString(), "JSON to CSV")
            "json" -> value.toString()
            "yaml" -> writeYaml(yamlNode(value))
            else -> buildString { writeXmlValue(value, null, root = true) }
        }
        require(result.length <= TEXT_OUTPUT_LIMIT) { "Converted data exceeds 524,288 characters." }
        require(Charsets.UTF_8.newEncoder().canEncode(result)) { "A data value contains an unpaired Unicode surrogate." }
        return result
    }

    private fun yamlString(text: String): ScalarNode {
        require(Charsets.UTF_8.newEncoder().canEncode(text)) { "A data value contains an unpaired Unicode surrogate." }
        return ScalarNode(Tag.STR, text, ScalarStyle.DOUBLE_QUOTED)
    }

    private fun yamlNode(value: JsonElement): Node = when {
        value.isJsonObject -> MappingNode(Tag.MAP, value.asJsonObject.entrySet().map { (key, child) ->
            NodeTuple(yamlString(key), yamlNode(child))
        }, FlowStyle.BLOCK)
        value.isJsonArray -> SequenceNode(Tag.SEQ, value.asJsonArray.map(::yamlNode), FlowStyle.BLOCK)
        value.isJsonNull -> ScalarNode(Tag.NULL, "null", ScalarStyle.PLAIN)
        value.asJsonPrimitive.isString -> yamlString(value.asString)
        value.asJsonPrimitive.isBoolean -> ScalarNode(Tag.BOOL, value.asString, ScalarStyle.PLAIN)
        else -> ScalarNode(if (value.asString.any { it in ".Ee" }) Tag.FLOAT else Tag.INT, value.asString, ScalarStyle.PLAIN)
    }

    private fun number(value: String): JsonElement {
        require(decimal.matches(value)) { "Use a finite number in JSON decimal notation." }
        val parsed = JsonParser.parseString(value)
        require(parsed.isJsonPrimitive && parsed.asJsonPrimitive.isNumber) { "Numeric token exceeds the parser limit." }
        return parsed
    }

    private fun readYamlValue(node: Node): JsonElement = when (node) {
        is MappingNode -> JsonObject().apply {
            node.value.forEach { pair -> add((pair.keyNode as ScalarNode).value, readYamlValue(pair.valueNode)) }
        }
        is SequenceNode -> JsonArray().apply { node.value.forEach { add(readYamlValue(it)) } }
        is ScalarNode -> when (node.tag) {
            Tag.STR -> JsonPrimitive(node.value)
            Tag.INT, Tag.FLOAT -> number(node.value)
            Tag.BOOL -> JsonPrimitive(requireNotNull(node.value.toBooleanStrictOrNull()) { "Use true or false for booleans." })
            Tag.NULL -> {
                require(node.value in setOf("", "null", "~")) { "Invalid YAML null value." }
                JsonNull.INSTANCE
            }
            else -> throw IllegalArgumentException("Unsupported YAML scalar.")
        }
        else -> throw IllegalArgumentException("Unsupported YAML node.")
    }

    /** A common XML table is a document of repeated records whose field elements contain text. */
    private fun recordTable(root: Element): JsonArray {
        fun plain(element: Element) {
            require(element.namespaceURI == null && !element.hasAttributes()) {
                "XML table elements must have unqualified names and omit attributes."
            }
        }
        fun checkContainer(element: Element) {
            plain(element)
            require(element.children().filterIsInstance<org.w3c.dom.Text>().all { it.data.all { c -> c in " \t\n\r" } }) {
                "XML tables require separate record and field elements."
            }
        }
        checkContainer(root)
        val records = root.children().filterIsInstance<Element>().toList()
        require(records.size < TABLE_ROWS && records.all { it.tagName == records.first().tagName }) {
            "Use up to 4,095 XML records with the same element name."
        }
        return JsonArray().apply {
            for (record in records) {
                checkContainer(record)
                val fields = record.children().filterIsInstance<Element>().toList()
                require(fields.size in 1..TABLE_COLUMNS) { "An XML record needs 1–256 fields." }
                add(JsonObject().apply {
                    for (field in fields) {
                        plain(field)
                        require(!has(field.tagName) && field.children().none { it is Element }) {
                            "Give each XML record unique field names and plain text values."
                        }
                        addProperty(field.tagName, field.textContent)
                    }
                })
            }
        }
    }

    private fun readXmlValue(element: Element, keyed: Boolean): JsonElement {
        require(element.namespaceURI == namespace) { "Use XML in the W3C JSON vocabulary ($namespace)." }
        require(element.hasAttribute("key") == keyed) { "Each map member must have a key. Other elements must omit it." }
        for (i in 0 until element.attributes.length) {
            val attribute = element.attributes.item(i)
            require(attribute.nodeName == "key" || attribute.namespaceURI == XMLConstants.XMLNS_ATTRIBUTE_NS_URI) {
                "Unsupported attribute in the XML data document."
            }
        }
        val children = element.children().filterIsInstance<Element>().toList()
        val container = element.localName == "array" || element.localName == "map"
        if (container) {
            require(element.children().filter { it is org.w3c.dom.Text }.all { it.nodeValue.all { c -> c in " \t\n\r" } }) {
                "Maps and arrays can contain only data elements and whitespace."
            }
        } else require(children.isEmpty()) { "Scalar values cannot contain nested elements." }
        return when (element.localName) {
            "map" -> JsonObject().apply {
                children.forEach { member ->
                    val key = member.getAttribute("key")
                    require(!has(key)) { "Duplicate XML map key." }
                    add(key, readXmlValue(member, keyed = true))
                }
            }
            "array" -> JsonArray().apply { children.forEach { add(readXmlValue(it, keyed = false)) } }
            "string" -> JsonPrimitive(element.textContent)
            "number" -> number(element.textContent.trim())
            "boolean" -> JsonPrimitive(requireNotNull(element.textContent.trim().toBooleanStrictOrNull()) { "Use true or false for booleans." })
            "null" -> {
                require(element.textContent.isBlank()) { "A null element must be empty." }
                JsonNull.INSTANCE
            }
            else -> throw IllegalArgumentException("Unsupported XML data type.")
        }
    }

    private fun StringBuilder.writeXmlValue(value: JsonElement, key: String?, root: Boolean = false) {
        val type = when {
            value.isJsonObject -> "map"
            value.isJsonArray -> "array"
            value.isJsonNull -> "null"
            value.asJsonPrimitive.isString -> "string"
            value.asJsonPrimitive.isBoolean -> "boolean"
            else -> "number"
        }
        append('<').append(type)
        if (root) append(" xmlns=\"").append(namespace).append('"')
        if (key != null) append(" key=\"").append(xmlText(key, attribute = true)).append('"')
        append('>')
        when {
            value.isJsonObject -> value.asJsonObject.entrySet().forEach { (k, v) -> writeXmlValue(v, k) }
            value.isJsonArray -> value.asJsonArray.forEach { writeXmlValue(it, null) }
            !value.isJsonNull -> append(xmlText(value.asString))
        }
        append("</").append(type).append('>')
        require(length <= TEXT_OUTPUT_LIMIT) { "Converted XML exceeds the output limit." }
    }
}

/** Check Unicode code points before UTF-8 encoding. XML 1.0 has no escape for forbidden controls. */
internal fun xmlText(value: String, attribute: Boolean = false): String {
    var index = 0
    while (index < value.length) {
        val cp = value.codePointAt(index)
        require(cp == 9 || cp == 10 || cp == 13 || cp in 32..0xD7FF || cp in 0xE000..0xFFFD || cp in 0x10000..0x10FFFF) {
            "Text contains a character that XML 1.0 cannot represent."
        }
        index += Character.charCount(cp)
    }
    return xmlEscape(value, attribute)
}
