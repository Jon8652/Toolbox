package dev.toolbox.feature.image

import dev.toolbox.core.processing.ImageOperation
import kotlin.math.sqrt

private fun editingPixelBudget(heapBytes: Long) = (minOf(heapBytes / 4, 64L * 1024 * 1024) / 8).coerceAtLeast(1)

internal fun gridPixelBudget(heapBytes: Long) = minOf(8_000_000L, heapBytes / 20)

/** Only the display-oriented source and a small output strip reside in memory. EXIF orientation may temporarily require a second source bitmap. */
fun upscaledImageDimensions(width: Int, height: Int, scale: Int, heapBytes: Long = Runtime.getRuntime().maxMemory()): Pair<Int, Int> {
    require(width > 0 && height > 0 && scale in 2..4) { "Choose a readable image and a 2×, 3× or 4× enlargement." }
    val outWidth = width.toLong() * scale
    val outHeight = height.toLong() * scale
    require(outWidth <= 32_768 && outHeight <= 32_768 && outWidth * outHeight <= 64_000_000) {
        "Choose a smaller image or scale. The output can be up to 64 megapixels and 32,768 pixels per side."
    }
    require(width.toLong() * height <= heapBytes / 16) { "Choose a smaller source image for this device’s memory budget." }
    return outWidth.toInt() to outHeight.toInt()
}

/**
 * Reserve space for both ARGB_8888 bitmaps used by orientation/matte composition.
 * Check dimensions before multiplication to keep extreme headers within Long range.
 */
internal fun imageSampleSize(width: Int, height: Int, heapBytes: Long): Int {
    require(width > 0 && height > 0) { "Invalid image dimensions." }
    val pixelBudget = editingPixelBudget(heapBytes)
    var sample = 1
    while (true) {
        val w = (width.toLong() + sample - 1) / sample
        val h = (height.toLong() + sample - 1) / sample
        if (w <= 8192 && h <= 8192 && w * h <= pixelBudget) return sample
        require(sample <= Int.MAX_VALUE / 2) { "Image dimensions exceed decoder limits." }
        sample *= 2
    }
}

/** Fit the display dimensions to the operation's actual output allocation, including empty grid cells. */
fun suggestImageDimensions(
    operation: ImageOperation, width: Int, height: Int, inputCount: Int, columns: Int,
    heapBytes: Long = Runtime.getRuntime().maxMemory(),
): Pair<Int, Int> {
    require(width > 0 && height > 0)
    val grid = operation == ImageOperation.COLLAGE || operation == ImageOperation.CONTACT_SHEET
    val count = if (grid) inputCount.coerceIn(1, operation.maxInputs) else 1
    val cols = if (grid) columns.coerceIn(1, minOf(count, 8)) else 1
    val rows = (count + cols - 1) / cols
    val pixels = if (grid) gridPixelBudget(heapBytes) / (cols * rows) else minOf(8_000_000L, editingPixelBudget(heapBytes))
    val minSide = if (grid) 32 else 1
    val maxSide = if (grid) 1024 else 8192
    val maxWidth = minOf(maxSide.toLong(), (8192 / cols).toLong(), pixels / minSide).toInt()
    val maxHeight = minOf(maxSide.toLong(), (8192 / rows).toLong(), pixels / minSide).toInt()
    val preferredScale = maxOf(1.0, minSide.toDouble() / minOf(width, height))
    val scale = minOf(preferredScale, maxWidth.toDouble() / width, maxHeight.toDouble() / height,
        sqrt(pixels.toDouble() / (width.toDouble() * height)))
    return (width * scale).toInt().coerceIn(minSide, maxWidth) to
        (height * scale).toInt().coerceIn(minSide, maxHeight)
}
