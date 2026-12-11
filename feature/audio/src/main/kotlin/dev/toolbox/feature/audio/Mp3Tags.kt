package dev.toolbox.feature.audio

import dev.toolbox.core.processing.ProcessingLimits
import java.io.ByteArrayOutputStream
import java.io.DataInputStream
import java.io.File
import java.io.InputStream
import java.io.RandomAccessFile
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive

private const val MAX_TAG = 8 * 1024 * 1024
private val fieldIds = mapOf("title" to "TIT2", "artist" to "TPE1", "album" to "TALB",
    "genre" to "TCON", "track" to "TRCK", "year" to "TYER")

private fun decodeSize(bytes: ByteArray, offset: Int, syncSafe: Boolean): Int {
    var value = 0L
    repeat(4) {
        val b = bytes[offset + it].toInt() and 255
        require(!syncSafe || b < 128) { "Invalid ID3 size field." }
        value = (value shl if (syncSafe) 7 else 8) + b
    }
    require(value <= MAX_TAG) { "ID3 tags up to 8 MiB are supported." }
    return value.toInt()
}

private fun sizeBytes(n: Int, syncSafe: Boolean): ByteArray {
    val bits = if (syncSafe) 7 else 8
    return ByteArray(4) { ((n ushr (bits * (3 - it))) and ((1 shl bits) - 1)).toByte() }
}

private data class Frame(val id: String, val start: Int, val end: Int)
private data class Tag(val version: Int, val bytes: ByteArray, val frames: List<Frame>, val audioStart: Long)

private fun readTag(input: InputStream): Tag {
    val stream = DataInputStream(input)
    val h = ByteArray(10)
    stream.readFully(h)
    if (String(h, 0, 3, Charsets.US_ASCII) != "ID3") return Tag(3, byteArrayOf(), emptyList(), 0)
    val version = h[3].toInt()
    require(version in 3..4 && h[4].toInt() == 0 && h[5].toInt() == 0) {
        "Choose an ordinary ID3v2.3 or v2.4 tag without extended headers, footers or unsynchronisation."
    }
    val bytes = ByteArray(decodeSize(h, 6, true))
    stream.readFully(bytes)
    val frames = mutableListOf<Frame>()
    var pos = 0
    while (pos < bytes.size && bytes[pos].toInt() != 0) {
        require(frames.size < 4096 && bytes.size - pos >= 10) { "Incomplete or oversized ID3 frame table." }
        val id = String(bytes, pos, 4, Charsets.ISO_8859_1)
        require(id.all { it in 'A'..'Z' || it in '0'..'9' }) { "Invalid ID3 frame name." }
        val size = decodeSize(bytes, pos + 4, version == 4)
        require(size > 0 && size <= bytes.size - pos - 10) { "Incomplete ID3 frame." }
        frames += Frame(id, pos, pos + size + 10)
        pos += size + 10
    }
    require((pos until bytes.size).all { bytes[it].toInt() == 0 }) { "Invalid ID3 padding." }
    return Tag(version, bytes, frames, 10L + bytes.size)
}

private fun fieldId(key: String, version: Int): String =
    if (key == "year" && version == 4) "TDRC" else fieldIds.getValue(key)

private fun parseEdits(text: String): Map<String, String> {
    require(text.length <= 8192) { "Enter up to 8192 characters of MP3 tags." }
    val result = linkedMapOf<String, String>()
    for (line in text.lineSequence().filter { it.isNotBlank() }) {
        val index = line.indexOf('=')
        require(index > 0) { "Use one key=value assignment per line." }
        val key = line.substring(0, index).trim().lowercase()
        val value = line.substring(index + 1).trim()
        require(key in fieldIds && key !in result) { "Use each of title, artist, album, genre, track or year once." }
        require(value.length <= 1024 && value.none(Char::isISOControl)) { "Use a single line of up to 1024 characters per tag." }
        result[key] = value
    }
    require(result.isNotEmpty()) { "Enter at least one tag." }
    return result
}

/** Reads the editable ID3v2 text fields. The caller owns the stream. */
fun readMp3Fields(input: InputStream): Map<String, String> {
    val tag = readTag(input)
    val result = linkedMapOf<String, String>()
    for ((key, _) in fieldIds) {
        val frame = tag.frames.firstOrNull { it.id == fieldId(key, tag.version) } ?: continue
        if (tag.bytes[frame.start + 9].toInt() != 0) continue
        val charset = when (tag.bytes[frame.start + 10].toInt()) {
            0 -> Charsets.ISO_8859_1
            1 -> Charsets.UTF_16
            2 -> Charsets.UTF_16BE
            3 -> Charsets.UTF_8
            else -> continue
        }
        val start = frame.start + 11
        if (frame.end - start > 8192) continue
        result[key] = String(tag.bytes, start, frame.end - start, charset).trimEnd('\u0000')
    }
    return result
}

private fun buildTag(tag: Tag, edits: Map<String, String>): ByteArray {
    // Android's ID3v2.3 legacy charset detection can misread valid accented Latin text.
    val promote = tag.version == 3 && edits.values.any { value -> value.any { it.code > 127 } }
    val version = if (promote || tag.audioStart == 0L) 4 else tag.version
    val replaceIds = edits.keys.map { fieldId(it, tag.version) }.toSet()
    val body = ByteArrayOutputStream()
    for (frame in tag.frames) {
        if (frame.id in replaceIds) {
            require(tag.bytes[frame.start + 8].toInt() == 0 && tag.bytes[frame.start + 9].toInt() == 0) {
                "Editing protected or specially encoded tag frames is unsupported."
            }
        } else if (version != tag.version) {
            promoteFrame(tag.bytes, frame, body)
        } else body.write(tag.bytes, frame.start, frame.end - frame.start)
    }
    for ((key, value) in edits) {
        if (value.isEmpty()) continue
        val utf8 = version == 4
        val data = if (utf8) value.toByteArray(Charsets.UTF_8)
                   else byteArrayOf(0xff.toByte(), 0xfe.toByte()) + value.toByteArray(Charsets.UTF_16LE)
        body.write(fieldId(key, version).toByteArray(Charsets.US_ASCII))
        body.write(sizeBytes(1 + data.size, version == 4))
        body.write(byteArrayOf(0, 0, if (utf8) 3 else 1))
        body.write(data)
    }
    require(body.size() <= MAX_TAG) { "The edited ID3 tag exceeds 8 MiB." }
    return ByteArrayOutputStream().also {
        it.write(byteArrayOf(0x49, 0x44, 0x33, version.toByte(), 0, 0))
        it.write(sizeBytes(body.size(), true))
        body.writeTo(it)
    }.toByteArray()
}

private val v23Text = setOf("TIT1", "TIT2", "TIT3", "TALB", "TPE1", "TPE2", "TPE3", "TPE4",
    "TRCK", "TPOS", "TYER", "TCON", "TSSE", "TCOP", "TCOM", "TEXT", "TBPM", "TPUB")
private val v23Lists = setOf("TPE1", "TPE2", "TPE3", "TPE4", "TCOM", "TEXT")
private val v23Binary = setOf("APIC", "COMM", "PRIV", "UFID", "MCDI")

private fun promoteFrame(bytes: ByteArray, frame: Frame, output: ByteArrayOutputStream) {
    val pos = frame.start
    val message = "This ID3v2.3 frame cannot be carried into a Unicode ID3v2.4 export: ${frame.id}."
    require(bytes[pos + 8].toInt() == 0 && bytes[pos + 9].toInt() == 0) { message }
    val id = if (frame.id == "TYER") "TDRC" else frame.id
    val start = pos + 10
    output.write(id.toByteArray(Charsets.US_ASCII))
    if (frame.id in v23Binary) {
        output.write(sizeBytes(frame.end - start, true))
        output.write(byteArrayOf(0, 0))
        output.write(bytes, start, frame.end - start)
    } else {
        require(frame.id in v23Text) { message }
        val charset = when (bytes[start].toInt()) {
            0 -> Charsets.ISO_8859_1
            1 -> Charsets.UTF_16
            else -> throw IllegalArgumentException(message)
        }
        var value = String(bytes, start + 1, frame.end - start - 1, charset).trimEnd('\u0000')
        require('\u0000' !in value && '\uFFFD' !in value) { message }
        if (frame.id in v23Lists) value = value.replace('/', '\u0000')
        // Parenthesized v2.3 genres have a version-specific grammar.
        require(frame.id != "TCON" || !value.startsWith("(")) { message }
        val data = value.toByteArray(Charsets.UTF_8)
        require(data.size + output.size() <= MAX_TAG) { "The edited ID3 tag exceeds 8 MiB." }
        output.write(sizeBytes(data.size + 1, true))
        output.write(byteArrayOf(0, 0, 3))
        output.write(data)
    }
}

private fun editLegacyTag(bytes: ByteArray, edits: Map<String, String>) {
    for ((key, value) in edits) {
        val range = when (key) {
            "title" -> 3..32
            "artist" -> 33..62
            "album" -> 63..92
            "year" -> 93..96
            else -> null
        }
        if (range != null) {
            bytes.fill(0, range.first, range.last + 1)
            if (Charsets.ISO_8859_1.newEncoder().canEncode(value)) {
                val encoded = value.toByteArray(Charsets.ISO_8859_1)
                encoded.copyInto(bytes, range.first, 0, minOf(encoded.size, range.last + 1 - range.first))
            }
        } else if (key == "genre") {
            bytes[127] = (value.toIntOrNull()?.takeIf { it in 0..254 } ?: 255).toByte()
        } else if (key == "track" && bytes[125].toInt() == 0) {
            bytes[126] = (value.substringBefore('/').toIntOrNull()?.takeIf { it in 1..255 } ?: 0).toByte()
        }
    }
}

internal suspend fun editMp3(input: File, output: File, assignments: String, progress: suspend (Int) -> Unit) {
    val edits = parseEdits(assignments)
    val tag = input.inputStream().buffered().use(::readTag)
    val header = buildTag(tag, edits)
    RandomAccessFile(input, "r").use { source ->
        source.seek(tag.audioStart)
        val a = source.read()
        val b = source.read()
        require(a == 255 && b >= 0 && b and 0xe6 == 0xe2 && b and 0x18 != 0x08) { "Choose an MPEG Layer III audio file." }
        val end = source.length()
        val tail = if (end - tag.audioStart >= 128) {
            source.seek(end - 128)
            ByteArray(128).also(source::readFully).takeIf { String(it, 0, 3, Charsets.US_ASCII) == "TAG" }
        } else null
        val payloadEnd = end - (tail?.size ?: 0)
        require(end - tag.audioStart + header.size <= ProcessingLimits.AUDIO_BYTES) { "The edited MP3 exceeds 4 GiB." }
        source.seek(tag.audioStart)
        output.outputStream().buffered().use { out ->
            out.write(header)
            val buffer = ByteArray(64 * 1024)
            while (source.filePointer < payloadEnd) {
                currentCoroutineContext().ensureActive()
                val n = minOf(buffer.size.toLong(), payloadEnd - source.filePointer).toInt()
                source.readFully(buffer, 0, n)
                out.write(buffer, 0, n)
                progress((95L * (source.filePointer - tag.audioStart) / (payloadEnd - tag.audioStart)).toInt())
            }
            if (tail != null) {
                editLegacyTag(tail, edits)
                out.write(tail)
            }
        }
    }
}
