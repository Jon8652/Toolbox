package dev.toolbox.feature.image

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.ColorMatrix
import android.graphics.ColorMatrixColorFilter
import android.graphics.Paint
import android.graphics.Rect
import dev.toolbox.core.processing.ImageOperation
import dev.toolbox.core.processing.ImageOptions
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import kotlin.math.abs
import kotlin.math.pow
import kotlin.math.roundToInt

/** Adjusts the sampled preview pixels. The caller retains the source and owns the returned bitmap. */
suspend fun previewImageAdjustment(source: Bitmap, mode: String, amount: Float): Bitmap {
    require(source.width in 1..900 && source.height in 1..900) { "Use a preview no larger than 900 pixels per side." }
    val options = ImageOptions(ImageOperation.ADJUST, mode = mode, amount = amount)
    options.validate()
    var allocated: Bitmap? = null
    return try {
        withContext(Dispatchers.Default) {
            val out = Bitmap.createBitmap(source.width, source.height, Bitmap.Config.ARGB_8888)
            allocated = out
            adjustImage(options, source, out) {}
            currentCoroutineContext().ensureActive()
            out
        }
    } catch (failure: Throwable) {
        allocated?.recycle()
        throw failure
    }
}

internal suspend fun adjustImage(options: ImageOptions, source: Bitmap, out: Bitmap, progress: suspend (Int) -> Unit) {
    val strength = options.amount
    require(strength.isFinite()) { "Enter a finite adjustment amount." }
    if (options.operation == ImageOperation.CHROMA_KEY) {
        require(strength in 0f..1f) { "Choose a color tolerance from 0 to 1." }
        keyColor(source, out, editColor(options.color), (255f * strength).roundToInt(), progress)
        return
    }
    when (options.mode) {
        "blur" -> {
            require(strength in 1f..32f) { "Choose a blur radius of 1–32 pixels." }
            boxBlur(source, out, strength.roundToInt(), progress)
        }
        "sharpen" -> {
            require(strength in 0f..2f) { "Choose a sharpening amount from 0 to 2." }
            sharpen(source, out, strength, progress)
        }
        else -> {
            val matrix = ColorMatrix()
            if (options.mode == "saturation") {
                require(strength in 0f..2f) { "Choose a saturation from 0 to 2." }
                matrix.setSaturation(strength)
            } else {
                val (scale, offset) = when (options.mode) {
                    "brightness" -> {
                        require(strength in -1f..1f) { "Choose brightness from -1 to 1." }
                        1f to 255f * strength
                    }
                    "contrast" -> {
                        require(strength in 0f..2f) { "Choose contrast from 0 to 2." }
                        strength to 127.5f * (1f - strength)
                    }
                    "exposure" -> {
                        require(strength in -2f..2f) { "Choose exposure from -2 to 2 EV." }
                        2f.pow(strength) to 0f
                    }
                    else -> throw IllegalArgumentException("Choose a supported image adjustment.")
                }
                matrix.set(floatArrayOf(scale, 0f, 0f, 0f, offset, 0f, scale, 0f, 0f, offset,
                    0f, 0f, scale, 0f, offset, 0f, 0f, 0f, 1f, 0f))
            }
            val paint = Paint().apply { colorFilter = ColorMatrixColorFilter(matrix) }
            Canvas(out).drawBitmap(source, null, Rect(0, 0, out.width, out.height), paint)
        }
    }
}

private suspend fun keyColor(source: Bitmap, out: Bitmap, key: Int, tolerance: Int, progress: suspend (Int) -> Unit) {
    val job = currentCoroutineContext()
    val red = Color.red(key)
    val green = Color.green(key)
    val blue = Color.blue(key)
    val row = IntArray(source.width)
    for (y in 0 until source.height) {
        job.ensureActive()
        source.getPixels(row, 0, row.size, 0, y, row.size, 1)
        for (x in row.indices) {
            val p = row[x]
            if (abs(Color.red(p) - red) <= tolerance && abs(Color.green(p) - green) <= tolerance &&
                abs(Color.blue(p) - blue) <= tolerance) row[x] = Color.TRANSPARENT
        }
        out.setPixels(row, 0, row.size, 0, y, row.size, 1)
        imageRowProgress(y, source.height, progress)
    }
}

/** Unsharp mask with a five-sample, alpha-weighted low-pass estimate. Transparent neighbors have no color weight. */
private suspend fun sharpen(source: Bitmap, out: Bitmap, amount: Float, progress: suspend (Int) -> Unit) {
    val width = source.width
    val height = source.height
    val rows = Array(3) { IntArray(width) }
    val result = IntArray(width)
    val job = currentCoroutineContext()
    for (y in 0 until height) {
        job.ensureActive()
        for (i in 0..2) source.getPixels(rows[i], 0, width, 0, (y + i - 1).coerceIn(0, height - 1), width, 1)
        for (x in 0 until width) {
            val center = rows[1][x]
            val left = rows[1][(x - 1).coerceAtLeast(0)]
            val right = rows[1][(x + 1).coerceAtMost(width - 1)]
            val top = rows[0][x]
            val bottom = rows[2][x]
            val alpha = Color.alpha(center)
            val weights = Color.alpha(left) + Color.alpha(right) + Color.alpha(top) + Color.alpha(bottom) + alpha
            fun channel(shift: Int): Int {
                fun weighted(color: Int) = ((color ushr shift) and 255) * Color.alpha(color)
                val value = (center ushr shift) and 255
                val average = (weighted(center) + weighted(left) + weighted(right) + weighted(top) + weighted(bottom)).toFloat() / weights
                return (value + amount * (value - average)).roundToInt().coerceIn(0, 255)
            }
            result[x] = if (alpha == 0) Color.TRANSPARENT else Color.argb(alpha, channel(16), channel(8), channel(0))
        }
        out.setPixels(result, 0, width, 0, y, width, 1)
        imageRowProgress(y, height, progress)
    }
}

/** Sliding box sums use O(width) scratch. Accumulate colors times alpha to avoid fringes on transparent artwork. */
private suspend fun boxBlur(source: Bitmap, out: Bitmap, radius: Int, progress: suspend (Int) -> Unit) {
    val w = source.width
    val h = source.height
    val totals = IntArray(w * 4)
    val input = IntArray(w)
    val output = IntArray(w)
    val job = currentCoroutineContext()
    fun accumulateRow(y: Int, direction: Int) {
        job.ensureActive()
        source.getPixels(input, 0, w, 0, y, w, 1)
        var alpha = 0
        var red = 0
        var green = 0
        var blue = 0
        fun add(pixel: Int, sign: Int) {
            val a = Color.alpha(pixel) * sign
            alpha += a
            red += a * Color.red(pixel)
            green += a * Color.green(pixel)
            blue += a * Color.blue(pixel)
        }
        for (x in 0..minOf(radius, w - 1)) add(input[x], 1)
        for (x in 0 until w) {
            val offset = x * 4
            totals[offset] += direction * alpha
            totals[offset + 1] += direction * red
            totals[offset + 2] += direction * green
            totals[offset + 3] += direction * blue
            if (x >= radius) add(input[x - radius], -1)
            if (x + radius + 1 < w) add(input[x + radius + 1], 1)
        }
    }
    for (y in 0..minOf(radius, h - 1)) accumulateRow(y, 1)
    for (y in 0 until h) {
        job.ensureActive()
        val rows = minOf(y + radius, h - 1) - maxOf(0, y - radius) + 1
        for (x in 0 until w) {
            val n = rows * (minOf(x + radius, w - 1) - maxOf(0, x - radius) + 1)
            val i = x * 4
            val a = totals[i]
            output[x] = if (a == 0) Color.TRANSPARENT else Color.argb((a + n / 2) / n,
                (totals[i + 1] + a / 2) / a, (totals[i + 2] + a / 2) / a, (totals[i + 3] + a / 2) / a)
        }
        out.setPixels(output, 0, w, 0, y, w, 1)
        if (y >= radius) accumulateRow(y - radius, -1)
        if (y + radius + 1 < h) accumulateRow(y + radius + 1, 1)
        imageRowProgress(y, h, progress)
    }
}
