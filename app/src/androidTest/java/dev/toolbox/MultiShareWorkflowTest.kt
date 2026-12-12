package dev.toolbox

import android.Manifest
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Color
import android.graphics.pdf.PdfRenderer
import android.media.MediaMetadataRetriever
import android.net.Uri
import android.os.Build
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollToNode
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.tom_roush.pdfbox.android.PDFBoxResourceLoader
import com.tom_roush.pdfbox.pdmodel.PDDocument
import com.tom_roush.pdfbox.text.PDFTextStripper
import java.io.InputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.UUID
import java.util.zip.ZipInputStream
import kotlin.math.abs
import org.json.JSONArray
import org.junit.Assert.*
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class MultiShareWorkflowTest : DocumentWorkflowFixture() {
    private val sheet = hasTestTag("shared-file-sheet")
    // Share in reverse alphabetical order to detect receivers that sort the sending app's selection.
    private val photos = listOf("Shared-red.jpg", "Picker-sample.png")
    private val pdfs = listOf("Shared-supplement.pdf", "Picker-sample.pdf")
    private val videos = listOf("Shared-chart.mp4", "convert-blue.mp4")
    private val tracks = listOf("levels.flac", "Shared-short.wav")
    private val red = Color.rgb(220, 31, 20)
    private val blue = Color.rgb(20, 90, 200)

    @Before fun allowJobNotifications() {
        if (Build.VERSION.SDK_INT >= 33)
            instrumentation.uiAutomation.grantRuntimePermission(context.packageName, Manifest.permission.POST_NOTIFICATIONS)
    }

    private fun send(names: List<String>, clipOnly: Boolean = false) {
        sendSharedFixtures(device, Intent.ACTION_SEND_MULTIPLE, names, clipOnly)
        compose.waitUntil(20_000) { compose.onAllNodes(sheet).fetchSemanticsNodes().isNotEmpty() }
    }

    private fun choose(label: String) {
        val action = hasAnyAncestor(sheet) and hasText(label)
        compose.waitUntil(15_000) { compose.onAllNodes(action).fetchSemanticsNodes().isNotEmpty() }
        compose.onNode(action).performClick()
        compose.waitUntil(10_000) { compose.onAllNodes(sheet).fetchSemanticsNodes().isEmpty() }
    }

    private fun export(label: String, extension: String, kind: String, sources: List<String>, verify: (Uri) -> Unit) {
        compose.waitUntil(15_000) { runCatching { saveButton(label).assertIsEnabled() }.isSuccess }
        val job = save(label, "MultiShare-${UUID.randomUUID()}.$extension", kind)
        val output = Uri.parse(job.output)
        try {
            val inputs = JSONArray(job.inputsJson)
            val uris = (0 until inputs.length()).map { Uri.parse(inputs.getString(it)) }
            assertEquals(sources, uris.map { it.lastPathSegment })
            assertTrue(uris.all { it.authority == "dev.toolbox.test.offline.documents" })
            assertFalse(resolver.persistedUriPermissions.any { it.uri in uris })
            verify(output)
        } finally { deleteTestOutput(resolver, output) }
    }

    private fun assertColor(expected: Int, pixel: Int, tolerance: Int = 12) {
        val delta = maxOf(abs(Color.red(expected) - Color.red(pixel)), abs(Color.green(expected) - Color.green(pixel)),
            abs(Color.blue(expected) - Color.blue(pixel)))
        assertTrue("Expected RGB ${expected.toUInt().toString(16)}, got ${pixel.toUInt().toString(16)}", delta <= tolerance)
    }

    @Test fun sharesPdfsInOrderAndMergesBothAfterRecreation() {
        send(pdfs)
        compose.activityRule.scenario.recreate()
        choose("Merge PDFs")
        export("Save merged PDF…", "pdf", "pdf", pdfs) { output ->
            PDFBoxResourceLoader.init(context)
            resolver.openInputStream(output)!!.use { stream ->
                PDDocument.load(stream).use { pdf ->
                    assertEquals(2, pdf.numberOfPages)
                    assertEquals(listOf("Second report", "Project draft"),
                        PDFTextStripper().getText(pdf).lineSequence().map(String::trim).filter(String::isNotEmpty).toList())
                }
            }
        }
    }

    @Test fun compressesEverySharedPhotoIntoAnOrderedZipOfJpegsWithOriginalDimensions() {
        send(photos, clipOnly = true)
        choose("Compress photos")
        export("Save ZIP…", "zip", "image_batch", photos) { output ->
            ZipInputStream(resolver.openInputStream(output)!!).use { zip ->
                for ((index, expectedColor) in listOf(red, blue).withIndex()) {
                    val entry = requireNotNull(zip.nextEntry)
                    assertTrue(entry.name, entry.name.startsWith(if (index == 0) "001-" else "002-"))
                    val bytes = zip.readBytes()
                    val info = BitmapFactory.Options()
                    val image = requireNotNull(BitmapFactory.decodeByteArray(bytes, 0, bytes.size, info))
                    try {
                        assertEquals("image/jpeg", info.outMimeType)
                        assertEquals(if (index == 0) 29 else 48, image.width)
                        assertEquals(if (index == 0) 41 else 32, image.height)
                        assertColor(expectedColor, image.getPixel(image.width / 2, image.height / 2))
                    } finally { image.recycle() }
                    zip.closeEntry()
                }
                assertNull(zip.nextEntry)
            }
        }
    }

    @Test fun composesBothSharedPhotosIntoTheCollageInReadingOrder() {
        send(photos)
        choose("Make a collage")
        export("Save PNG…", "png", "image_collage", photos) { output ->
            val image = resolver.openInputStream(output)!!.use { requireNotNull(BitmapFactory.decodeStream(it)) }
            try {
                assertColor(red, image.getPixel(image.width / 4, image.height / 2))
                assertColor(blue, image.getPixel(3 * image.width / 4, image.height / 2))
            } finally { image.recycle() }
        }
    }

    @Test fun createsOnePdfWithEachSharedPhotoOnItsOwnPage() {
        send(photos)
        choose("Images to PDF")
        export("Save as…", "pdf", "convert_image_pdf", photos) { output ->
            PdfRenderer(requireNotNull(resolver.openFileDescriptor(output, "r"))).use { renderer ->
                assertEquals(2, renderer.pageCount)
                for ((index, expectedColor) in listOf(red, blue).withIndex()) {
                    renderer.openPage(index).use { page ->
                        val bitmap = Bitmap.createBitmap(page.width, page.height, Bitmap.Config.ARGB_8888)
                        try {
                            page.render(bitmap, null, null, PdfRenderer.Page.RENDER_MODE_FOR_DISPLAY)
                            assertColor(expectedColor, bitmap.getPixel(page.width / 2, page.height / 2))
                        } finally { bitmap.recycle() }
                    }
                }
            }
        }
    }

    @Test fun mergesSharedVideosInOrderIntoOnePlayableMp4() {
        send(videos)
        compose.onNode(hasAnyAncestor(sheet) and hasText("2 videos")).assertExists()
        choose("Merge videos")
        export("Save MP4…", "mp4", "video_merge", videos) { output ->
            val movie = MediaMetadataRetriever()
            try {
                movie.setDataSource(context, output)
                val duration = requireNotNull(movie.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)).toLong()
                assertTrue("Expected a 3.5-second movie, got ${duration}ms", duration in 3450L..3550L)
                fun frameColor(timeUs: Long, fraction: Double): Int {
                    val frame = requireNotNull(movie.getFrameAtTime(timeUs, MediaMetadataRetriever.OPTION_CLOSEST))
                    try {
                        return frame.getPixel((frame.width * fraction).toInt(), (frame.height * fraction).toInt())
                    } finally { frame.recycle() }
                }
                assertColor(Color.RED, frameColor(200_000, 0.25), tolerance = 65)
                assertColor(Color.BLUE, frameColor(2_400_000, 0.5), tolerance = 65)
            } finally { movie.release() }
        }
    }

    // Walk RIFF chunks because FFmpeg may put metadata or padding between the format and samples.
    private fun readMonoPcm(stream: InputStream): ShortArray {
        val bytes = stream.use { it.readBytes() }
        val buffer = ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN)
        fun tag(offset: Int) = String(bytes, offset, 4, Charsets.US_ASCII)
        assertEquals("RIFF", tag(0))
        assertEquals("WAVE", tag(8))
        var offset = 12
        var validFormat = false
        while (offset + 8 <= bytes.size) {
            val size = buffer.getInt(offset + 4)
            val start = offset + 8
            require(size in 0..(bytes.size - start))
            when (tag(offset)) {
                "fmt " -> {
                    assertEquals(1, buffer.getShort(start).toInt()) // PCM
                    assertEquals(1, buffer.getShort(start + 2).toInt()) // mono
                    assertEquals(32_000, buffer.getInt(start + 4))
                    assertEquals(16, buffer.getShort(start + 14).toInt())
                    validFormat = true
                }
                "data" -> {
                    assertTrue("Missing WAV format chunk", validFormat)
                    assertEquals(0, size % 2)
                    return ShortArray(size / 2) { buffer.getShort(start + 2 * it) }
                }
            }
            offset = start + size + (size and 1)
        }
        error("Missing WAV data chunk")
    }

    @Test fun mergesSharedAudioInOrderIntoOneWav() {
        send(tracks)
        compose.onNode(hasAnyAncestor(sheet) and hasText("2 audio files")).assertExists()
        choose("Merge audio")
        export("Save as…", "wav", "audio_merge", tracks) { output ->
            // levels.flac is a lossless encoding of levels.wav.
            val first = readMonoPcm(instrumentation.context.assets.open("levels.wav"))
            val second = readMonoPcm(instrumentation.context.assets.open("Shared-short.wav"))
            val samples = readMonoPcm(requireNotNull(resolver.openInputStream(output)))
            assertEquals(40_000, samples.size)
            assertArrayEquals(first + second, samples)
        }
    }

    @Test fun mixesSharedAudioFromTheStartThroughTheLongerTracksTail() {
        send(tracks, clipOnly = true)
        choose("Mix tracks")
        export("Save as…", "wav", "audio_mix", tracks) { output ->
            val first = readMonoPcm(instrumentation.context.assets.open("levels.wav"))
            val second = readMonoPcm(instrumentation.context.assets.open("Shared-short.wav"))
            val samples = readMonoPcm(requireNotNull(resolver.openInputStream(output)))
            assertEquals(32_000, samples.size)
            for (index in samples.indices) {
                val expected = (first[index] + (second.getOrNull(index)?.toInt() ?: 0)) / 2
                if (abs(expected - samples[index]) > 1)
                    fail("Mixed frame $index should contain $expected, got ${samples[index]}")
            }
        }
    }

    @Test fun mixedShareOffersNoBatchActionAndCancelRetainsTheCurrentEditor() {
        send(pdfs)
        choose("Merge PDFs")
        compose.onNode(page).performScrollToNode(hasText(pdfs.first()))
        for (mixed in listOf(listOf(photos.first(), pdfs.first()), listOf(videos.first(), tracks.first()))) {
            send(mixed)
            compose.onNode(hasAnyAncestor(sheet) and hasText("2 files")).assertExists()
            for (label in listOf("Merge PDFs", "Compress photos", "Make a collage", "Images to PDF", "Merge videos", "Merge audio", "Mix tracks"))
                compose.onNode(hasAnyAncestor(sheet) and hasText(label)).assertDoesNotExist()
            compose.onNode(hasAnyAncestor(sheet) and hasText("Cancel")).performClick()
            compose.waitUntil(10_000) { compose.onAllNodes(sheet).fetchSemanticsNodes().isEmpty() }
            compose.onNodeWithText(pdfs.first()).assertExists()
        }
    }
}
