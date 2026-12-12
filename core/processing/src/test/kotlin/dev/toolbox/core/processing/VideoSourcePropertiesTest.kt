package dev.toolbox.core.processing

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class VideoSourcePropertiesTest {
    @Test fun experimentalUpscaleHonorsExactFactorAndEncoderLimits() {
        assertEquals(1920 to 1080, upscaledVideoSize(960, 540))
        assertEquals(1080 to 1920, upscaledVideoSize(540, 960))
        assertEquals(194 to 130, upscaledVideoSize(97, 65))
        for ((width, height) in listOf(1024 to 1024, 1025 to 64, Int.MAX_VALUE to 2)) {
            assertTrue(runCatching { upscaledVideoSize(width, height) }.exceptionOrNull() is IllegalArgumentException)
        }
    }

    @Test fun pictureTrackRateWinsOverContainerAndKnownAudioIsExcludedFromEstimate() {
        assertEquals(5500, estimatePictureKbps(640, 480, 30, 5_500_000, 1_000_000, 1000, 128_000))
        assertEquals(7872, estimatePictureKbps(640, 480, 30, 0, 1_000_000, 1000, 128_000))
        assertEquals(6221, estimatePictureKbps(1920, 1080, 30))
        assertEquals(6221, estimatePictureKbps(1920, 1080, 30, 0, -1, 1000, 128_000))
    }

    @Test fun compressorAccountsForItsDownsampleAndClampsOnlyTheFinalRate() {
        val hd = VideoSourceProperties(1920, 1080, 10_000)
        assertEquals(10_000, hd.encoderKbps)
        assertEquals(6_000, hd.compressionKbps)
        assertEquals(6_000, VideoSourceProperties(2160, 3840, 40_000).compressionKbps)
        assertEquals(20_000, hd.copy(pictureKbps = 50_000).compressionKbps)
        assertEquals(64, hd.copy(pictureKbps = 20).compressionKbps)
    }

    @Test fun sourceDimensionsAreKeptWhenSupportedAndLargerPortraitsFitWithinTheEncoder() {
        assertEquals(96 to 64, defaultVideoDimensions(97, 65))
        assertEquals(1080 to 1920, defaultVideoDimensions(1080, 1920))
        assertEquals(1080 to 1920, defaultVideoDimensions(2160, 3840, slideshow = true))
        assertEquals(32 to 1920, defaultVideoDimensions(5, 4096, slideshow = true))
        val (w, h) = defaultVideoDimensions(8000, 8000)
        assertTrue(w == h && w * h <= 2_100_000 && w % 2 == 0)
    }
}
