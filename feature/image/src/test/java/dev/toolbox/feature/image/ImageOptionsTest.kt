package dev.toolbox.feature.image

import dev.toolbox.core.processing.ImageOperation
import dev.toolbox.core.processing.ImageOptions
import org.junit.Assert.assertThrows
import org.junit.Test

class ImageOptionsTest {
    @Test fun rejectsInvalidDimensionsRegionsRotationsAndCodecs() {
        for (invalid in listOf(
            ImageOptions(ImageOperation.RESIZE, width = 8000, height = 8000),
            ImageOptions(ImageOperation.RESIZE, width = -1, height = 1),
            ImageOptions(ImageOperation.ROTATE, degrees = 45), ImageOptions(ImageOperation.FLIP, axis = ""),
            ImageOptions(ImageOperation.CONVERT, format = "unknown"), ImageOptions(ImageOperation.CONVERT, quality = 101),
            ImageOptions(ImageOperation.CROP, region = listOf(0f, Float.NaN, 1f, 1f)),
            ImageOptions(ImageOperation.CROP, region = listOf(1f, 0f, 0.5f, 1f))
        )) assertThrows(IllegalArgumentException::class.java) { invalid.validate() }
    }
}
