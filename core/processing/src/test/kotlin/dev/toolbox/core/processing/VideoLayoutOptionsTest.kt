package dev.toolbox.core.processing

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Test

class VideoLayoutOptionsTest {
    @Test fun storyboardSettingsBoundTheSheetAndRequireAnExistingColumn() {
        val options = VideoOptions(VideoOperation.STORYBOARD)
        options.copy(frameCount = 2, columns = 1).validate()
        options.copy(frameCount = 12, columns = 4).validate()
        assertFalse(options.operation.requiresNativeMedia)
        for ((frames, cols) in listOf(1 to 1, 13 to 3, 2 to 3, 6 to 5, 6 to 0)) {
            assertThrows(IllegalArgumentException::class.java) { options.copy(frameCount = frames, columns = cols).validate() }
        }
    }

    @Test fun slideshowSettingsBoundSlideSizeCountAndHoldTime() {
        val options = VideoOptions(VideoOperation.SLIDESHOW)
        assertEquals(2, options.operation.minSources)
        assertEquals(16, options.operation.maxSources)
        options.copy(width = 1920, height = 1080, slideSeconds = 10).validate()
        options.copy(width = 32, height = 32, slideSeconds = 1).validate()
        listOf(options.copy(width = 33), options.copy(height = 10), options.copy(width = 1922),
            options.copy(width = 1920, height = 1920), options.copy(slideSeconds = 0), options.copy(slideSeconds = 11)
        ).forEach { assertThrows(IllegalArgumentException::class.java) { it.validate() } }
    }
}
