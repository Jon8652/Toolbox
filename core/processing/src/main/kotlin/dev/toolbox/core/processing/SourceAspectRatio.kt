package dev.toolbox.core.processing

/** Ratio of the original display-oriented pixels, before any size limits or rounding. */
data class SourceAspectRatio(val width: Int, val height: Int) {
    init { require(width > 0 && height > 0) }

    fun widthForHeight(pixels: Int, step: Int = 1): Int? = scale(pixels, width, height, step)
    fun heightForWidth(pixels: Int, step: Int = 1): Int? = scale(pixels, height, width, step)

    private fun scale(pixels: Int, numerator: Int, denominator: Int, step: Int): Int? {
        require(step == 1 || step == 2)
        if (pixels <= 0) return null
        // Round directly to a representable pixel count, including even-only video encoders.
        val divisor = denominator.toLong() * step
        val units = (pixels.toLong() * numerator + divisor / 2) / divisor
        val result = units.coerceAtLeast(1) * step
        return result.takeIf { it <= Int.MAX_VALUE }?.toInt()
    }
}
