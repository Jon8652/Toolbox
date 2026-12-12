package dev.toolbox

import androidx.test.ext.junit.runners.AndroidJUnit4
import dev.toolbox.ui.sharedActions
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class SharedActionsTest {
    @Test fun separateExportsAcceptUpToSixteenOfOneFamilyAndRespectEngineAvailability() {
        val video = setOf("video_compress", "convert_video_format")
        val audio = setOf("audio_compress", "convert_audio_format")
        val kinds = video + audio + setOf("video_merge", "audio_mix", "audio_merge")
        for ((mime, expected) in listOf("video/mp4" to video, "audio/wav" to audio)) {
            for (count in listOf(2, 8, 9, 16)) {
                val actions = sharedActions(List(count) { mime }, kinds)
                assertEquals(expected, actions.filter { it.batch != null }.map { it.kind }.toSet())
                if (count > 8) assertTrue(actions.all { it.batch != null })
            }
            assertTrue(sharedActions(List(17) { mime }, kinds).isEmpty())
            assertTrue(sharedActions(listOf(mime), kinds).none { it.batch != null })
            assertTrue(sharedActions(listOf(mime, mime), kinds - expected).none { it.batch != null })
        }
        assertTrue(sharedActions(listOf("video/mp4", "audio/wav"), kinds).isEmpty())
    }
    @Test fun multipleFilesOfferOnlyCompatibleActionsWithinEachEditorsLimit() {
        val photos = listOf("image_batch", "image_collage", "convert_image_pdf")
        val available = (photos + "pdf").toSet()
        for (count in listOf(2, 16)) {
            val types = List(count) { if (it % 2 == 0) "image/jpeg" else "image/png" }
            val actions = sharedActions(types, available)
            assertEquals(photos, actions.map { it.kind })
            assertEquals("compress", actions.first().imageMode)
        }
        for (count in listOf(2, 32)) {
            assertEquals(listOf("pdf"), sharedActions(List(count) { "application/pdf" }, available).map { it.kind })
        }
        assertTrue(sharedActions(List(17) { "image/jpeg" }, available).isEmpty())
        assertTrue(sharedActions(List(33) { "application/pdf" }, available).isEmpty())
        assertTrue(sharedActions(listOf("image/jpeg", "application/pdf"), available).isEmpty())
        assertTrue(sharedActions(listOf("image/jpeg", "image/svg+xml"), available).isEmpty())
        assertTrue(sharedActions(emptyList(), available).isEmpty())
    }

    @Test fun multipleVideosOfferMergeWithinTheEditorLimit() {
        val available = setOf("video_merge", "video_trim", "audio_merge")
        for (count in listOf(2, 8)) {
            val types = List(count) { if (it % 2 == 0) "video/mp4" else "video/x-matroska" }
            assertEquals(listOf("video_merge"), sharedActions(types, available).map { it.kind })
        }
        assertEquals(listOf("video_merge"), sharedActions(listOf("video/*", "video/mp4"), available).map { it.kind })
        assertTrue(sharedActions(List(9) { "video/mp4" }, available).isEmpty())
        assertTrue(sharedActions(listOf("video/mp4", "video/webm"), available).isEmpty())
        assertTrue(sharedActions(listOf("video/mp4", "audio/mp4"), available).isEmpty())
        assertTrue(sharedActions(List(2) { "video/mp4" }, available - "video_merge").isEmpty())
    }

    @Test fun multipleAudioFilesOfferAvailableMergeAndMixWithinTheEditorLimit() {
        val audio = listOf("audio_merge", "audio_mix")
        val available = (audio + listOf("audio_trim", "video_merge")).toSet()
        val formats = listOf("audio/mpeg", "audio/flac", "audio/x-wav", "audio/mp4", "audio/ogg", "audio/aac", "audio/*", "audio/wav")
        for (count in listOf(2, 8)) {
            assertEquals(audio, sharedActions(formats.take(count), available).map { it.kind })
        }
        for (kind in audio) {
            assertEquals(listOf(kind), sharedActions(formats, setOf(kind)).map { it.kind })
        }
        assertTrue(sharedActions(formats + "audio/mpeg", available).isEmpty())
        assertTrue(sharedActions(listOf("audio/mpeg", "audio/opus"), available).isEmpty())
        assertTrue(sharedActions(listOf("audio/wav", "application/pdf"), available).isEmpty())
        assertTrue(sharedActions(formats, emptySet()).isEmpty())
    }

    @Test fun imageCompressionRequiresAKnownSupportedType() {
        val available = setOf("image", "image_adjust", "convert_image_pdf", "image_resize", "image_upscale")
        assertEquals(available, sharedActions(listOf("image/jpeg"), available).map { it.kind }.toSet())
        for (mime in listOf("image/webp", "image/gif", "image/*")) {
            val choices = sharedActions(listOf(mime), available)
            assertEquals(available - "image", choices.map { it.kind }.toSet())
            assertEquals("blur", choices.single { it.kind == "image_adjust" }.imageMode)
        }
        assertTrue(sharedActions(listOf("image/svg+xml"), available).isEmpty())
    }

    @Test fun mediaChoicesMatchContainerAndAvailableEngines() {
        val available = setOf("video_mute", "video_trim", "video_storyboard")
        assertEquals(available, sharedActions(listOf("video/mp4"), available).map { it.kind }.toSet())
        for (mime in listOf("video/x-matroska", "video/*")) {
            assertEquals(available - "video_mute", sharedActions(listOf(mime), available).map { it.kind }.toSet())
        }
        assertEquals(listOf("video_storyboard"), sharedActions(listOf("video/mp4"), setOf("video_storyboard")).map { it.kind })
        assertTrue(sharedActions(listOf("video/webm"), available).isEmpty())
        assertTrue(sharedActions(listOf("audio/flac"), emptySet()).isEmpty())
        assertEquals(listOf("audio_trim"), sharedActions(listOf("audio/*"), setOf("audio_trim")).map { it.kind })
        assertTrue(sharedActions(listOf("application/zip"), available).isEmpty())
    }
}
