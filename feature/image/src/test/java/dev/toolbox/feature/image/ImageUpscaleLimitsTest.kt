package dev.toolbox.feature.image

import dev.toolbox.core.processing.ImageOperation
import dev.toolbox.core.processing.ImageOptions
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Test

class ImageUpscaleLimitsTest {
    @Test fun boundsOutputPixelsSidesAndSourceMemoryBeforeMultiplying() {
        assertEquals(8000 to 8000, upscaledImageDimensions(4000, 4000, 2, 256_000_000))
        assertEquals(32_768 to 2, upscaledImageDimensions(16_384, 1, 2, 256_000_000))
        for ((width, height) in listOf(4001 to 4000, 16_385 to 1, Int.MAX_VALUE to Int.MAX_VALUE, -1 to 2)) {
            assertThrows(IllegalArgumentException::class.java) { upscaledImageDimensions(width, height, 2, Long.MAX_VALUE) }
        }
        assertThrows(IllegalArgumentException::class.java) { upscaledImageDimensions(4000, 4000, 2, 255_999_999) }
    }

    @Test fun acceptsOnlyIntegralSupportedFactorsAndFilters() {
        val options = ImageOptions(ImageOperation.UPSCALE, amount = 2f, mode = "smooth")
        for (factor in 2..4) for (mode in listOf("smooth", "pixel")) {
            options.copy(amount = factor.toFloat(), mode = mode).validate()
        }
        for (amount in listOf(0f, 1f, 2.5f, 5f, Float.NaN)) {
            assertThrows(IllegalArgumentException::class.java) { options.copy(amount = amount).validate() }
        }
        assertThrows(IllegalArgumentException::class.java) { options.copy(mode = "unknown").validate() }
    }
}
