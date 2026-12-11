package dev.toolbox.feature.image

import android.content.Context
import android.graphics.BitmapFactory
import android.media.MediaMetadataRetriever
import android.net.Uri
import android.os.Build
import android.system.ErrnoException
import android.system.Os
import android.system.OsConstants
import android.util.Size
import dev.toolbox.core.processing.ProcessingLimits
import java.io.DataInputStream
import java.io.EOFException
import java.io.FileInputStream
import java.io.IOException
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.job
import kotlinx.coroutines.withContext

/** Read display-oriented dimensions without allocating a bitmap or staging a selected file. */
suspend fun readDisplayImageSize(context: Context, uri: Uri): Size? = withContext(Dispatchers.IO) {
    val resolver = context.contentResolver
    try {
        val orientation = requireNotNull(resolver.openAssetFileDescriptor(uri, "r")).use { asset ->
            asset.createInputStream().use { file ->
                val metadata = ImageHeaderReader(file, asset.startOffset, asset.length, coroutineContext.job)
                val header = metadata.at(0, 12)
                when {
                    header.getInt(4) == 0x66747970 -> null // HEIF ftyp
                    header.getInt(0) in tiffSignatures -> return@withContext metadata.tiff(0, metadata.limit).displaySize()
                    header.getShort(0).toInt() and 0xffff == 0xffd8 -> metadata.jpegOrientation()
                    header.getInt(0) == 0x89504e47.toInt() -> metadata.chunkOrientation(webp = false)
                    header.getInt(8) == 0x57454250 -> metadata.chunkOrientation(webp = true)
                    else -> 1
                }
            }
        }
        if (orientation == null) {
            if (Build.VERSION.SDK_INT < 28) return@withContext null
            val media = MediaMetadataRetriever()
            try {
                media.setDataSource(context, uri)
                val width = media.extractMetadata(MediaMetadataRetriever.METADATA_KEY_IMAGE_WIDTH)?.toIntOrNull() ?: 0
                val height = media.extractMetadata(MediaMetadataRetriever.METADATA_KEY_IMAGE_HEIGHT)?.toIntOrNull() ?: 0
                val rotation = media.extractMetadata(MediaMetadataRetriever.METADATA_KEY_IMAGE_ROTATION)?.toIntOrNull() ?: 0
                displaySize(width, height, rotation == 90 || rotation == 270)
            } finally { media.release() }
        } else {
            val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            resolver.openInputStream(uri)?.use { BitmapFactory.decodeStream(it, null, bounds) }
            displaySize(bounds.outWidth, bounds.outHeight, orientation in 5..8)
        }
    } catch (cancelled: CancellationException) {
        throw cancelled
    } catch (_: Exception) {
        null
    }
}

private data class TiffDimensions(val width: Int, val height: Int, val orientation: Int) {
    fun displaySize() = displaySize(width, height, orientation in 5..8)
}

private fun displaySize(width: Int, height: Int, rotated: Boolean): Size? =
    if (width <= 0 || height <= 0) null else if (rotated) Size(height, width) else Size(width, height)

private val tiffSignatures = setOf(0x49492a00, 0x4d4d002a)
private const val PIPE_HEADER_BYTES = 512 * 1024

/** Seek over image data on regular SAF descriptors. Replay only a bounded prefix on pipes. */
private class ImageHeaderReader(private val file: FileInputStream, private val start: Long, length: Long, private val job: Job) {
    private val seekable = try { Os.lseek(file.fd, 0, OsConstants.SEEK_CUR); true } catch (_: ErrnoException) { false }
    private val pipe = if (seekable) null else file.buffered().apply { mark(PIPE_HEADER_BYTES + 1) }
    val limit = minOf(length.takeIf { it >= 0 } ?: ProcessingLimits.IMAGE_BYTES,
        if (seekable) ProcessingLimits.IMAGE_BYTES else PIPE_HEADER_BYTES.toLong())
    private val input = DataInputStream(pipe ?: file)
    private val buffer = ByteBuffer.allocate(12)

    fun at(offset: Long, count: Int): ByteBuffer {
        job.ensureActive()
        if (offset < 0 || offset > limit - count) throw EOFException()
        if (seekable) {
            var read = 0
            while (read < count) {
                val n = Os.pread(file.fd, buffer.array(), read, count - read, start + offset + read)
                if (n <= 0) throw EOFException()
                read += n
            }
        } else {
            input.reset()
            var remaining = offset
            while (remaining > 0) {
                job.ensureActive()
                val skipped = input.skip(remaining)
                if (skipped == 0L) throw EOFException()
                remaining -= skipped
            }
            input.readFully(buffer.array(), 0, count)
        }
        return buffer.order(ByteOrder.BIG_ENDIAN)
    }

    fun jpegOrientation(): Int {
        var offset = 2L
        repeat(16_384) {
            require(at(offset++, 1).get(0) == 0xff.toByte())
            var marker = at(offset++, 1).get(0).toInt() and 0xff
            var padding = 0
            while (marker == 0xff) {
                require(++padding <= 1024)
                marker = at(offset++, 1).get(0).toInt() and 0xff
            }
            if (marker == 0xda || marker == 0xd9) return 1
            val length = at(offset, 2).getShort(0).toInt() and 0xffff
            require(length >= 2)
            if (marker == 0xe1 && length >= 16 && hasExifPrefix(offset + 2))
                return tiff(offset + 8, offset + length).orientation
            offset += length
        }
        throw IOException("Too many JPEG header segments.")
    }

    fun chunkOrientation(webp: Boolean): Int {
        var offset = if (webp) 12L else 8L
        val end = if (webp) 8 + (at(4, 4).order(ByteOrder.LITTLE_ENDIAN).getInt(0).toLong() and 0xffffffffL) else limit
        repeat(16_384) {
            if (webp && offset == end) return 1
            val chunk = at(offset, 8)
            val type = chunk.getInt(if (webp) 0 else 4)
            val length = (if (webp) Integer.reverseBytes(chunk.getInt(4)) else chunk.getInt(0)).toLong() and 0xffffffffL
            val data = offset + 8
            if (!webp && type == 0x49454e44) return 1 // IEND
            // Simple WebP cannot carry metadata. Extended WebP advertises EXIF in VP8X.
            if (webp && offset == 12L && (type != 0x56503858 || at(data, 1).get(0).toInt() and 0x08 == 0)) return 1
            if (type == (if (webp) 0x45584946 else 0x65584966)) {
                val tiffStart = if (length >= 6 && hasExifPrefix(data)) data + 6 else data
                return tiff(tiffStart, data + length).orientation
            }
            offset = data + length + if (webp) length % 2 else 4
        }
        throw IOException("Too many image header chunks.")
    }

    private fun hasExifPrefix(offset: Long): Boolean = at(offset, 6).let {
        it.getInt(0) == 0x45786966 && it.getShort(4).toInt() == 0
    }

    /** The width, height and orientation tags fit inline in classic TIFF's first directory. */
    fun tiff(base: Long, end: Long): TiffDimensions {
        require(base + 8 <= end)
        val header = at(base, 8)
        require(header.getInt(0) in tiffSignatures)
        val order = if (header.get(0) == 'I'.code.toByte()) ByteOrder.LITTLE_ENDIAN else ByteOrder.BIG_ENDIAN
        val directory = base + (header.order(order).getInt(4).toLong() and 0xffffffffL)
        require(directory in base + 8..end - 2)
        val count = at(directory, 2).order(order).getShort(0).toInt() and 0xffff
        require(count in 1..512 && directory + 2 + count * 12 <= end)
        var width = 0
        var height = 0
        var rotation = 1
        repeat(count) { index ->
            val entry = at(directory + 2 + index * 12, 12).order(order)
            if (entry.getInt(4) == 1) {
                val value = when (entry.getShort(2).toInt()) {
                    3 -> entry.getShort(8).toInt() and 0xffff
                    4 -> entry.getInt(8)
                    else -> return@repeat
                }
                when (entry.getShort(0).toInt()) {
                    256 -> width = value
                    257 -> height = value
                    274 -> rotation = value
                }
            }
        }
        return TiffDimensions(width, height, rotation)
    }
}
