package dev.toolbox.core.processing

import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Test

class BatchImageOptionsTest {
    @Test fun compressionUsesJpegAtTheSelectedQualityForEveryInput() {
        val batch = ImageOptions(ImageOperation.BATCH, mode = "compress", quality = 62)
        batch.validate()
        assertEquals("application/zip", batch.outputMime())
        val image = batch.batchOptions()
        assertEquals(ImageOperation.CONVERT, image.operation)
        assertEquals("image/jpeg", image.outputMime())
        assertEquals(62, image.quality)
        assertThrows(IllegalArgumentException::class.java) { batch.copy(quality = 101).validate() }
    }
}
