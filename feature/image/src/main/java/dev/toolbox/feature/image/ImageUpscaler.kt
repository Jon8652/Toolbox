package dev.toolbox.feature.image

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.RectF
import java.io.DataOutputStream
import java.io.File
import java.io.OutputStream
import java.nio.ByteBuffer
import java.util.zip.CRC32
import java.util.zip.Deflater
import java.util.zip.DeflaterOutputStream
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive

internal suspend fun upscaleImage(input: File, output: File, scale: Int, smooth: Boolean, progress: suspend (Int) -> Unit) {
    val source = decodeUpscaleSource(input, scale)
    try {
        val (width, height) = upscaledImageDimensions(source.width, source.height, scale)
        val stripHeight = minOf(32, 262_144 / width, height)
        val strip = Bitmap.createBitmap(width, stripHeight, Bitmap.Config.ARGB_8888)
        try {
            val canvas = Canvas(strip)
            val paint = Paint().apply { isFilterBitmap = smooth }
            val destination = RectF()
            val pixels = IntArray(width)
            val row = ByteArray(1 + width * 4)
            var lastProgress = -1
            output.outputStream().buffered().use { outputStream ->
                writeRgbaPng(outputStream, width, height) { compressed ->
                    for (top in 0 until height step stripHeight) {
                        currentCoroutineContext().ensureActive()
                        val percent = 10 + 85 * top / height
                        if (percent != lastProgress) {
                            progress(percent)
                            lastProgress = percent
                        }
                        // Scale the complete source in one coordinate space so filtering across strips is continuous.
                        destination.set(0f, -top.toFloat(), width.toFloat(), (height - top).toFloat())
                        strip.eraseColor(Color.TRANSPARENT)
                        canvas.drawBitmap(source, null, destination, paint)
                        for (y in 0 until minOf(stripHeight, height - top)) {
                            strip.getPixels(pixels, 0, width, 0, y, width, 1)
                            rgbaSubRow(pixels, row)
                            compressed.write(row)
                        }
                    }
                }
            }
        } finally { strip.recycle() }
    } finally { source.recycle() }
}

/** PNG Sub filtering uses the preceding pixel in the same row. getPixels supplies unpremultiplied ARGB. */
private fun rgbaSubRow(pixels: IntArray, row: ByteArray) {
    row[0] = 1
    var previous = 0
    var offset = 1
    for (current in pixels) {
        row[offset++] = ((current ushr 16) - (previous ushr 16)).toByte()
        row[offset++] = ((current ushr 8) - (previous ushr 8)).toByte()
        row[offset++] = (current - previous).toByte()
        row[offset++] = ((current ushr 24) - (previous ushr 24)).toByte()
        previous = current
    }
}

/** A single zlib stream spans multiple IDAT chunks, bounding encoder memory independently of height. */
private suspend fun writeRgbaPng(output: OutputStream, width: Int, height: Int, rows: suspend (OutputStream) -> Unit) {
    val data = DataOutputStream(output)
    val crc = CRC32()
    fun chunk(type: ByteArray, bytes: ByteArray, offset: Int, length: Int) {
        data.writeInt(length)
        data.write(type)
        data.write(bytes, offset, length)
        crc.reset()
        crc.update(type)
        crc.update(bytes, offset, length)
        data.writeInt(crc.value.toInt())
    }
    data.writeLong(0x89504e470d0a1a0auL.toLong())
    val header = ByteBuffer.allocate(13).putInt(width).putInt(height).put(8).put(6).array()
    chunk("IHDR".toByteArray(Charsets.US_ASCII), header, 0, header.size)
    val idat = "IDAT".toByteArray(Charsets.US_ASCII)
    val chunks = object : OutputStream() {
        override fun write(bytes: ByteArray, offset: Int, length: Int) = chunk(idat, bytes, offset, length)
        override fun write(value: Int) = write(byteArrayOf(value.toByte()), 0, 1)
    }
    val deflater = Deflater(Deflater.BEST_SPEED)
    try {
        val stream = DeflaterOutputStream(chunks, deflater, 64 * 1024)
        rows(stream)
        stream.finish()
    } finally { deflater.end() }
    chunk("IEND".toByteArray(Charsets.US_ASCII), ByteArray(0), 0, 0)
}
