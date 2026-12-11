package dev.toolbox.feature.pdf

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.Rect
import android.graphics.pdf.PdfRenderer
import android.os.ParcelFileDescriptor
import com.tom_roush.pdfbox.cos.COSName
import com.tom_roush.pdfbox.io.MemoryUsageSetting
import com.tom_roush.pdfbox.pdmodel.PDDocument
import com.tom_roush.pdfbox.pdmodel.PDPage
import com.tom_roush.pdfbox.pdmodel.PDPageContentStream
import com.tom_roush.pdfbox.pdmodel.common.PDRectangle
import com.tom_roush.pdfbox.pdmodel.graphics.color.PDDeviceRGB
import com.tom_roush.pdfbox.pdmodel.graphics.image.PDImageXObject
import dev.toolbox.core.processing.ProcessingLimits
import dev.toolbox.core.processing.validateRegion
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import java.io.File
import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.floor

internal suspend fun rasterPdf(
    input: File, primaryCount: Int, secondary: File?, secondaryCount: Int, output: File,
    redactPages: Set<Int>, region: List<Float>, progress: suspend (Int) -> Unit,
) {
    if (secondary == null) validateRegion(region)
    val count = maxOf(primaryCount, secondaryCount)
    require(count <= 300) { "Raster PDF tools accept up to 300 pages." }
    val scale = if (secondary == null) 2 else 1
    val scratch = MemoryUsageSetting.setupTempFileOnly(ProcessingLimits.PDF_SCRATCH_BYTES).setTempDir(output.absoluteFile.parentFile)
    val pixelLimit = minOf(4_000_000L, Runtime.getRuntime().maxMemory() / 32)
    var pixelsRemaining = 120_000_000L
    openRenderer(input).use { first ->
        secondary?.let(::openRenderer).use { second ->
            require(first.pageCount == primaryCount && (second?.pageCount ?: 0) == secondaryCount) {
                "The PDF readers disagree on the number of pages."
            }
            // Fresh object graph. No source page, image, font, attachment or metadata is imported.
            PDDocument(scratch).use { clean ->
                for (index in 0 until count) {
                    currentCoroutineContext().ensureActive()
                    val a = first.pageSize(index)
                    val b = second?.pageSize(index)
                    val width = maxOf(a?.first ?: 0, b?.first ?: 0).toLong() * scale
                    val height = maxOf(a?.second ?: 0, b?.second ?: 0).toLong() * scale
                    val pixels = width * height
                    require(width in 1..8192 && height in 1..8192 && pixels <= pixelLimit && pixels <= pixelsRemaining) {
                        "Page ${index + 1} exceeds the per-page or total raster pixel budget."
                    }
                    pixelsRemaining -= pixels
                    val result = Bitmap.createBitmap(width.toInt(), height.toInt(), Bitmap.Config.ARGB_8888)
                    try {
                        result.eraseColor(Color.WHITE)
                        if (a != null) first.paintPage(index, result, a, scale)
                        if (second != null) {
                            val other = Bitmap.createBitmap(result.width, result.height, Bitmap.Config.ARGB_8888)
                            try {
                                other.eraseColor(Color.WHITE)
                                if (b != null) second.paintPage(index, other, b, scale)
                                comparePixels(result, other, a, b)
                            } finally { other.recycle() }
                        } else if (index + 1 in redactPages) {
                            // Round outward so fractional boundaries never preserve a sliver of selected pixels.
                            val mask = Rect(floor(region[0] * width).toInt(), floor(region[1] * height).toInt(),
                                ceil(region[2] * width).toInt(), ceil(region[3] * height).toInt())
                            Canvas(result).drawRect(mask, Paint().apply { color = Color.BLACK; isAntiAlias = false })
                        }
                        clean.addRasterPage(result, scale)
                    } finally { result.recycle() }
                    progress(90 * (index + 1) / count)
                }
                clean.saveWithCancellation(output)
            }
        }
    }
}

private fun openRenderer(input: File): PdfRenderer {
    val descriptor = ParcelFileDescriptor.open(input, ParcelFileDescriptor.MODE_READ_ONLY)
    return try { PdfRenderer(descriptor) } catch (failure: Throwable) {
        descriptor.close()
        throw failure
    }
}

private fun PdfRenderer.pageSize(index: Int): Pair<Int, Int>? =
    if (index >= pageCount) null else openPage(index).use {
        require(it.width > 0 && it.height > 0) { "Invalid PDF page dimensions." }
        it.width to it.height
    }

private fun PdfRenderer.paintPage(index: Int, bitmap: Bitmap, size: Pair<Int, Int>, scale: Int) {
    val clip = Rect(0, 0, size.first * scale, size.second * scale)
    val transform = Matrix().apply { setScale(scale.toFloat(), scale.toFloat()) }
    openPage(index).use { it.render(bitmap, clip, transform, PdfRenderer.Page.RENDER_MODE_FOR_DISPLAY) }
}

private suspend fun comparePixels(result: Bitmap, other: Bitmap, a: Pair<Int, Int>?, b: Pair<Int, Int>?) {
    val width = result.width
    val row = IntArray(width)
    val right = IntArray(width)
    val job = currentCoroutineContext()
    for (y in 0 until result.height) {
        job.ensureActive()
        result.getPixels(row, 0, width, 0, y, width, 1)
        other.getPixels(right, 0, width, 0, y, width, 1)
        for (x in 0 until width) {
            val leftPixel = row[x]
            val rightPixel = right[x]
            val inFirst = a != null && x < a.first && y < a.second
            val inSecond = b != null && x < b.first && y < b.second
            val difference = maxOf(abs(Color.red(leftPixel) - Color.red(rightPixel)), abs(Color.green(leftPixel) - Color.green(rightPixel)),
                abs(Color.blue(leftPixel) - Color.blue(rightPixel)))
            row[x] = if (inFirst != inSecond || difference > 8) {
                Color.rgb(220, 0, 125)
            } else {
                val gray = (Color.red(leftPixel) * 30 + Color.green(leftPixel) * 59 + Color.blue(leftPixel) * 11) / 100
                Color.rgb(gray, gray, gray)
            }
        }
        result.setPixels(row, 0, width, 0, y, width, 1)
    }
}

/** Write only the final RGB rows. The stream is lossless and cannot retain source pixels behind the mask. */
private suspend fun PDDocument.addRasterPage(bitmap: Bitmap, scale: Int) {
    val image = PDImageXObject(this)
    image.width = bitmap.width
    image.height = bitmap.height
    image.bitsPerComponent = 8
    image.colorSpace = PDDeviceRGB.INSTANCE
    val pixels = IntArray(bitmap.width)
    val rgb = ByteArray(bitmap.width * 3)
    val job = currentCoroutineContext()
    image.cosObject.createOutputStream(COSName.FLATE_DECODE).use { stream ->
        for (y in 0 until bitmap.height) {
            job.ensureActive()
            bitmap.getPixels(pixels, 0, pixels.size, 0, y, bitmap.width, 1)
            for ((x, pixel) in pixels.withIndex()) {
                rgb[x * 3] = Color.red(pixel).toByte()
                rgb[x * 3 + 1] = Color.green(pixel).toByte()
                rgb[x * 3 + 2] = Color.blue(pixel).toByte()
            }
            stream.write(rgb)
        }
    }
    val size = PDRectangle(bitmap.width.toFloat() / scale, bitmap.height.toFloat() / scale)
    val page = PDPage(size)
    addPage(page)
    PDPageContentStream(this, page).use { it.drawImage(image, 0f, 0f, size.width, size.height) }
}
