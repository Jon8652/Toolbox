package dev.toolbox.feature.image

import android.graphics.Bitmap
import android.graphics.Color
import dev.toolbox.core.processing.ImageOperation
import dev.toolbox.core.processing.ImageOptions
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import java.io.File
import java.io.FilterOutputStream
import java.io.IOException
import java.util.Locale
import kotlin.math.floor

internal suspend fun processImageEdit(
    options: ImageOptions, input: File, output: File, progress: suspend (Int) -> Unit,
) {
    val task = currentCoroutineContext()
    val image = decodeEditableImage(input)
    var result: Bitmap? = null
    try {
        progress(15)
        task.ensureActive()
        when (options.operation) {
            ImageOperation.COLOR_PICKER, ImageOperation.INFO, ImageOperation.HISTOGRAM ->
                writeImageReport(options, image, input, output, progress)
            else -> {
                val projection = if (options.operation == ImageOperation.SCAN || options.operation == ImageOperation.PERSPECTIVE) {
                    perspectiveGeometry(options.points, image)
                } else null
                val dimensions = projection?.size ?: (image.width to image.height)
                require(imageSampleSize(dimensions.first, dimensions.second, Runtime.getRuntime().maxMemory()) == 1) {
                    "The corrected image exceeds the device’s full-resolution budget."
                }
                val bitmap = Bitmap.createBitmap(dimensions.first, dimensions.second, Bitmap.Config.ARGB_8888)
                result = bitmap
                when (options.operation) {
                    ImageOperation.ADJUST, ImageOperation.CHROMA_KEY -> adjustImage(options, image, bitmap, progress)
                    else -> drawImageEdit(options, image, bitmap, projection)
                }
                task.ensureActive()
                progress(90)
                output.outputStream().buffered().use { stream ->
                    val cancellable = object : FilterOutputStream(stream) {
                        override fun write(value: Int) { task.ensureActive(); out.write(value) }
                        override fun write(bytes: ByteArray, offset: Int, length: Int) { task.ensureActive(); out.write(bytes, offset, length) }
                    }
                    if (!bitmap.compress(Bitmap.CompressFormat.PNG, 100, cancellable)) throw IOException("Could not encode the edited PNG.")
                }
            }
        }
    } finally {
        result?.recycle()
        image.recycle()
    }
}

internal fun editColor(spec: String): Int {
    require(spec.matches(Regex("#[0-9a-fA-F]{6}"))) { "Use an RGB color in #RRGGBB format." }
    return Color.parseColor(spec)
}

/** Keep history writes and recompositions bounded even for very tall images. */
internal suspend fun imageRowProgress(row: Int, height: Int, progress: suspend (Int) -> Unit) {
    if ((row + 1) * 70 / height != row * 70 / height) progress(15 + (row + 1) * 70 / height)
}

private suspend fun writeImageReport(options: ImageOptions, image: Bitmap, input: File, output: File, progress: suspend (Int) -> Unit) {
    output.bufferedWriter(Charsets.UTF_8).use { writer ->
        when (options.operation) {
            ImageOperation.INFO -> {
                writer.appendLine("Source format\t${stillFormat(input).uppercase(Locale.ROOT)}")
                writer.appendLine("Width (display pixels)\t${image.width}")
                writer.appendLine("Height (display pixels)\t${image.height}")
                writer.appendLine("Pixels\t${image.width.toLong() * image.height}")
                writer.appendLine("Source bytes\t${input.length()}")
                writer.appendLine("Decoded color space\tsRGB")
                writer.appendLine("Decoded alpha channel\t${if (image.hasAlpha()) "Yes" else "No"}")
            }
            ImageOperation.COLOR_PICKER -> {
                val point = editPoints(options.points, 1, 1).single()
                val x = floor(point.x * image.width).toInt().coerceAtMost(image.width - 1)
                val y = floor(point.y * image.height).toInt().coerceAtMost(image.height - 1)
                val color = image.getPixel(x, y)
                writer.appendLine("Pixel (x,y)\t$x,$y")
                val rgba = listOf(Color.red(color), Color.green(color), Color.blue(color), Color.alpha(color))
                writer.appendLine("sRGB #RRGGBBAA\t#${rgba.joinToString("") { String.format(Locale.ROOT, "%02X", it) }}")
                writer.appendLine("R,G,B,A\t${rgba.joinToString(",")}")
            }
            ImageOperation.HISTOGRAM -> {
                val bins = Array(4) { IntArray(256) }
                val row = IntArray(image.width)
                val job = currentCoroutineContext()
                for (y in 0 until image.height) {
                    job.ensureActive()
                    image.getPixels(row, 0, row.size, 0, y, row.size, 1)
                    for (pixel in row) {
                        bins[0][Color.red(pixel)]++
                        bins[1][Color.green(pixel)]++
                        bins[2][Color.blue(pixel)]++
                        bins[3][Color.alpha(pixel)]++
                    }
                    imageRowProgress(y, image.height, progress)
                }
                writer.appendLine("Level\tRed\tGreen\tBlue\tAlpha")
                for (level in 0..255) writer.appendLine("$level\t${bins[0][level]}\t${bins[1][level]}\t${bins[2][level]}\t${bins[3][level]}")
            }
            else -> error("Unknown image report.")
        }
    }
}
