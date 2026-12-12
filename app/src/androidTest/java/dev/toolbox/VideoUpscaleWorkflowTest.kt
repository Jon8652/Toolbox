package dev.toolbox

import android.content.Context
import android.media.MediaMetadataRetriever
import android.net.Uri
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollToNode
import dev.toolbox.core.processing.VideoOperation
import dev.toolbox.ui.SettingsModel
import java.util.UUID
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class VideoUpscaleWorkflowTest : DocumentWorkflowFixture() {
    @Test fun optInSurvivesRecreationAndExportsDoubleSizeMp4() {
        val store = context.getSharedPreferences("toolbox_tool_preferences", Context.MODE_PRIVATE)
        val key = "experimental_video_upscale"
        val previous = store.all[key] as? Boolean
        val name = "Upscale-source-${UUID.randomUUID()}.mp4"
        val source = fixture(name, "video/mp4") { output ->
            instrumentation.context.assets.open("Shared-chart.mp4").use { it.copyTo(output) }
        }
        try {
            store.edit().remove(key).commit()
            val video = VideoOperation.UPSCALE
            assertFalse(SettingsModel(context).state.value.enabledTool(video.kind))
            compose.onNodeWithText("Settings").performClick()
            click("Video upscaling")
            compose.activityRule.scenario.recreate()
            assertTrue(SettingsModel(context).state.value.enabledTool(video.kind))
            compose.onNodeWithText("Tools").performClick()
            choose("All video tools", video.title, "Choose video", name)
            compose.onNode(page).performScrollToNode(hasText("96 × 64 → 192 × 128 px"))
            val job = save("Save MP4…", "Upscale-output-${UUID.randomUUID()}.mp4", video.kind)
            val target = Uri.parse(job.output)
            try {
                MediaMetadataRetriever().use { media ->
                    media.setDataSource(context, target)
                    assertEquals("192", media.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_WIDTH))
                    assertEquals("128", media.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_HEIGHT))
                    // The container includes up to one frame of padding from the 48 kHz AAC encoder.
                    val durationMs = requireNotNull(media.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)).toLong()
                    assertTrue("Unexpected container duration: $durationMs ms", durationMs in 2_000L..2_022L)
                }
            } finally { deleteTestOutput(resolver, target) }
            compose.onNodeWithText("Settings").performClick()
            click("Video upscaling")
            assertFalse(SettingsModel(context).state.value.enabledTool(video.kind))
        } finally {
            if (previous == null) store.edit().remove(key).commit() else store.edit().putBoolean(key, previous).commit()
            resolver.delete(source, null, null)
        }
    }
}
