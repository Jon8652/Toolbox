package dev.toolbox.feature.image

import dev.toolbox.core.processing.ImageOperation
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

class ImageSamplingTest {
    @Test fun resizeSuggestionsRespectDisplayAspectAndBothOutputBudgets() {
        for (op in listOf(ImageOperation.RESIZE, ImageOperation.BATCH)) {
            assertEquals(53 to 71, suggestImageDimensions(op, 53, 71, 4, 2, 64L shl 20))
            val (width, height) = suggestImageDimensions(op, 12000, 9000, 4, 2, 64L shl 20)
            assertTrue(kotlin.math.abs(width * 3 - height * 4) <= 4)
            assertEquals(1, imageSampleSize(width, height, 64L shl 20))
            assertTrue(width.toLong() * height <= 8_000_000)
            assertEquals(8192 to 1, suggestImageDimensions(op, Int.MAX_VALUE, 1, 1, 1, 256L shl 20))
        }
    }

    @Test fun gridSuggestionsAccountForPartialRowsPanoramasAndMinimumTileSizes() {
        for (op in listOf(ImageOperation.COLLAGE, ImageOperation.CONTACT_SHEET)) {
            assertEquals(32 to 64, suggestImageDimensions(op, 4, 8, 3, 2, 128L shl 20))
            assertEquals(32 to 512, suggestImageDimensions(op, 1, Int.MAX_VALUE, 16, 1, 128L shl 20))
            for (cols in 1..8) for (count in 1..16) {
                val usedCols = minOf(count, cols)
                val rows = (count + usedCols - 1) / usedCols
                val (width, height) = suggestImageDimensions(op, 6000, 4000, count, cols, 48L shl 20)
                assertTrue(width in 32..1024 && height in 32..1024)
                assertTrue(rows * height <= 8192 && usedCols * width <= 8192)
                assertTrue(usedCols.toLong() * rows * width * height <= gridPixelBudget(48L shl 20))
            }
        }
    }
    @Test fun retainsDimensionsWhenTheyFit() {
        assertEquals(1, imageSampleSize(1920, 1080, 256L shl 20))
    }

    @Test fun bothRastersFitTheHeapBudget() {
        assertEquals(4, imageSampleSize(6000, 4000, 128L shl 20))
    }

    @Test fun constrainsNarrowPanoramasAndHandlesExtremeHeaders() {
        assertEquals(2, imageSampleSize(8193, 1, 256L shl 20))
        assertEquals(1 shl 20, imageSampleSize(Int.MAX_VALUE, Int.MAX_VALUE, 256L shl 20))
        assertThrows(IllegalArgumentException::class.java) { imageSampleSize(-1, 24, 256L shl 20) }
    }
}
