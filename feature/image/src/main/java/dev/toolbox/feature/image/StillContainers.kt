package dev.toolbox.feature.image

import android.graphics.Bitmap
import android.graphics.Color
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import java.io.File
import java.io.OutputStream
import java.io.RandomAccessFile

internal suspend fun stillFormat(input: File): String = RandomAccessFile(input, "r").use { file ->
    val sig = ByteArray(12)
    require(file.length() >= sig.size) { "The image header is incomplete." }
    file.readFully(sig)
    val ascii = sig.toString(Charsets.ISO_8859_1)
    when {
        sig[0] == 0xff.toByte() && sig[1] == 0xd8.toByte() -> {
            // MPO containers declare their multiple pictures in an MPF APP2 segment before the scan.
            file.seek(2)
            while (file.filePointer < file.length()) {
                currentCoroutineContext().ensureActive()
                require(file.readUnsignedByte() == 255) { "Invalid JPEG marker." }
                var marker = file.readUnsignedByte()
                while (marker == 255) marker = file.readUnsignedByte()
                if (marker == 0xda || marker == 0xd9) break
                val length = file.readUnsignedShort()
                val end = file.filePointer + length - 2
                require(length >= 2 && end <= file.length()) { "Invalid JPEG segment." }
                if (marker == 0xe2 && length >= 6) require(file.readInt() != 0x4d504600) { "Multipicture JPEG is unsupported." }
                file.seek(end)
            }
            "jpeg"
        }
        ascii.startsWith("\u0089PNG\r\n\u001a\n") -> {
            file.seek(8)
            while (true) {
                currentCoroutineContext().ensureActive()
                val size = file.readInt().toLong() and 0xffffffffL
                val type = file.readInt()
                val end = file.filePointer + size + 4
                require(end <= file.length()) { "Incomplete PNG chunk." }
                require(type != 0x6163544c) { "Animated PNG images are unsupported." }
                if (type == 0x49444154) break
                file.seek(end)
            }
            "png"
        }
        ascii.startsWith("GIF87a") || ascii.startsWith("GIF89a") -> {
            checkSingleGif(file)
            "gif"
        }
        ascii.startsWith("RIFF") && ascii.endsWith("WEBP") -> {
            file.seek(4)
            val end = 8 + (Integer.reverseBytes(file.readInt()).toLong() and 0xffffffffL)
            require(end in 12..file.length()) { "Incomplete WebP container." }
            file.seek(12)
            while (file.filePointer < end) {
                currentCoroutineContext().ensureActive()
                val type = file.readInt()
                val size = Integer.reverseBytes(file.readInt()).toLong() and 0xffffffffL
                val next = file.filePointer + size + (size and 1)
                require(next <= end) { "Incomplete WebP chunk." }
                require(type != 0x414e494d && type != 0x414e4d46 &&
                    (type != 0x56503858 || size >= 10 && file.readUnsignedByte() and 2 == 0)) { "Animated WebP is unsupported." }
                file.seek(next)
            }
            "webp"
        }
        ascii.startsWith("BM") -> { checkBmp(file); "bmp" }
        ascii.startsWith("II*\u0000") || ascii.startsWith("MM\u0000*") -> "tiff"
        ascii.substring(4, 8) == "ftyp" -> {
            file.seek(0)
            val size = file.readInt().toLong() and 0xffffffffL
            require(size in 16..minOf(4096L, file.length()) && size % 4 == 0L) { "Invalid HEIC brand box." }
            val brands = mutableSetOf<String>()
            file.seek(8)
            while (file.filePointer < size) {
                val bytes = ByteArray(4)
                file.readFully(bytes)
                if (file.filePointer != 16L) brands += bytes.toString(Charsets.US_ASCII)
            }
            require(brands.any { it in setOf("heic", "heix") } && brands.none { it in setOf("msf1", "hevc", "hevx") }) {
                "Choose a still HEIC image. Sequences and other HEIF codecs are unsupported."
            }
            "heic"
        }
        else -> throw IllegalArgumentException("Unsupported still-image format.")
    }
}

private suspend fun checkSingleGif(file: RandomAccessFile) {
    file.seek(10)
    val global = file.readUnsignedByte()
    fun advance(count: Long) {
        val next = file.filePointer + count
        require(next <= file.length()) { "Incomplete GIF block." }
        file.seek(next)
    }
    fun colorTable(flags: Int) {
        if (flags and 128 != 0) advance(3L * (2 shl (flags and 7)))
    }
    advance(2)
    colorTable(global)
    var frames = 0
    while (true) {
        currentCoroutineContext().ensureActive()
        when (file.readUnsignedByte()) {
            0x2c -> {
                require(++frames == 1) { "Animated GIF images are unsupported." }
                advance(8)
                colorTable(file.readUnsignedByte())
                advance(1)
            }
            0x21 -> advance(1)
            0x3b -> { require(frames == 1) { "The GIF has no image." }; return }
            else -> throw IllegalArgumentException("Invalid GIF block.")
        }
        do {
            currentCoroutineContext().ensureActive()
            val count = file.readUnsignedByte()
            advance(count.toLong())
        } while (count != 0)
    }
}

/** Static GIF89a with a fixed RGB palette, one transparent entry and bounded 9-bit LZW blocks. */
internal suspend fun writeGif(bitmap: Bitmap, out: OutputStream) {
    fun u16(value: Int) { out.write(value and 255); out.write(value ushr 8) }
    out.write("GIF89a".toByteArray(Charsets.US_ASCII))
    u16(bitmap.width); u16(bitmap.height)
    out.write(0xf7); out.write(0); out.write(0)
    for (i in 0..255) {
        out.write((i ushr 5) * 255 / 7)
        out.write((i ushr 2 and 7) * 255 / 7)
        out.write(if (i == 254) 255 else (i and 3) * 255 / 3)
    }
    out.write(byteArrayOf(0x21, 0xf9.toByte(), 4, 1, 0, 0, 0xff.toByte(), 0, 0x2c))
    u16(0); u16(0); u16(bitmap.width); u16(bitmap.height)
    out.write(0); out.write(8)
    val block = ByteArray(255)
    var bytes = 0
    var pending = 0
    var bits = 0
    fun byte(value: Int) {
        block[bytes++] = value.toByte()
        if (bytes == block.size) { out.write(bytes); out.write(block); bytes = 0 }
    }
    fun code(value: Int) {
        pending = pending or (value shl bits)
        bits += 9
        while (bits >= 8) {
            byte(pending); pending = pending ushr 8; bits -= 8
        }
    }
    val colors = IntArray(bitmap.width)
    var sinceClear = 0
    for (y in 0 until bitmap.height) {
        currentCoroutineContext().ensureActive()
        bitmap.getPixels(colors, 0, bitmap.width, 0, y, bitmap.width, 1)
        for (color in colors) {
            if (sinceClear == 0) code(256)
            val index = (Color.red(color) and 0xe0) or (Color.green(color) ushr 3 and 0x1c) or (Color.blue(color) ushr 6)
            code(if (Color.alpha(color) < 128) 255 else minOf(index, 254))
            sinceClear = (sinceClear + 1) % 240
        }
    }
    code(257)
    if (bits > 0) byte(pending)
    if (bytes > 0) { out.write(bytes); out.write(block, 0, bytes) }
    out.write(0); out.write(0x3b)
}
