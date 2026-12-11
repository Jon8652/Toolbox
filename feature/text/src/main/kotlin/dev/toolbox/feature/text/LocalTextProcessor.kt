package dev.toolbox.feature.text

import dev.toolbox.core.processing.*
import java.io.ByteArrayOutputStream
import java.nio.ByteBuffer
import java.nio.charset.CharacterCodingException
import java.util.Base64
import java.util.Locale

private fun isLetterOrNumber(point: Int) =
    Character.isLetterOrDigit(point) ||
        Character.getType(point) == Character.LETTER_NUMBER.toInt() ||
        Character.getType(point) == Character.OTHER_NUMBER.toInt()

private fun isCombiningMark(point: Int) =
    when (Character.getType(point)) {
        Character.NON_SPACING_MARK.toInt(),
        Character.COMBINING_SPACING_MARK.toInt(),
        Character.ENCLOSING_MARK.toInt() -> true
        else -> false
    }

private fun wordRanges(text: String): Sequence<IntRange> = sequence {
    var index = 0
    while (index < text.length) {
        val start = index
        val first = text.codePointAt(index)
        index += Character.charCount(first)
        if (!isLetterOrNumber(first)) continue
        while (index < text.length) {
            val point = text.codePointAt(index)
            val next = index + Character.charCount(point)
            val internalApostrophe =
                (point == 39 || point == 0x2019) &&
                    next < text.length &&
                    isLetterOrNumber(text.codePointAt(next))
            if (!isLetterOrNumber(point) && !isCombiningMark(point) && !internalApostrophe) break
            index = next
        }
        yield(start until index)
    }
}

private fun titleCase(text: String) =
    buildString(text.length) {
        var offset = 0
        for (range in wordRanges(text)) {
            append(text, offset, range.first)
            val word = text.substring(range).lowercase(Locale.ROOT)
            val firstEnd = word.offsetByCodePoints(0, 1)
            append(word.substring(0, firstEnd).uppercase(Locale.ROOT))
            append(word, firstEnd, word.length)
            offset = range.last + 1
        }
        append(text, offset, text.length)
    }

private val numberPrefix = Regex("""^\d+[.)][ \t]+""")

private fun normalize(value: String) = value.replace("\r\n", "\n").replace('\r', '\n')

private fun lines(value: String): List<String> =
    if (value.isEmpty()) emptyList() else value.removeSuffix("\n").split('\n')

class LocalTextProcessor : TextProcessor {
    override fun transform(request: TextRequest): String {
        request.validate()
        val source = request.source
        val normalized = normalize(source)
        val rows = lines(normalized)
        fun join(result: List<String>) =
            result.joinToString("\n") +
                if (result.isNotEmpty() && normalized.endsWith('\n')) "\n" else ""
        val result =
            when (request.operation) {
                TextOperation.COUNT -> {
                    val paragraphs =
                        rows.indices.count {
                            rows[it].isNotBlank() && (it == 0 || rows[it - 1].isBlank())
                        }
                    "Words\t${wordRanges(source).count()}\nCharacters (code points)\t${source.codePointCount(0,source.length)}\nLines\t${rows.size}\nParagraphs\t$paragraphs\n"
                }
                TextOperation.DIFF -> {
                    val comparison = normalize(request.comparison)
                    diff(
                        rows,
                        lines(comparison),
                        normalized.endsWith('\n'),
                        comparison.endsWith('\n'),
                    )
                }
                TextOperation.CASE ->
                    when (request.mode) {
                        "Uppercase" -> source.uppercase(Locale.ROOT)
                        "Lowercase" -> source.lowercase(Locale.ROOT)
                        else -> titleCase(source)
                    }
                TextOperation.REPLACE -> replaceLiteral(source, request.find, request.replacement)
                TextOperation.SORT ->
                    join(
                        if (request.mode == "Descending") rows.sortedDescending() else rows.sorted()
                    )
                TextOperation.DEDUP -> join(rows.distinct())
                TextOperation.TRIM -> join(rows.map(String::trim))
                TextOperation.NUMBER ->
                    join(
                        rows.mapIndexed { i, line ->
                            if (request.mode == "Add") "${i+1}. $line"
                            else numberPrefix.replaceFirst(line, "")
                        }
                    )
                TextOperation.WRAP ->
                    if (request.mode == "Wrap") {
                        join(
                            rows.flatMap { line ->
                                if (line.isEmpty()) listOf("")
                                else
                                    buildList {
                                        var start = 0
                                        var end = 0
                                        var length = 0
                                        while (end < line.length) {
                                            end += Character.charCount(line.codePointAt(end))
                                            if (++length == request.width || end == line.length) {
                                                add(line.substring(start, end))
                                                start = end
                                                length = 0
                                            }
                                        }
                                    }
                            }
                        )
                    } else
                        buildString {
                            rows.forEachIndexed { i, row ->
                                if (i > 0)
                                    append(
                                        if (row.isBlank() || rows[i - 1].isBlank()) '\n' else ' '
                                    )
                                append(row)
                            }
                            if (normalized.endsWith('\n')) append('\n')
                        }
                TextOperation.JOIN_SPLIT ->
                    if (request.mode == "Split") replaceLiteral(source, request.find, "\n")
                    else {
                        require(
                            rows.sumOf { it.length.toLong() } +
                                (rows.size - 1).coerceAtLeast(0).toLong() *
                                    request.replacement.length <= TEXT_OUTPUT_LIMIT
                        ) {
                            "The joined text exceeds the output limit."
                        }
                        rows.joinToString(request.replacement)
                    }
                TextOperation.FREQUENCY ->
                    wordRanges(source)
                        .map { source.substring(it).lowercase(Locale.ROOT) }
                        .groupingBy { it }
                        .eachCount()
                        .entries
                        .sortedWith(
                            compareByDescending<Map.Entry<String, Int>> { it.value }
                                .thenBy { it.key }
                        )
                        .joinToString("\n") { "${it.value}\t${it.key}" }
                TextOperation.BASE64 ->
                    if (request.mode == "Encode")
                        Base64.getEncoder().encodeToString(source.toByteArray())
                    else {
                        val bytes =
                            try {
                                Base64.getDecoder().decode(source.trim())
                            } catch (_: IllegalArgumentException) {
                                throw IllegalArgumentException("Invalid standard Base64.")
                            }
                        decodeUtf8(bytes)
                    }
                TextOperation.URL -> urlComponent(source, request.mode == "Encode")
                TextOperation.NEWLINES ->
                    normalized.replace(
                        "\n",
                        when (request.mode) {
                            "CRLF" -> "\r\n"
                            "CR" -> "\r"
                            else -> "\n"
                        },
                    )
                TextOperation.DELIMITER -> convertDelimiter(source, request.mode)
                TextOperation.SUBTITLES -> Subtitles.render(Subtitles.read(source), request.mode == "WebVTT")
                TextOperation.REGEX -> RegexTools.transform(source, request.find, request.replacement, request.mode)
                TextOperation.JSON, TextOperation.XML, TextOperation.YAML -> StructuredData.process(source, request.mode)
                TextOperation.MARKDOWN -> MarkupTools.markdown(source, request.mode)
                TextOperation.HTML -> MarkupTools.html(source, request.mode)
                TextOperation.ENCODING -> source.also { encodeText(it, request.mode) }
                TextOperation.TABLE -> TableData.convert(source, request.mode)
                TextOperation.EXTRACT_TABLE -> TableData.extract(source, request.mode)
                TextOperation.CLEAN_TABLE -> TableData.clean(source, request.mode, request.find, request.replacement)
            }
        require(result.length <= TEXT_OUTPUT_LIMIT) { "The result exceeds 524,288 UTF-16 units." }
        return result
    }

    override fun writeResult(request: TextRequest, output: java.io.File) {
        val result = transform(request)
        when {
            request.writesWorkbook -> output.writeBytes(TableData.exportWorkbook(result))
            request.operation == TextOperation.ENCODING -> output.writeBytes(encodeText(result, request.mode))
            else -> output.writeText(result, Charsets.UTF_8)
        }
    }
}

fun decodeUtf8(bytes: ByteArray): String =
    try {
        Charsets.UTF_8.newDecoder().decode(ByteBuffer.wrap(bytes)).toString()
    } catch (_: CharacterCodingException) {
        throw IllegalArgumentException("This input does not contain valid UTF-8 text.")
    }

private fun replaceLiteral(source: String, needle: String, replacement: String): String =
    buildString {
        var start = 0
        while (true) {
            val index = source.indexOf(needle, start)
            if (index == -1) break
            require(length + index - start + replacement.length <= TEXT_OUTPUT_LIMIT) {
                "The replacement exceeds the output limit."
            }
            append(source, start, index)
            append(replacement)
            start = index + needle.length
        }
        append(source, start, source.length)
    }

private fun urlComponent(text: String, encode: Boolean): String {
    val data = text.toByteArray()
    if (encode)
        return buildString {
            val hex = "0123456789ABCDEF"
            for (byte in data) {
                val n = byte.toInt() and 255
                val c = n.toChar()
                if (c in 'A'..'Z' || c in 'a'..'z' || c in '0'..'9' || c in "-._~") append(c)
                else {
                    append('%')
                    append(hex[n / 16])
                    append(hex[n % 16])
                }
            }
        }
    val bytes = ByteArrayOutputStream(data.size)
    var i = 0
    while (i < data.size) {
        val b = data[i++].toInt() and 255
        if (b != 37) bytes.write(b)
        else {
            require(i + 2 <= data.size) { "Incomplete percent escape." }
            val a = data[i++].toInt().toChar().digitToIntOrNull(16)
            val c = data[i++].toInt().toChar().digitToIntOrNull(16)
            require(a != null && c != null) { "Invalid percent escape." }
            bytes.write(a * 16 + c)
        }
    }
    return decodeUtf8(bytes.toByteArray())
}

private fun diff(a: List<String>, b: List<String>, finalA: Boolean, finalB: Boolean): String {
    val w = b.size + 1
    require((a.size + 1L) * w <= 2_000_000) {
        "This line comparison exceeds the two-million-cell limit."
    }
    val table = IntArray((a.size + 1) * w)
    for (i in a.indices.reversed()) for (j in b.indices.reversed()) {
        table[i * w + j] =
            if (a[i] == b[j]) 1 + table[(i + 1) * w + j + 1]
            else maxOf(table[(i + 1) * w + j], table[i * w + j + 1])
    }
    return buildString {
        var i = 0
        var j = 0
        while (i < a.size || j < b.size) {
            when {
                i < a.size && j < b.size && a[i] == b[j] -> {
                    append("  ").appendLine(a[i++])
                    j++
                }
                i < a.size && (j == b.size || table[(i + 1) * w + j] >= table[i * w + j + 1]) ->
                    append("- ").appendLine(a[i++])
                else -> append("+ ").appendLine(b[j++])
            }
        }
        if (finalA != finalB) appendLine(if (finalB) "+ [final newline]" else "- [final newline]")
    }
}
