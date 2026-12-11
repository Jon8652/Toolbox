package dev.toolbox

import android.app.Activity
import android.content.ClipData
import android.content.ClipDescription
import android.content.Intent
import android.net.Uri
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import dev.toolbox.core.catalog.ToolCatalog
import dev.toolbox.core.catalog.ToolStatus
import dev.toolbox.core.processing.PdfOperation
import dev.toolbox.core.processing.ImageOperation
import dev.toolbox.core.processing.ImageOptions
import dev.toolbox.core.processing.VideoOperation
import dev.toolbox.core.processing.VideoOptions
import dev.toolbox.ui.DocumentPicker
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class DocumentPickerTest {
    private val context = InstrumentationRegistry.getInstrumentation().targetContext

    @Test
    fun usesLocalOpenableDocumentsWithNarrowPickerModes() {
        val open = DocumentPicker(create = false)
        val pdf = open.createIntent(context, "pdf")
        assertEquals(Intent.ACTION_OPEN_DOCUMENT, pdf.action)
        assertEquals("application/pdf", pdf.type)
        assertTrue(pdf.hasCategory(Intent.CATEGORY_OPENABLE))
        assertTrue(pdf.getBooleanExtra(Intent.EXTRA_LOCAL_ONLY, false))
        assertTrue(pdf.getBooleanExtra(Intent.EXTRA_ALLOW_MULTIPLE, false))
        assertEquals(0, pdf.flags and Intent.FLAG_GRANT_WRITE_URI_PERMISSION)

        val image = open.createIntent(context, "image")
        assertFalse(image.getBooleanExtra(Intent.EXTRA_ALLOW_MULTIPLE, false))
        assertArrayEquals(arrayOf("image/jpeg", "image/png"), image.getStringArrayExtra(Intent.EXTRA_MIME_TYPES))

        val save = DocumentPicker(create = true).createIntent(context, "image")
        assertEquals(Intent.ACTION_CREATE_DOCUMENT, save.action)
        assertEquals("image/jpeg", save.type)
        assertTrue(save.getBooleanExtra(Intent.EXTRA_LOCAL_ONLY, false))
        assertTrue(save.flags and Intent.FLAG_GRANT_WRITE_URI_PERMISSION != 0)
    }

    @Test
    fun everyPdfOperationHasItsOwnRouteAndOutputFormat() {
        val entries = ToolCatalog.groups.single { it.id == "pdf" }.tools.filter { it.status == ToolStatus.AVAILABLE }
        val kinds = entries.map { it.kind }
        assertEquals(listOf("pdf") + PdfOperation.entries.map { it.kind } + dev.toolbox.core.processing.ConvertOperation.PDF_MARKDOWN.kind, kinds)
        for (operation in PdfOperation.entries) {
            assertEquals(operation, PdfOperation.fromKind(operation.kind))
            val input = DocumentPicker(create = false).createIntent(context, operation.kind)
            assertEquals(Intent.ACTION_OPEN_DOCUMENT, input.action)
            assertEquals("application/pdf", input.type)
            assertFalse(input.getBooleanExtra(Intent.EXTRA_ALLOW_MULTIPLE, false))
            assertTrue(input.getBooleanExtra(Intent.EXTRA_LOCAL_ONLY, false))
            val output = DocumentPicker(create = true).createIntent(context, operation.kind)
            val expectedMime = when (operation) {
                PdfOperation.SPLIT_COUNT, PdfOperation.SPLIT_RANGES, PdfOperation.RENDER, PdfOperation.SPLIT_SIZE,
                PdfOperation.SPLIT_BOOKMARKS, PdfOperation.IMAGES -> "application/zip"
                PdfOperation.TEXT, PdfOperation.PROPERTIES -> "text/plain"
                else -> "application/pdf"
            }
            assertEquals(Intent.ACTION_CREATE_DOCUMENT, output.action)
            assertEquals(expectedMime, output.type)
            assertEquals(operation.fileName, output.getStringExtra(Intent.EXTRA_TITLE))
            assertTrue(output.getBooleanExtra(Intent.EXTRA_LOCAL_ONLY, false))
        }
    }

    @Test
    fun imageCatalogRoutesAndConvertFormatControlThePicker() {
        val entries = ToolCatalog.groups.single { it.id == "image" }.tools.filter { it.status == ToolStatus.AVAILABLE }
        assertEquals(listOf("image") + ImageOperation.entries.map { it.kind }, entries.map { it.kind })
        for (operation in ImageOperation.entries) {
            val input = DocumentPicker(false).createIntent(context, operation.kind)
            val types = requireNotNull(input.getStringArrayExtra(Intent.EXTRA_MIME_TYPES)).toSet()
            if (operation == ImageOperation.EXIF_EDIT) {
                assertEquals(setOf("image/jpeg", "image/png", "image/webp"), types)
            } else {
                assertTrue(types.containsAll(setOf("image/jpeg", "image/png", "image/webp", "image/bmp", "image/tiff", "image/gif", "image/heic")))
            }
            assertEquals(operation.maxInputs > 1, input.getBooleanExtra(Intent.EXTRA_ALLOW_MULTIPLE, false))
            val output = DocumentPicker(true).createIntent(context, operation.kind)
            assertEquals(operation.mime, output.type)
            assertEquals(operation.fileName, output.getStringExtra(Intent.EXTRA_TITLE))
        }
        for ((format, name) in listOf("jpeg" to "converted.jpg", "webp" to "converted.webp", "tiff" to "converted.tiff", "heic" to "converted.heic")) {
            val options = ImageOptions(ImageOperation.CONVERT, format = format)
            val output = DocumentPicker(true, options).createIntent(context, options.operation.kind)
            assertEquals("image/$format", output.type)
            assertEquals(name, output.getStringExtra(Intent.EXTRA_TITLE))
        }
    }

    @Test
    fun preservesProviderOrderAndReturnedGrants() {
        val open = DocumentPicker(create = false)
        val first = Uri.parse("content://com.android.externalstorage.documents/document/primary%3Aone.pdf")
        val second = Uri.parse("content://com.android.externalstorage.documents/document/primary%3Atwo.pdf")
        val clip = ClipData(ClipDescription("PDFs", arrayOf("application/pdf")), ClipData.Item(second))
        clip.addItem(ClipData.Item(first))
        val result = Intent().apply {
            data = first
            clipData = clip
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
        val selection = requireNotNull(open.parseResult(Activity.RESULT_OK, result))
        assertEquals(listOf(second, first), selection.uris)
        assertEquals(Intent.FLAG_GRANT_READ_URI_PERMISSION, selection.flags)
        assertNull(open.parseResult(Activity.RESULT_CANCELED, result))
    }

    @Test fun videoOperationsPickSupportedContainersAndAdvertiseActualOutput() {
        for (op in VideoOperation.entries) {
            val input = DocumentPicker(false).createIntent(context, op.kind)
            val onlyMp4 = op in listOf(VideoOperation.MUTE, VideoOperation.EXTRACT_AUDIO, VideoOperation.METADATA_EDIT, VideoOperation.METADATA_VIEW)
            if (op == VideoOperation.SLIDESHOW) {
                assertEquals("image/*", input.type)
                val photoTypes = DocumentPicker(false).createIntent(context, ImageOperation.COLLAGE.kind)
                assertArrayEquals(photoTypes.getStringArrayExtra(Intent.EXTRA_MIME_TYPES), input.getStringArrayExtra(Intent.EXTRA_MIME_TYPES))
            } else {
                assertEquals(if (onlyMp4) "video/mp4" else "video/*", input.type)
                if (!onlyMp4) assertArrayEquals(arrayOf("video/mp4","video/x-matroska"), input.getStringArrayExtra(Intent.EXTRA_MIME_TYPES))
            }
            assertTrue(input.getBooleanExtra(Intent.EXTRA_LOCAL_ONLY, false))
            assertEquals(op.maxSources > 1, input.getBooleanExtra(Intent.EXTRA_ALLOW_MULTIPLE, false))
            val output = DocumentPicker(true).createIntent(context, op.kind)
            assertEquals(op.mime, output.type)
            assertEquals(op.fileName, output.getStringExtra(Intent.EXTRA_TITLE))
        }
        val options = VideoOptions(VideoOperation.CONVERT, mode = "mkv")
        val output = DocumentPicker(true, videoOutput = options).createIntent(context, options.operation.kind)
        assertEquals("video/x-matroska", output.type)
        assertEquals("converted.mkv", output.getStringExtra(Intent.EXTRA_TITLE))
        for (kind in listOf("video_png_attachment","video_audio_attachment","video_subtitle_attachment")) {
            val pick = DocumentPicker(false).createIntent(context, kind)
            assertEquals(Intent.ACTION_OPEN_DOCUMENT, pick.action)
            assertTrue(pick.getBooleanExtra(Intent.EXTRA_LOCAL_ONLY, false))
            assertFalse(pick.getBooleanExtra(Intent.EXTRA_ALLOW_MULTIPLE, false))
        }
    }
}
