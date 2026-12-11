package dev.toolbox

import android.media.MediaMetadataRetriever
import android.net.Uri
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertIsOn
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.test.performTextReplacement
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.filters.SdkSuppress
import dev.toolbox.core.processing.VideoOperation
import java.util.UUID
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
@SdkSuppress(minSdkVersion = 29)
class VideoDefaultsWorkflowTest : DocumentWorkflowFixture() {
    private val sources = mutableListOf<Uri>()
    private var result: Uri? = null

    @After fun clean() {
        result?.let { deleteTestOutput(resolver, it) }
        sources.forEach { resolver.delete(it, null, null) }
    }

    private fun makeVideo(asset: String): String {
        val name = "Video-${UUID.randomUUID().toString().take(8)}.mp4"
        sources += fixture(name, "video/mp4") { output ->
            instrumentation.context.assets.open(asset).use { it.copyTo(output) }
        }
        return name
    }

    private fun expectField(label: String, value: String) {
        val field = hasSetTextAction() and hasText(label)
        compose.onNode(page).performScrollToNode(field)
        compose.waitUntil(10_000) { compose.onAllNodes(field and hasText(value)).fetchSemanticsNodes().size == 1 }
    }

    @Test fun selectionAndReplacementUpdateUntouchedDimensionsAndExportTheVisibleValues() {
        val portrait = makeVideo("convert-blue.mp4")
        val landscape = makeVideo("defaults-landscape.mp4")
        choose("All video tools", VideoOperation.RESOLUTION.title, "Choose video", portrait)
        expectField("Width (px)", "64")
        expectField("Height (px)", "96")
        click("Lock aspect ratio")
        val width = hasSetTextAction() and hasText("Width (px)")
        compose.onNode(page).performScrollToNode(width)
        compose.onNode(width).performTextReplacement("50")
        click("Replace video")
        selectFromDownloads(device, landscape)
        expectField("Height (px)", "48")
        compose.activityRule.scenario.recreate()
        expectField("Width (px)", "50")
        expectField("Height (px)", "48")
        val dest = Uri.parse(save("Save MP4…", "Resize-${UUID.randomUUID()}.mp4", VideoOperation.RESOLUTION.kind).output)
        result = dest
        val reader = MediaMetadataRetriever()
        try {
            reader.setDataSource(context, dest)
            assertEquals("50", reader.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_WIDTH))
            assertEquals("48", reader.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_HEIGHT))
        } finally { reader.release() }
    }

    @Test fun compressInitializesItsEditableBitrateFromThePickedVideo() {
        val portrait = makeVideo("convert-blue.mp4")
        choose("All video tools", VideoOperation.COMPRESS.title, "Choose video", portrait)
        expectField("Video bitrate (kb/s)", "64")
        val field = hasSetTextAction() and hasText("Video bitrate (kb/s)")
        compose.onNode(field).performTextReplacement("900")
        expectField("Video bitrate (kb/s)", "900")
        val job = save("Save MP4…", "Compress-${UUID.randomUUID()}.mp4", VideoOperation.COMPRESS.kind)
        result = Uri.parse(job.output)
        assertEquals(900, JSONObject(checkNotNull(job.optionsJson)).getInt("bitrateKbps"))
    }

    @Test fun lockedResolutionRoundsBothDirectionsAndUsesTheNewVideosAspect() {
        val portrait = makeVideo("convert-blue.mp4")
        val landscape = makeVideo("defaults-landscape.mp4")
        choose("All video tools", VideoOperation.RESOLUTION.title, "Choose video", portrait)
        expectField("Width (px)", "64")
        val lock = hasText("Lock aspect ratio")
        compose.onNode(page).performScrollToNode(lock)
        compose.onNode(lock).assertIsOn()
        fun edit(label: String, value: String) {
            val field = hasSetTextAction() and hasText(label)
            compose.onNode(page).performScrollToNode(field)
            compose.onNode(field).performTextReplacement(value)
        }
        edit("Width (px)", "51")
        saveButton("Save MP4…").assertIsNotEnabled()
        edit("Width (px)", "50")
        expectField("Height (px)", "76")
        edit("Height (px)", "46")
        expectField("Width (px)", "30")
        click("Replace video")
        selectFromDownloads(device, landscape)
        expectField("Width (px)", "62")
        compose.activityRule.scenario.recreate()
        expectField("Width (px)", "62")
        expectField("Height (px)", "46")
        val job = save("Save MP4…", "Aspect-${UUID.randomUUID()}.mp4", VideoOperation.RESOLUTION.kind)
        val uri = Uri.parse(job.output)
        result = uri
        val reader = MediaMetadataRetriever()
        try {
            reader.setDataSource(context, uri)
            assertEquals("62", reader.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_WIDTH))
            assertEquals("46", reader.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_HEIGHT))
        } finally { reader.release() }
    }
}
