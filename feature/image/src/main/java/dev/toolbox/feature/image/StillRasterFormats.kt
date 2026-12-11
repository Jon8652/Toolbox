package dev.toolbox.feature.image

import android.graphics.Bitmap
import android.graphics.Color
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import java.io.File
import java.io.OutputStream
import java.io.RandomAccessFile
import java.nio.ByteBuffer
import java.nio.ByteOrder

/** Classic TIFF, bounded IFD and strips. Other TIFF encodings are rejected before allocating a bitmap. */
internal suspend fun readTiff(input: File, sampling: (Int, Int) -> Int): Pair<Bitmap, Int> =
    RandomAccessFile(input, "r").use { file ->
        val little = when (file.readUnsignedShort()) { 0x4949 -> true; 0x4d4d -> false; else -> error("Invalid TIFF byte order.") }
        fun u16(): Int = file.readShort().let { if (little) java.lang.Short.reverseBytes(it) else it }.toInt() and 65535
        fun u32(): Long = file.readInt().let { if (little) Integer.reverseBytes(it) else it }.toLong() and 0xffffffffL
        require(u16() == 42) { "Only classic TIFF is supported." }
        val directory = u32()
        require(directory in 8..file.length() - 6) { "Invalid TIFF directory." }
        file.seek(directory)
        val entries = u16()
        require(entries in 1..512 && directory + 6L + entries * 12L <= file.length()) { "Invalid TIFF fields." }
        val tags = mutableMapOf<Int, LongArray>()
        val supported = setOf(256, 257, 258, 259, 262, 273, 274, 277, 278, 279, 284, 338)
        for (entry in 0 until entries) {
            file.seek(directory + 2 + 12L * entry)
            val tag = u16()
            require(tag !in setOf(324, 325, 330)) { "Tiled and multi-image TIFFs are unsupported." }
            if (tag !in supported) continue
            val type = u16()
            val size = u32()
            require(type in setOf(3, 4) && size in 1..8192 && tag !in tags) { "Unsupported TIFF field." }
            val bytes = size * if (type == 3) 2 else 4
            if (bytes > 4) {
                val offset = u32()
                require(offset >= 8 && offset + bytes <= file.length()) { "Invalid TIFF field offset." }
                file.seek(offset)
            }
            tags[tag] = LongArray(size.toInt()) { if (type == 3) u16().toLong() else u32() }
        }
        file.seek(directory + 2 + entries * 12L)
        require(u32() == 0L) { "Multipage TIFFs are unsupported." }
        fun tag(id: Int, default: Long = -1L) = tags[id]?.singleOrNull() ?: default
        val width = tag(256)
        val height = tag(257)
        val color = tag(262)
        val samples = tag(277, 1)
        require(width in 1L..65_535L && height in 1L..65_535L && tag(259, 1) == 1L && tag(284, 1) == 1L &&
            ((color in 0L..1L && samples == 1L) || (color == 2L && samples in 3L..4L)) &&
            tags[258]?.let { it.size == samples.toInt() && it.all { bits -> bits == 8L } } == true &&
            (samples != 4L || tag(338) == 2L)
        ) { "Choose an uncompressed, 8-bit grayscale, RGB or straight-alpha RGBA strip TIFF." }
        val orientation = tag(274, 1)
        require(orientation in 1L..8L) { "Invalid TIFF orientation." }
        val rowsPerStrip = tag(278, height)
        require(rowsPerStrip > 0) { "Invalid TIFF strip height." }
        val strips = ((height - 1) / rowsPerStrip + 1).toInt()
        val offsets = requireNotNull(tags[273]) { "TIFF strip offsets are missing." }
        val lengths = requireNotNull(tags[279]) { "TIFF strip lengths are missing." }
        require(offsets.size == strips && lengths.size == strips) { "Invalid TIFF strip count." }
        val rowBytes = (width * samples).toInt()
        for (i in offsets.indices) {
            val rows = minOf(rowsPerStrip, height - rowsPerStrip * i)
            require(lengths[i] >= rows * rowBytes && offsets[i] >= 8 && offsets[i] + lengths[i] <= file.length()) { "Incomplete TIFF strip." }
        }
        val sample = sampling(width.toInt(), height.toInt())
        val w = ((width - 1) / sample + 1).toInt()
        val h = ((height - 1) / sample + 1).toInt()
        val bitmap = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
        try {
            val raw = ByteArray(rowBytes)
            val pixels = IntArray(w)
            for (y in 0 until h) {
                currentCoroutineContext().ensureActive()
                val sourceY = y.toLong() * sample
                file.seek(offsets[(sourceY / rowsPerStrip).toInt()] + sourceY % rowsPerStrip * rowBytes)
                file.readFully(raw)
                for (x in 0 until w) {
                    val p = (x.toLong() * sample * samples).toInt()
                    val a = if (samples == 4L) raw[p + 3].toInt() and 255 else 255
                    val r = raw[p].toInt() and 255
                    pixels[x] = if (samples == 1L) {
                        val gray = if (color == 0L) 255 - r else r
                        Color.rgb(gray, gray, gray)
                    } else Color.argb(a, r, raw[p + 1].toInt() and 255, raw[p + 2].toInt() and 255)
                }
                bitmap.setPixels(pixels, 0, w, 0, y, w, 1)
            }
            bitmap to orientation.toInt()
        } catch (failure: Throwable) {
            bitmap.recycle()
            throw failure
        }
    }

internal suspend fun writeTiff(bitmap: Bitmap, stream: OutputStream) {
    val width = bitmap.width
    val height = bitmap.height
    val entryCount = 12
    val bitsOffset = 8 + 2 + entryCount * 12 + 4
    val pixelOffset = bitsOffset + 8
    val header = ByteBuffer.allocate(pixelOffset).order(ByteOrder.LITTLE_ENDIAN)
    header.putShort(0x4949).putShort(42).putInt(8).putShort(entryCount.toShort())
    fun field(tag: Int, type: Int, count: Int, value: Int) {
        header.putShort(tag.toShort()).putShort(type.toShort()).putInt(count).putInt(value)
    }
    field(256, 4, 1, width)
    field(257, 4, 1, height)
    field(258, 3, 4, bitsOffset)
    field(259, 3, 1, 1)
    field(262, 3, 1, 2)
    field(273, 4, 1, pixelOffset)
    field(274, 3, 1, 1)
    field(277, 3, 1, 4)
    field(278, 4, 1, height)
    field(279, 4, 1, width * height * 4)
    field(284, 3, 1, 1)
    field(338, 3, 1, 2)
    header.putInt(0)
    repeat(4) { header.putShort(8) }
    stream.write(header.array())
    val colors = IntArray(width)
    val row = ByteArray(width * 4)
    for (y in 0 until height) {
        currentCoroutineContext().ensureActive()
        bitmap.getPixels(colors, 0, width, 0, y, width, 1)
        for ((i, color) in colors.withIndex()) {
            row[4 * i] = Color.red(color).toByte()
            row[4 * i + 1] = Color.green(color).toByte()
            row[4 * i + 2] = Color.blue(color).toByte()
            row[4 * i + 3] = Color.alpha(color).toByte()
        }
        stream.write(row)
    }
}

internal fun checkBmp(file: RandomAccessFile) {
    file.seek(10)
    fun u32() = Integer.reverseBytes(file.readInt()).toLong() and 0xffffffffL
    val data = u32()
    val dib = u32()
    require(dib in setOf(40L, 52L, 56L, 108L, 124L)) { "Choose a Windows 24-bit or 32-bit RGB BMP." }
    val width = u32().toInt()
    val height = u32().toInt()
    val planes = java.lang.Short.reverseBytes(file.readShort()).toInt()
    val bits = java.lang.Short.reverseBytes(file.readShort()).toInt()
    require(width in 1..65_535 && height != 0 && height in -65_535..65_535 && planes == 1 && bits in setOf(24, 32) && u32() == 0L) {
        "Only uncompressed 24-bit or 32-bit RGB BMP is supported."
    }
    val stride = (width.toLong() * bits + 31) / 32 * 4
    require(data >= 14 + dib && data + stride * kotlin.math.abs(height) <= file.length()) { "Incomplete BMP pixels." }
}

internal suspend fun writeBmp(bitmap: Bitmap, stream: OutputStream) {
    val width = bitmap.width
    val height = bitmap.height
    val stride = (width * 3 + 3) and -4
    val pixelsLength = stride * height
    val header = ByteBuffer.allocate(54).order(ByteOrder.LITTLE_ENDIAN)
    header.putShort(0x4d42).putInt(54 + pixelsLength).putInt(0).putInt(54)
    header.putInt(40).putInt(width).putInt(height).putShort(1).putShort(24).putInt(0).putInt(pixelsLength)
    stream.write(header.array())
    val colors = IntArray(width)
    val row = ByteArray(stride)
    for (y in height - 1 downTo 0) {
        currentCoroutineContext().ensureActive()
        bitmap.getPixels(colors, 0, width, 0, y, width, 1)
        for ((i, color) in colors.withIndex()) {
            row[i * 3] = Color.blue(color).toByte()
            row[i * 3 + 1] = Color.green(color).toByte()
            row[i * 3 + 2] = Color.red(color).toByte()
        }
        stream.write(row)
    }
}
