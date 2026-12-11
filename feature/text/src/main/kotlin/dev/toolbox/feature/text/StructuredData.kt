package dev.toolbox.feature.text

import com.google.gson.Strictness
import com.google.gson.stream.JsonReader
import com.google.gson.stream.JsonToken
import com.google.gson.stream.JsonWriter
import dev.toolbox.core.processing.TEXT_INPUT_LIMIT
import dev.toolbox.core.processing.TEXT_OUTPUT_LIMIT
import org.snakeyaml.engine.v2.api.Dump
import org.snakeyaml.engine.v2.api.DumpSettings
import org.snakeyaml.engine.v2.api.LoadSettings
import org.snakeyaml.engine.v2.api.StreamDataWriter
import org.snakeyaml.engine.v2.api.lowlevel.Compose
import org.snakeyaml.engine.v2.api.lowlevel.Parse
import org.snakeyaml.engine.v2.common.FlowStyle
import org.snakeyaml.engine.v2.events.AliasEvent
import org.snakeyaml.engine.v2.events.CollectionEndEvent
import org.snakeyaml.engine.v2.events.CollectionStartEvent
import org.snakeyaml.engine.v2.events.NodeEvent
import org.snakeyaml.engine.v2.exceptions.YamlEngineException
import org.snakeyaml.engine.v2.nodes.MappingNode
import org.snakeyaml.engine.v2.nodes.Node
import org.snakeyaml.engine.v2.nodes.ScalarNode
import org.snakeyaml.engine.v2.nodes.SequenceNode
import org.snakeyaml.engine.v2.nodes.Tag
import java.io.IOException
import java.io.StringReader
import java.io.StringWriter

object StructuredData {
    fun process(source: String, mode: String): String {
        require(source.length <= TEXT_INPUT_LIMIT) { "Structured input exceeds the editor limit." }
        return when (mode) {
            "Format JSON" -> processJson(source, true)
            "Validate JSON" -> processJson(source, false)
            "Format XML" -> formatXml(readLocalXml(source, 16_384))
            "Validate XML" -> { readLocalXml(source, 16_384); "Valid XML." }
            "Format YAML" -> processYaml(source, true)
            "Validate YAML" -> processYaml(source, false)
            else -> throw IllegalArgumentException("Choose a structured data operation.")
        }
    }
}

internal fun processJson(source: String, format: Boolean): String {
    val buffer = StringWriter()
    val writer = if (format) JsonWriter(buffer).apply { setIndent("  ") } else null
    val reader = JsonReader(StringReader(source)).apply { strictness = Strictness.STRICT }
    var nodes = 0
    fun readValue(depth: Int) {
        require(depth <= 64 && ++nodes <= 16_384) { "JSON exceeds the nesting or value limit." }
        when (reader.peek()) {
            JsonToken.BEGIN_OBJECT -> {
                reader.beginObject()
                writer?.beginObject()
                val names = HashSet<String>()
                while (reader.hasNext()) {
                    val name = reader.nextName()
                    require(names.add(name)) { "Duplicate JSON object key." }
                    writer?.name(name)
                    readValue(depth + 1)
                }
                reader.endObject()
                writer?.endObject()
            }
            JsonToken.BEGIN_ARRAY -> {
                reader.beginArray()
                writer?.beginArray()
                while (reader.hasNext()) readValue(depth + 1)
                reader.endArray()
                writer?.endArray()
            }
            JsonToken.STRING -> reader.nextString().also { writer?.value(it) }
            JsonToken.NUMBER -> reader.nextString().also { writer?.jsonValue(it) }
            JsonToken.BOOLEAN -> reader.nextBoolean().also { writer?.value(it) }
            JsonToken.NULL -> { reader.nextNull(); writer?.nullValue() }
            else -> throw IllegalArgumentException("Expected a JSON value.")
        }
        require(buffer.buffer.length <= TEXT_OUTPUT_LIMIT) { "Formatted JSON exceeds the output limit." }
    }
    try {
        readValue(0)
        require(reader.peek() == JsonToken.END_DOCUMENT) { "Expected one JSON value." }
    } catch (e: IOException) {
        throw IllegalArgumentException("Invalid JSON. ${e.localizedMessage.orEmpty().take(130)}", e)
    }
    return if (format) buffer.toString() else "Valid JSON."
}

private fun processYaml(source: String, format: Boolean): String {
    val root = readYamlDocument(source)
    return if (format) writeYaml(root) else "Valid YAML."
}

internal fun readYamlDocument(source: String): Node {
    val settings = LoadSettings.builder().setCodePointLimit(TEXT_INPUT_LIMIT)
        .setMaxAliasesForCollections(0).setAllowDuplicateKeys(false).setParseComments(true).build()
    try {
        var depth = 0
        var count = 0
        for (event in Parse(settings).parseString(source)) {
            if (event is NodeEvent) {
                require(++count <= 16_384) { "YAML exceeds 16,384 nodes." }
                require(!event.anchor.isPresent && event !is AliasEvent) { "YAML anchors and aliases are unsupported." }
            }
            if (event is CollectionStartEvent) require(++depth <= 64) { "YAML nesting exceeds 64 levels." }
            if (event is CollectionEndEvent) depth--
        }
        val root = Compose(settings).composeString(source).orElseThrow { IllegalArgumentException("Enter one YAML document.") }
        val scalars = setOf(Tag.STR, Tag.INT, Tag.FLOAT, Tag.BOOL, Tag.NULL)
        fun checkNode(node: Node) {
            when (node) {
                is MappingNode -> {
                    require(node.tag == Tag.MAP) { "Only standard YAML mappings are supported." }
                    node.flowStyle = FlowStyle.BLOCK
                    val seen = HashSet<String>()
                    node.value.forEach { pair ->
                        val key = pair.keyNode
                        require(key is ScalarNode && key.tag == Tag.STR) { "YAML mapping keys must be strings." }
                        require(seen.add(key.value)) { "Duplicate YAML mapping key." }
                        checkNode(pair.valueNode)
                    }
                }
                is SequenceNode -> {
                    require(node.tag == Tag.SEQ) { "Only standard YAML sequences are supported." }
                    node.flowStyle = FlowStyle.BLOCK
                    node.value.forEach(::checkNode)
                }
                is ScalarNode -> require(node.tag in scalars) { "Custom YAML tags are unsupported." }
                else -> throw IllegalArgumentException("Unsupported YAML node.")
            }
        }
        checkNode(root)
        return root
    } catch (e: YamlEngineException) {
        throw IllegalArgumentException("Invalid YAML. ${e.message.orEmpty().lineSequence().firstOrNull().orEmpty().take(120)}", e)
    }
}

internal fun writeYaml(root: Node): String {
    val buffer = StringBuilder()
    val writer = object : StreamDataWriter {
        override fun write(str: String) = write(str, 0, str.length)
        override fun write(str: String, offset: Int, length: Int) {
            require(buffer.length + length <= TEXT_OUTPUT_LIMIT) { "Formatted YAML exceeds the output limit." }
            buffer.append(str, offset, offset + length)
        }
    }
    val dump = DumpSettings.builder().setDumpComments(true).setIndent(2).build()
    Dump(dump).dumpNode(root, writer)
    return buffer.toString()
}
