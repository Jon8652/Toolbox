package dev.toolbox.feature.pdf

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Color
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.tom_roush.pdfbox.android.PDFBoxResourceLoader
import com.tom_roush.pdfbox.cos.COSArray
import com.tom_roush.pdfbox.cos.COSName
import com.tom_roush.pdfbox.pdmodel.PDDocument
import com.tom_roush.pdfbox.pdmodel.PDFormContentStream
import com.tom_roush.pdfbox.pdmodel.PDPage
import com.tom_roush.pdfbox.pdmodel.PDPageContentStream
import com.tom_roush.pdfbox.pdmodel.PDResources
import com.tom_roush.pdfbox.pdmodel.common.PDRectangle
import com.tom_roush.pdfbox.pdmodel.font.PDType1Font
import com.tom_roush.pdfbox.pdmodel.graphics.form.PDFormXObject
import com.tom_roush.pdfbox.pdmodel.graphics.image.LosslessFactory
import com.tom_roush.pdfbox.pdmodel.interactive.documentnavigation.outline.PDDocumentOutline
import com.tom_roush.pdfbox.pdmodel.interactive.documentnavigation.outline.PDOutlineItem
import com.tom_roush.pdfbox.text.PDFTextStripper
import dev.toolbox.core.processing.PdfOperation
import dev.toolbox.core.processing.PdfOptions
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import java.io.File
import java.util.zip.ZipFile

@RunWith(AndroidJUnit4::class)
class PdfAdvancedDocumentTest {
    private val context = InstrumentationRegistry.getInstrumentation().targetContext
    @get:Rule val folder = TemporaryFolder(context.cacheDir)
    @Before fun setup() = PDFBoxResourceLoader.init(context)

    @Test fun splitSizeEnforcesActualSerializedByteLimitAndPreservesEveryPage() = runBlocking {
        val result = run(PdfOperation.SPLIT_SIZE, source(), "4")
        ZipFile(result).use { zip ->
            val parts = zip.entries().toList()
            assertTrue(parts.size > 1)
            val texts = parts.flatMap { entry ->
                assertTrue(entry.size in 1L..4096L)
                zip.getInputStream(entry).use { PDDocument.load(it).use(::labels) }
            }
            assertEquals((1..5).map { "Page $it" }, texts)
        }
    }

    @Test fun aSingleOversizedPageLeavesNoArchiveOrScratchPart() {
        val original = source()
        val output = folder.newFile()
        assertThrows(IllegalArgumentException::class.java) {
            runBlocking { PdfDocumentEngine(context).process(PdfOptions(PdfOperation.SPLIT_SIZE, value = "1"), original, output) {} }
        }
        assertFalse(output.exists())
        assertEquals(listOf(original.name), folder.root.list()?.toList())
    }

    @Test fun splitBookmarksIncludesPrefaceAndDeduplicatesTopLevelPageDestinations() = runBlocking {
        val original = source { doc ->
            val root = PDDocumentOutline()
            doc.documentCatalog.documentOutline = root
            for (number in listOf(4, 2, 4)) {
                val item = PDOutlineItem().apply { title = "Chapter $number"; setDestination(doc.getPage(number - 1)) }
                root.addLast(item)
                item.addLast(PDOutlineItem().apply { title = "Nested"; setDestination(doc.getPage(2)) })
            }
        }
        ZipFile(run(PdfOperation.SPLIT_BOOKMARKS, original)).use { zip ->
            val groups = zip.entries().toList().map { entry ->
                zip.getInputStream(entry).use { PDDocument.load(it).use(::labels) }
            }
            assertEquals(listOf(listOf("Page 1"), listOf("Page 2", "Page 3"), listOf("Page 4", "Page 5")), groups)
        }
    }

    @Test fun metadataUpdatesAndClearsOnlyNamedInformationFields() = runBlocking {
        val result = run(PdfOperation.METADATA, source(), "Title=Épreuve = 2\nAuthor=\nKeywords=PDF, local")
        PDDocument.load(result).use { doc ->
            assertEquals("Épreuve = 2", doc.documentInformation.title)
            assertNull(doc.documentInformation.author)
            assertEquals("unchanged", doc.documentInformation.subject)
            assertEquals("PDF, local", doc.documentInformation.keywords)
            assertEquals(5, labels(doc).size)
        }
    }

    @Test fun bookmarksReplaceExistingTreeAndCanBeCleared() = runBlocking {
        val original = source { doc ->
            doc.documentCatalog.documentOutline = PDDocumentOutline().apply {
                addLast(PDOutlineItem().apply { title = "Old"; setDestination(doc.getPage(1)) })
            }
        }
        val result = run(PdfOperation.BOOKMARKS, original, "4 | Conclusion\n1 | Introduction")
        PDDocument.load(result).use { doc ->
            val items = doc.documentCatalog.documentOutline.children().toList()
            assertEquals(listOf("Conclusion", "Introduction"), items.map { it.title })
            assertEquals(listOf(3, 0), items.map { doc.pages.indexOf(it.findDestinationPage(doc)) })
        }
        PDDocument.load(run(PdfOperation.BOOKMARKS, result)).use { assertNull(it.documentCatalog.documentOutline) }
    }

    @Test fun embeddedImagesAreFoundInsideFormsAndExportedOnce() = runBlocking {
        val original = folder.newFile()
        PDDocument().use { doc ->
            val bitmap = Bitmap.createBitmap(3, 2, Bitmap.Config.ARGB_8888)
            bitmap.eraseColor(Color.RED)
            bitmap.setPixel(2, 1, Color.BLUE)
            val image = try { LosslessFactory.createFromImage(doc, bitmap) } finally { bitmap.recycle() }
            val form = PDFormXObject(doc).apply { resources = PDResources(); setBBox(PDRectangle(3f, 2f)) }
            PDFormContentStream(form).use { it.drawImage(image, 0f, 0f) }
            repeat(2) {
                val page = PDPage()
                doc.addPage(page)
                PDPageContentStream(doc, page).use { it.drawForm(form) }
            }
            doc.save(original)
        }
        ZipFile(run(PdfOperation.IMAGES, original)).use { zip ->
            val entry = zip.entries().toList().single()
            assertEquals("image-0001.png", entry.name)
            val result = zip.getInputStream(entry).use { requireNotNull(BitmapFactory.decodeStream(it)) }
            try {
                assertEquals(3, result.width)
                assertEquals(2, result.height)
                assertEquals(Color.RED, result.getPixel(0, 0))
                assertEquals(Color.BLUE, result.getPixel(2, 1))
            } finally {
                result.recycle()
            }
        }
    }

    @Test fun repairRebuildsBrokenStartxrefAndPreservesText() = runBlocking {
        val original = source()
        val trailer = Regex("startxref\\s+(\\d+)")
        val damaged = original.readText(Charsets.ISO_8859_1).replace(trailer, "startxref\n0")
        original.writeText(damaged, Charsets.ISO_8859_1)
        val repaired = run(PdfOperation.REPAIR, original)
        val bytes = repaired.readText(Charsets.ISO_8859_1)
        val offset = requireNotNull(trailer.findAll(bytes).lastOrNull()).groupValues[1].toInt()
        assertTrue(offset > 0 && bytes.startsWith("xref", offset))
        PDDocument.load(repaired).use { assertEquals((1..5).map { i -> "Page $i" }, labels(it)) }
    }

    @Test fun compressIsLosslessAndAlreadyCompressedResultStaysByteIdentical() = runBlocking {
        val original = source()
        val result = run(PdfOperation.COMPRESS, original)
        assertTrue(result.length() < original.length())
        PDDocument.load(original).use { before ->
            PDDocument.load(result).use { after ->
                assertEquals(labels(before), labels(after))
                for (index in 0 until after.numberOfPages) {
                    val a = before.getPage(index).contentStreams.next().cosObject
                    val b = after.getPage(index).contentStreams.next().cosObject
                    assertEquals(COSName.FLATE_DECODE, b.filters)
                    assertArrayEquals(a.createInputStream().use { it.readBytes() }, b.createInputStream().use { it.readBytes() })
                }
            }
        }
        val second = run(PdfOperation.COMPRESS, result)
        assertArrayEquals(result.readBytes(), second.readBytes())
    }

    @Test fun invalidSettingsAndEmptyImageExportDiscardOutputs() {
        val original = source()
        for ((op, value) in listOf(PdfOperation.METADATA to "Unknown=1", PdfOperation.METADATA to "Title=1\nTitle=2",
            PdfOperation.BOOKMARKS to "6 | Beyond end", PdfOperation.SPLIT_BOOKMARKS to "", PdfOperation.IMAGES to "")) {
            val output = folder.newFile()
            assertThrows(IllegalArgumentException::class.java) {
                runBlocking { PdfDocumentEngine(context).process(PdfOptions(op, value = value), original, output) {} }
            }
            assertFalse(output.exists() && output.length() > 0)
        }
    }

    @Test fun excessiveRepeatedContentReferencesAreRejectedBeforeIteratingStreams() {
        val original = source { doc ->
            val page = doc.getPage(0)
            val stream = page.contentStreams.next().cosObject
            page.cosObject.setItem(COSName.CONTENTS, COSArray().apply { repeat(32_001) { add(stream) } })
        }
        val output = folder.newFile()
        val error = assertThrows(IllegalArgumentException::class.java) {
            runBlocking { PdfDocumentEngine(context).process(PdfOptions(PdfOperation.COMPRESS), original, output) {} }
        }
        assertTrue(error.message.orEmpty().contains("32,000"))
        assertFalse(output.exists() && output.length() > 0)
    }

    @Test fun cancellationDiscardsStagedSplitAndPartialArchive() {
        val original = source()
        val output = folder.newFile()
        assertThrows(CancellationException::class.java) {
            runBlocking {
                PdfDocumentEngine(context).process(PdfOptions(PdfOperation.SPLIT_SIZE, value = "4"), original, output) {
                    if (it in 15..95) throw CancellationException("cancelled")
                }
            }
        }
        assertFalse(output.exists())
        assertEquals(listOf(original.name), folder.root.list()?.toList())
    }

    private fun source(customize: (PDDocument) -> Unit = {}): File {
        val file = folder.newFile()
        PDDocument().use { doc ->
            doc.documentInformation.author = "Before"
            doc.documentInformation.subject = "unchanged"
            for (i in 1..5) {
                val page = PDPage(PDRectangle(220f, 100f))
                doc.addPage(page)
                PDPageContentStream(doc, page, PDPageContentStream.AppendMode.OVERWRITE, false).use {
                    it.addComment("A".repeat(1900))
                    it.beginText()
                    it.setFont(PDType1Font.HELVETICA, 12f)
                    it.newLineAtOffset(10f, 40f)
                    it.showText("Page $i")
                    it.endText()
                }
            }
            customize(doc)
            doc.save(file)
        }
        return file
    }

    private fun labels(doc: PDDocument) = (1..doc.numberOfPages).map { number ->
        PDFTextStripper().apply { startPage = number; endPage = number }.getText(doc).trim()
    }

    private suspend fun run(op: PdfOperation, file: File, value: String = ""): File {
        val output = folder.newFile()
        val readings = mutableListOf<Int>()
        PdfDocumentEngine(context).process(PdfOptions(op, value = value), file, output) { readings += it }
        assertEquals(100, readings.last())
        assertEquals(readings.sorted(), readings)
        return output
    }
}
