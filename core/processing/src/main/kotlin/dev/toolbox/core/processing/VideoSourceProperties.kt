package dev.toolbox.core.processing

import kotlin.math.roundToInt
import kotlin.math.sqrt

private const val MAX_OUTPUT_PIXELS = 2_100_000

/** Exact 2× in display coordinates. Check before multiplying to keep even very large metadata safe. */
fun upscaledVideoSize(width: Int, height: Int): Pair<Int, Int> {
    require(width in 2..1024 && height in 2..1024 && width * height <= MAX_OUTPUT_PIXELS / 4) {
        "At 2×, this video exceeds the output limit of 2,048 pixels per side or 2.1 MP."
    }
    return width * 2 to height * 2
}

/** Width and height are measured after applying the picture track's display rotation. */
data class VideoSourceProperties(val width: Int, val height: Int, val pictureKbps: Int) {
    val encoderKbps get() = pictureKbps.coerceIn(64, 20_000)

    val compressionKbps: Int get() {
        val size = compressionSize(width, height)
        val areaRatio = if (size == null) 1.0 else size.first.toDouble() * size.second / width / height
        return (pictureKbps * 0.6 * areaRatio).roundToInt().coerceIn(64, 20_000)
    }
}

/** Prefer the picture track's rate. A container estimate includes any unreported audio and overhead. */
fun estimatePictureKbps(
    width: Int, height: Int, fps: Int, videoBitsPerSecond: Long = 0,
    bytes: Long = -1, durationMs: Long = 0, audioBitsPerSecond: Long = 0,
): Int {
    val containerKbps = if (bytes > 0 && durationMs > 0) bytes.toDouble() * 8 / durationMs else 0.0
    val pictureKbps = containerKbps - audioBitsPerSecond.coerceAtLeast(0) / 1000.0
    val rate = when {
        videoBitsPerSecond > 0 -> videoBitsPerSecond / 1000.0
        pictureKbps > 0 -> pictureKbps
        else -> width.toDouble() * height * fps.coerceIn(1, 60) * 0.1 / 1000
    }
    return rate.roundToInt().coerceAtLeast(1)
}

/** Even output bounds shared by the encoder and the selected file's compression estimate. */
fun compressionSize(width: Int, height: Int): Pair<Int, Int>? {
    if (maxOf(width, height) <= 2048 && width.toLong() * height <= MAX_OUTPUT_PIXELS) return null
    val scale = minOf(1920.0 / maxOf(width, height), 1080.0 / minOf(width, height))
    return maxOf(2, (width * scale).toInt() and -2) to maxOf(2, (height * scale).toInt() and -2)
}

/** Preserve aspect within the encoder's side and area limits, rounding down for YUV 4:2:0. */
fun defaultVideoDimensions(width: Int, height: Int, slideshow: Boolean = false): Pair<Int, Int> {
    require(width > 0 && height > 0)
    val maxSide = if (slideshow) 1920 else 2048
    val minSide = if (slideshow) 32 else 2
    val scale = minOf(1.0, maxSide.toDouble() / maxOf(width, height),
        sqrt(MAX_OUTPUT_PIXELS / (width.toDouble() * height)))
    return maxOf(minSide, (width * scale).toInt() and -2) to maxOf(minSide, (height * scale).toInt() and -2)
}
