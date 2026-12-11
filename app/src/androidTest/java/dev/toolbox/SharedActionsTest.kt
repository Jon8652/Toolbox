package dev.toolbox

import androidx.test.ext.junit.runners.AndroidJUnit4
import dev.toolbox.ui.sharedActions
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class SharedActionsTest {
    @Test fun imageCompressionRequiresAKnownSupportedType() {
        val available = setOf("image", "image_adjust", "convert_image_pdf", "image_resize")
        assertEquals(available, sharedActions("image/jpeg", available).map { it.kind }.toSet())
        for (mime in listOf("image/webp", "image/gif", "image/*")) {
            val choices = sharedActions(mime, available)
            assertEquals(available - "image", choices.map { it.kind }.toSet())
            assertEquals("blur", choices.single { it.kind == "image_adjust" }.imageAdjustment)
        }
        assertTrue(sharedActions("image/svg+xml", available).isEmpty())
    }

    @Test fun mediaChoicesMatchContainerAndAvailableEngines() {
        val available = setOf("video_mute", "video_trim", "video_storyboard")
        assertEquals(available, sharedActions("video/mp4", available).map { it.kind }.toSet())
        for (mime in listOf("video/x-matroska", "video/*")) {
            assertEquals(available - "video_mute", sharedActions(mime, available).map { it.kind }.toSet())
        }
        assertEquals(listOf("video_storyboard"), sharedActions("video/mp4", setOf("video_storyboard")).map { it.kind })
        assertTrue(sharedActions("video/webm", available).isEmpty())
        assertTrue(sharedActions("audio/flac", emptySet()).isEmpty())
        assertEquals(listOf("audio_trim"), sharedActions("audio/*", setOf("audio_trim")).map { it.kind })
        assertTrue(sharedActions("application/zip", available).isEmpty())
    }
}
