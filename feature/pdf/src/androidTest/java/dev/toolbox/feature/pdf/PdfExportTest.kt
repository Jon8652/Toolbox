package dev.toolbox.feature.pdf

import android.graphics.BitmapFactory
import android.graphics.Color
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.tom_roush.pdfbox.android.PDFBoxResourceLoader
import com.tom_roush.pdfbox.cos.COSName
import com.tom_roush.pdfbox.pdmodel.PDDocument
import com.tom_roush.pdfbox.pdmodel.PDPage
import com.tom_roush.pdfbox.pdmodel.PDPageContentStream
import com.tom_roush.pdfbox.pdmodel.common.PDRectangle
import com.tom_roush.pdfbox.pdmodel.font.PDType1Font
import com.tom_roush.pdfbox.text.PDFTextStripper
import dev.toolbox.core.processing.PdfOperation
import dev.toolbox.core.processing.PdfOptions
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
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
class PdfExportTest {
    private val context = InstrumentationRegistry.getInstrumentation().targetContext
    @get:Rule val folder = TemporaryFolder(context.cacheDir)

    @Before fun loadResources() = PDFBoxResourceLoader.init(context)

    @Test fun splitCountWritesReadablePartsWithInheritedFontResources() = runBlocking {
        val result = export(PdfOptions(PdfOperation.SPLIT_COUNT, chunkSize = 2))
        assertEquals(listOf(listOf("Café 1", "Café 2"), listOf("Café 3")), partLabels(result))
    }

    @Test fun splitRangesRetainsTheRequestedGroupAndPageOrder() = runBlocking {
        val result = export(PdfOptions(PdfOperation.SPLIT_RANGES, pages = "3,1;2"))
        assertEquals(listOf(listOf("Café 3", "Café 1"), listOf("Café 2")), partLabels(result))
    }

    @Test fun renderWritesCorrectlySizedColoredPngsAtBothResolutions() = runBlocking {
        val source = sourcePdf()
        for (dpi in listOf(72, 144)) {
            val result = export(PdfOptions(PdfOperation.RENDER, pages = "3,1", dpi = dpi), source)
            ZipFile(result).use { zip ->
                assertEquals(listOf("page-0003.png", "page-0001.png"), zip.entries().toList().map { it.name })
                val scale = dpi / 72
                for (i in listOf(3, 1)) {
                    zip.getInputStream(zip.getEntry("page-000${i}.png")).use { input ->
                        val pixels = requireNotNull(BitmapFactory.decodeStream(input))
                        try {
                            assertEquals((150 + i) * scale, pixels.width)
                            assertEquals(100 * scale, pixels.height)
                            val expected = if (i == 1) Color.RED else Color.BLUE
                            assertEquals(expected, pixels.getPixel(5, 5))
                        } finally {
                            pixels.recycle()
                        }
                    }
                }
            }
        }
    }

    @Test fun extractTextWritesExistingCharactersInPageOrderAsUtf8() = runBlocking {
        val text = export(PdfOptions(PdfOperation.TEXT)).readText(Charsets.UTF_8)
        assertEquals(listOf("Café 1", "Café 2", "Café 3"), text.lineSequence().map(String::trim).filter(String::isNotBlank).toList())
    }

    @Test fun exportPropertiesReportsSourceMetadataAccessAndPageGeometry() = runBlocking {
        val source = sourcePdf()
        val report = export(PdfOptions(PdfOperation.PROPERTIES), source).readLines(Charsets.UTF_8).toSet()
        assertTrue(report.containsAll(listOf(
            "Pages\t3", "Encrypted\tNo", "Extraction allowed\tYes", "File size (bytes)\t${source.length()}",
            "Title\tTest document", "Author\tÉlodie", "Page 2\t152.0 × 100.0 user units, rotation 0°",
        )))
    }

    @Test fun emptyTextAndExcessiveBitmapDimensionsFailWithoutPublishing() {
        val source = folder.newFile()
        PDDocument().use { document ->
            document.addPage(PDPage(PDRectangle(5000f, 100f)))
            document.save(source)
        }
        for (options in listOf(PdfOptions(PdfOperation.TEXT), PdfOptions(PdfOperation.RENDER, dpi = 144))) {
            val output = folder.newFile()
            assertThrows(IllegalArgumentException::class.java) {
                runBlocking { PdfDocumentEngine(context).process(options, source, output) {} }
            }
            assertFalse(output.exists() && output.length() > 0)
        }
    }

    @Test fun cancelPartwayThroughSplitDiscardsPartialArchive() {
        val source = sourcePdf()
        val output = folder.newFile()
        assertThrows(CancellationException::class.java) {
            runBlocking {
                PdfDocumentEngine(context).process(PdfOptions(PdfOperation.SPLIT_COUNT, chunkSize = 1), source, output) {
                    if (it in 40..99) throw CancellationException("User cancelled")
                }
            }
        }
        assertFalse(output.exists() && output.length() > 0)
    }

    private suspend fun export(options: PdfOptions, source: File = sourcePdf()): File {
        val output = folder.newFile()
        val progress = mutableListOf<Int>()
        PdfDocumentEngine(context).process(options, source, output) { progress += it }
        assertEquals(progress.sorted(), progress)
        assertEquals(100, progress.last())
        return output
    }

    private fun partLabels(file: File): List<List<String>> = ZipFile(file).use { zip ->
        assertEquals(listOf("part-0001.pdf", "part-0002.pdf"), zip.entries().toList().map { it.name })
        zip.entries().toList().map { entry ->
            zip.getInputStream(entry).use { input ->
                PDDocument.load(input).use { part ->
                    (1..part.numberOfPages).map { number ->
                        val resources = requireNotNull(part.getPage(number - 1).resources)
                        assertNotNull(resources.getFont(resources.fontNames.single()))
                        PDFTextStripper().apply {
                            startPage = number
                            endPage = number
                        }.getText(part).trim()
                    }
                }
            }
        }
    }

    private fun sourcePdf(): File {
        val file = folder.newFile()
        PDDocument().use { document ->
            document.documentInformation.title = "Test document"
            document.documentInformation.author = "Élodie"
            for (i in 1..3) {
                val page = PDPage(PDRectangle(150f + i, 100f))
                document.addPage(page)
                PDPageContentStream(document, page).use { stream ->
                    stream.setNonStrokingColor(if (i == 1) 1f else 0f, if (i == 2) 1f else 0f, if (i == 3) 1f else 0f)
                    stream.addRect(0f, 0f, page.mediaBox.width, page.mediaBox.height)
                    stream.fill()
                    stream.setNonStrokingColor(1f)
                    stream.beginText()
                    stream.setFont(PDType1Font.HELVETICA, 12f)
                    stream.newLineAtOffset(10f, 50f)
                    stream.showText("Café $i")
                    stream.endText()
                }
            }
            // The second page inherits its font dictionary from the source page tree.
            val second = document.getPage(1)
            document.pages.cosObject.setItem(COSName.RESOURCES, second.resources)
            second.cosObject.removeItem(COSName.RESOURCES)
            document.save(file)
        }
        return file
    }
}
