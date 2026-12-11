package dev.toolbox.feature.text

import dev.toolbox.core.processing.textEncodings
import java.nio.ByteBuffer
import java.nio.CharBuffer
import java.nio.charset.CharacterCodingException
import java.nio.charset.Charset

private val byteOrderMarks = mapOf(
    "UTF-8" to byteArrayOf(0xef.toByte(), 0xbb.toByte(), 0xbf.toByte()),
    "UTF-16LE" to byteArrayOf(0xff.toByte(), 0xfe.toByte()),
    "UTF-16BE" to byteArrayOf(0xfe.toByte(), 0xff.toByte()),
)

fun decodeText(bytes: ByteArray, encoding: String): String {
    require(encoding in textEncodings) { "Unsupported input encoding." }
    val mark = if (encoding in byteOrderMarks) byteOrderMarks.entries.firstOrNull { (_, prefix) ->
        prefix.size <= bytes.size && prefix.indices.all { prefix[it] == bytes[it] }
    } else null
    require(mark == null || mark.key == encoding) {
        "The file has a ${mark?.key} byte-order mark. Select that input encoding and reopen it."
    }
    val offset = mark?.value?.size ?: 0
    return try {
        Charset.forName(encoding).newDecoder().decode(ByteBuffer.wrap(bytes, offset, bytes.size - offset)).toString()
    } catch (_: CharacterCodingException) {
        throw IllegalArgumentException("The file contains invalid $encoding text.")
    }
}

internal fun encodeText(source: String, encoding: String): ByteArray {
    require(encoding in textEncodings) { "Unsupported output encoding." }
    val data = try {
        Charset.forName(encoding).newEncoder().encode(CharBuffer.wrap(source))
    } catch (_: CharacterCodingException) {
        throw IllegalArgumentException("This text has characters that cannot be represented in $encoding.")
    }
    val prefix = if (encoding.startsWith("UTF-16")) byteOrderMarks.getValue(encoding) else byteArrayOf()
    return ByteArray(prefix.size + data.remaining()).also {
        prefix.copyInto(it)
        data.get(it, prefix.size, it.size - prefix.size)
    }
}
