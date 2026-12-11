package dev.toolbox

import android.Manifest
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Color
import android.media.MediaMetadataRetriever
import android.net.Uri
import android.os.Build
import android.provider.DocumentsContract
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.test.performTextReplacement
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.filters.SdkSuppress
import com.tom_roush.pdfbox.android.PDFBoxResourceLoader
import com.tom_roush.pdfbox.pdmodel.PDDocument
import com.tom_roush.pdfbox.text.PDFTextStripper
import dev.toolbox.core.catalog.ToolCatalog
import dev.toolbox.core.catalog.ToolStatus
import dev.toolbox.core.processing.ConvertOperation
import dev.toolbox.core.processing.ImageOperation
import dev.toolbox.core.processing.PdfOperation
import dev.toolbox.core.processing.TextOperation
import dev.toolbox.core.processing.VideoOperation
import java.util.UUID
import java.util.zip.ZipInputStream
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.After
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
@SdkSuppress(minSdkVersion = 29)
class CreationWorkflowTest : DocumentWorkflowFixture() {
    private val group = "Advanced Media & Creation"
    private val token = UUID.randomUUID().toString().take(8)
    private val sources = mutableListOf<Uri>()
    private val outputs = mutableListOf<Uri>()

    @Before fun prepare() {
        if (Build.VERSION.SDK_INT >= 33 && context.checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED) {
            instrumentation.uiAutomation.grantRuntimePermission(context.packageName, Manifest.permission.POST_NOTIFICATIONS)
        }
        PDFBoxResourceLoader.init(context)
    }

    @After fun cleanup() {
        outputs.asReversed().forEach { deleteTestOutput(resolver, it) }
        sources.forEach { resolver.delete(it, null, null) }
    }

    private fun open(title: String) { click(group); click(title) }

    private fun pick(label: String, name: String) {
        click(label)
        selectFromDownloads(device, name)
        compose.waitUntil(15_000) {
            runCatching { compose.onNode(page).performScrollToNode(hasText(name)) }.isSuccess
        }
    }

    private fun edit(label: String, value: String) {
        val field = hasSetTextAction() and hasText(label)
        compose.onNode(page).performScrollToNode(field)
        compose.onNode(field).performTextReplacement(value)
    }

    private fun picture(name: String, color: Int): Uri = fixture(name, "image/png") { out ->
        val bitmap = Bitmap.createBitmap(160, 100, Bitmap.Config.ARGB_8888)
        try {
            bitmap.eraseColor(color)
            assertTrue(bitmap.compress(Bitmap.CompressFormat.PNG, 100, out))
        } finally { bitmap.recycle() }
    }.also(sources::add)

    private fun export(label: String, name: String, kind: String) =
        Uri.parse(save(label, name, kind).output).also(outputs::add)

    @Test fun everyStudioEntryOpensTheCorrespondingEditor() {
        val destinations = linkedMapOf(
            ImageOperation.SCAN.title to "Choose image",
            ImageOperation.COLLAGE.title to "Choose images",
            VideoOperation.MONTAGE.title to "Choose videos",
            TextOperation.SUBTITLES.title to "Cue text",
            VideoOperation.BURN.title to "Choose Subtitle file",
            ConvertOperation.AUDIO_TAGS.title to "MP3 tags",
            VideoOperation.METADATA_EDIT.title to "Choose MP4",
            "Record the screen" to "Choose output MP4…",
            VideoOperation.GIF.title to "Choose video",
            ConvertOperation.AUDIO_RINGTONE.title to "Choose files…",
            "Batch watermark images" to "Overlay text",
            ImageOperation.CONTACT_SHEET.title to "Choose images",
            VideoOperation.STORYBOARD.title to "Number of frames",
            VideoOperation.SLIDESHOW.title to "Choose images",
            ConvertOperation.PDF_PORTFOLIO.title to "Choose files…",
            "Annotate scanned documents" to "Mark up a scanned PDF",
        )
        val studio = ToolCatalog.groups.single { it.id == "media" }
        assertEquals(destinations.keys.toList(), studio.tools.map { it.title })
        click(group)
        for (entry in studio.tools) {
            if (entry.status == ToolStatus.UNSUPPORTED) {
                assertTrue(entry.detail.isNotBlank())
                continue
            }
            assertEquals(ToolStatus.AVAILABLE, entry.status)
            click(entry.title)
            val control = destinations.getValue(entry.title)
            compose.onNode(page).performScrollToNode(hasText(control))
            compose.onNodeWithText(control).assertIsDisplayed()
            click("Back")
        }
    }

    @Test fun slideshowSavesTwoOrderedPhotosAsAnMp4() {
        val first = "Blue-$token.png"
        val second = "Red-$token.png"
        picture(first, Color.BLUE); picture(second, Color.RED)
        open(VideoOperation.SLIDESHOW.title)
        pick("Choose images", first)
        saveButton("Save MP4…").assertIsNotEnabled()
        pick("Add images", second)
        edit("Width (px)", "320")
        edit("Height (px)", "240")
        edit("Seconds per slide", "1")
        val uri = export("Save MP4…", "Slides-$token.mp4", VideoOperation.SLIDESHOW.kind)
        val frames = MediaMetadataRetriever()
        try {
            frames.setDataSource(context, uri)
            assertEquals("2000", frames.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION))
            assertEquals("320", frames.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_WIDTH))
            assertEquals("240", frames.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_HEIGHT))
            listOf(500_000L to Color.BLUE, 1_500_000L to Color.RED).forEach { (time, expected) ->
                val frame = requireNotNull(frames.getFrameAtTime(time, MediaMetadataRetriever.OPTION_CLOSEST))
                try {
                    val center = frame.getPixel(frame.width / 2, frame.height / 2)
                    assertTrue(kotlin.math.abs(Color.blue(center) - Color.blue(expected)) < 20)
                    assertTrue(kotlin.math.abs(Color.red(center) - Color.red(expected)) < 20)
                } finally { frame.recycle() }
            }
        } finally { frames.release() }
    }

    @Test fun storyboardExportsTimestampedVideoFramesToPng() {
        val name = "Blue-$token.mp4"
        sources += fixture(name, "video/mp4") { output ->
            instrumentation.context.assets.open("convert-blue.mp4").use { it.copyTo(output) }
        }
        open(VideoOperation.STORYBOARD.title)
        pick("Choose video", name)
        val uri = export("Save PNG…", "Storyboard-$token.png", VideoOperation.STORYBOARD.kind)
        val image = requireNotNull(resolver.openInputStream(uri)).use { requireNotNull(BitmapFactory.decodeStream(it)) }
        try {
            assertEquals(639, image.width)
            assertEquals(696, image.height)
            for (row in 0..1) for (column in 0..2) {
                val center = image.getPixel(column * 213 + 106, row * 348 + 160)
                assertTrue("Expected blue video content", Color.blue(center) > Color.red(center) + 80)
            }
        } finally { image.recycle() }
    }

    @Test fun portfolioEmbedsBothSelectedOriginalsWithTheirSafNames() {
        val textName = "Notes-$token.txt"
        val imageName = "Photo-$token.png"
        val text = "東京\nOriginal\n".toByteArray()
        sources += fixture(textName, "text/plain") { it.write(text) }
        val photo = picture(imageName, Color.BLUE)
        open(ConvertOperation.PDF_PORTFOLIO.title)
        pick("Choose files…", textName)
        pick("Add files…", imageName)
        compose.activityRule.scenario.recreate()
        val uri = export("Save as…", "Portfolio-$token.pdf", ConvertOperation.PDF_PORTFOLIO.kind)
        requireNotNull(resolver.openInputStream(uri)).use { input ->
            PDDocument.load(input).use { pdf ->
                assertEquals(1, pdf.numberOfPages)
                val embedded = pdf.documentCatalog.names.embeddedFiles.names.toSortedMap().values.toList()
                assertEquals(listOf(textName, imageName), embedded.map { it.fileUnicode })
                val photoBytes = requireNotNull(resolver.openInputStream(photo)).use { it.readBytes() }
                listOf(text, photoBytes).forEachIndexed { i, expected ->
                    embedded[i].embeddedFileUnicode.createInputStream().use { assertArrayEquals(expected, it.readBytes()) }
                }
            }
        }
    }

    @Test fun batchWatermarkAppliesVisibleInkToEachOriginalImageSize() {
        val names = listOf("WatermarkA-$token.png", "WatermarkB-$token.png")
        names.forEach { picture(it, Color.BLACK) }
        open("Batch watermark images")
        pick("Choose images", names.first()); pick("Add images", names.last())
        edit("Overlay text", "COPY")
        val uri = export("Save ZIP…", "Marked-$token.zip", ImageOperation.BATCH.kind)
        ZipInputStream(requireNotNull(resolver.openInputStream(uri))).use { zip ->
            repeat(2) {
                requireNotNull(zip.nextEntry)
                val bytes = zip.readBytes()
                val image = requireNotNull(BitmapFactory.decodeByteArray(bytes, 0, bytes.size))
                try {
                    assertEquals(160, image.width); assertEquals(100, image.height)
                    val pixels = IntArray(160 * 100)
                    image.getPixels(pixels, 0, 160, 0, 0, 160, 100)
                    assertTrue(pixels.take(160 * 70).all { it == Color.BLACK })
                    assertTrue(pixels.drop(160 * 70).any { Color.red(it) > 20 })
                } finally { image.recycle() }
                zip.closeEntry()
            }
            assertEquals(null, zip.nextEntry)
        }
        click("Destination · Marked-$token.zip")
        compose.onNode(page).performScrollToNode(hasText("Overlay text"))
        compose.onNodeWithText("Overlay text").assertIsDisplayed()
        click("Back")
        compose.onNode(page).performScrollToNode(hasText("Destination · Marked-$token.zip"))
    }

    @Test fun failedVideoRecordOpensItsToolAndBackReturnsToHistory() {
        val filename = "Invalid-$token.mp4"
        sources += fixture(filename, "video/mp4") { it.write("Invalid test media".toByteArray()) }
        val operation = VideoOperation.MUTE
        choose("All video tools", operation.title, "Choose MP4", filename)
        val repository = (context.applicationContext as ToolboxApplication).jobs
        val previous = runBlocking { repository.history.first().map { it.id }.toSet() }
        saveButton("Save MP4…").performClick()
        val outputName = "Failed-$token.mp4"
        saveFromPicker(device, outputName)
        val failed = runBlocking {
            withTimeout(30_000) {
                repository.history.first { jobs -> jobs.any { it.kind == operation.kind && it.id !in previous && it.status == "failed" } }
                    .first { it.kind == operation.kind && it.id !in previous }
            }
        }
        try {
            click("Destination · $outputName")
            compose.onNode(page).performScrollToNode(hasText("Source video"))
            compose.onNodeWithText("Source video").assertIsDisplayed()
            click("Back")
            compose.onNode(page).performScrollToNode(hasText("Destination · $outputName") and hasText("Failed"))
            assertEquals(previous + failed.id, runBlocking { repository.history.first().map { it.id }.toSet() })
        } finally { DocumentsContract.deleteDocument(resolver, Uri.parse(failed.output)) }
    }

    @Test fun annotatePhotoPagesCreatesAnEditableAnnotationOnTheScannedPdf() {
        val source = "Page-$token.png"
        val scan = "Page-$token.pdf"
        picture(source, Color.GRAY)
        open("Annotate scanned documents")
        click("Make a PDF from pages"); pick("Choose files…", source)
        export("Save as…", scan, ConvertOperation.IMAGE_PDF.kind)
        click("Back")
        click("Mark up a scanned PDF"); pick("Choose PDF", scan)
        val uri = export("Save PDF…", "Marked-scan-$token.pdf", PdfOperation.ANNOTATE.kind)
        requireNotNull(resolver.openInputStream(uri)).use { input ->
            PDDocument.load(input).use { pdf ->
                assertEquals(1, pdf.numberOfPages)
                assertTrue(PDFTextStripper().getText(pdf).isBlank())
                val page = pdf.getPage(0)
                assertTrue(page.resources.xObjectNames.iterator().hasNext())
                assertEquals("Highlight", page.annotations.single().subtype)
            }
        }
    }
}
