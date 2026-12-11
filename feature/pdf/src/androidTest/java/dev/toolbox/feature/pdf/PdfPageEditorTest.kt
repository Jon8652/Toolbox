package dev.toolbox.feature.pdf

import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.tom_roush.pdfbox.android.PDFBoxResourceLoader
import com.tom_roush.pdfbox.cos.COSName
import com.tom_roush.pdfbox.pdmodel.PDDocument
import com.tom_roush.pdfbox.pdmodel.PDPage
import com.tom_roush.pdfbox.pdmodel.PDResources
import com.tom_roush.pdfbox.pdmodel.common.PDRectangle
import com.tom_roush.pdfbox.pdmodel.common.PDStream
import com.tom_roush.pdfbox.pdmodel.font.PDType1Font
import com.tom_roush.pdfbox.text.PDFTextStripper
import dev.toolbox.core.processing.PdfOperation
import dev.toolbox.core.processing.PdfOptions
import java.io.File
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class PdfPageEditorTest {
    private val context = InstrumentationRegistry.getInstrumentation().targetContext
    @get:Rule val folder = TemporaryFolder(context.cacheDir)

    @Test fun extractPreservesRequestedOrderAndInheritedPageAttributes() = runBlocking {
        edit(PdfOptions(PdfOperation.EXTRACT, pages = "3,1")) { result ->
            assertEquals(listOf("CHARLIE", "ALPHA"), labels(result))
            val page = result.getPage(0)
            assertBox(page.mediaBox, -20f, -10f, 220f, 310f)
            assertBox(page.cropBox, 10f, 20f, 190f, 260f)
            assertEquals(90, page.rotation)
        }
    }

    @Test fun reorderRequiresAndExportsAnExactPermutation() = runBlocking {
        edit(PdfOptions(PdfOperation.REORDER, pages = "2-3,1")) { result ->
            assertEquals(listOf("BRAVO", "CHARLIE", "ALPHA"), labels(result))
        }
    }

    @Test fun deleteKeepsUnselectedPagesInTheirOriginalOrder() = runBlocking {
        edit(PdfOptions(PdfOperation.DELETE, pages = "2")) { result ->
            assertEquals(listOf("ALPHA", "CHARLIE"), labels(result))
        }
    }

    @Test fun rotateComposesWithExistingRotationAndRespectsSelection() = runBlocking {
        edit(PdfOptions(PdfOperation.ROTATE, pages = "1,3", degrees = 270)) { result ->
            assertEquals(listOf(0, 270, 0), result.pages.map { it.rotation })
            assertEquals(listOf("ALPHA", "BRAVO", "CHARLIE"), labels(result))
        }
        edit(PdfOptions(PdfOperation.ROTATE, degrees = 180)) { result ->
            assertEquals(listOf(270, 90, 270), result.pages.map { it.rotation })
        }
    }

    @Test fun cropInsetsExistingBoxInPhysicalPointsAndLeavesOtherPagesUntouched() = runBlocking {
        val margins = listOf(4f, 6f, 8f, 10f)
        edit(PdfOptions(PdfOperation.CROP, pages = "1", margins = margins)) { result ->
            // Page one has two physical points per user-space unit and an inherited, offset crop box.
            assertBox(result.getPage(0).cropBox, 12f, 23f, 186f, 255f)
            assertBox(result.getPage(0).mediaBox, -20f, -10f, 220f, 310f)
            assertBox(result.getPage(2).cropBox, 10f, 20f, 190f, 260f)
            assertEquals(listOf("ALPHA", "BRAVO", "CHARLIE"), labels(result))
        }
        edit(PdfOptions(PdfOperation.CROP, margins = margins)) { result ->
            assertBox(result.getPage(2).cropBox, 14f, 26f, 182f, 250f)
        }
    }

    @Test fun insertBeforeAndAppendProduceBlankPagesWithMatchingGeometry() = runBlocking {
        edit(PdfOptions(PdfOperation.INSERT_BLANK, position = 1)) { result ->
            assertEquals(listOf("", "ALPHA", "BRAVO", "CHARLIE"), labels(result))
            assertMatchingBlank(result.getPage(0), result.getPage(1))
        }
        edit(PdfOptions(PdfOperation.INSERT_BLANK, position = 0)) { result ->
            assertEquals(listOf("ALPHA", "BRAVO", "CHARLIE", ""), labels(result))
            assertMatchingBlank(result.getPage(3), result.getPage(2))
        }
    }

    @Test fun documentDependentValidationRejectsUnusableEdits() {
        val source = examplePdf()
        val invalid = listOf(
            PdfOptions(PdfOperation.EXTRACT, pages = "4"),
            PdfOptions(PdfOperation.REORDER, pages = "3,1"),
            PdfOptions(PdfOperation.DELETE, pages = "1-3"),
            PdfOptions(PdfOperation.INSERT_BLANK, position = 4),
            PdfOptions(PdfOperation.CROP, margins = listOf(0f, 0f, 400f, 0f)),
        )
        for (options in invalid) {
            val output = File(folder.root, "${options.operation}.pdf")
            assertThrows(IllegalArgumentException::class.java) {
                runBlocking { PdfDocumentEngine(context).process(options, source, output) {} }
            }
            assertFalse(output.exists())
        }
        PDDocument.load(source).use { assertEquals(listOf("ALPHA", "BRAVO", "CHARLIE"), labels(it)) }
    }

    private suspend fun edit(options: PdfOptions, verify: (PDDocument) -> Unit) {
        val input = examplePdf()
        val output = folder.newFile()
        PdfDocumentEngine(context).process(options, input, output) {}
        PDDocument.load(output).use(verify)
    }

    // Both content interpretation and page geometry rely on entries inherited from /Pages.
    private fun examplePdf(): File {
        PDFBoxResourceLoader.init(context)
        val target = folder.newFile()
        PDDocument().use { doc ->
            val root = doc.pages.cosObject
            val resources = PDResources().apply { put(COSName.getPDFName("F1"), PDType1Font.HELVETICA) }
            root.setItem(COSName.RESOURCES, resources)
            root.setItem(COSName.MEDIA_BOX, PDRectangle(-20f, -10f, 240f, 320f))
            root.setItem(COSName.CROP_BOX, PDRectangle(10f, 20f, 180f, 240f))
            root.setInt(COSName.ROTATE, 90)
            for (text in listOf("ALPHA", "BRAVO", "CHARLIE")) {
                val page = PDPage()
                page.cosObject.removeItem(COSName.MEDIA_BOX)
                if (text == "ALPHA") page.userUnit = 2f
                if (text == "BRAVO") page.rotation = 270
                page.setContents(PDStream(doc).apply {
                    createOutputStream().use { it.write("BT /F1 12 Tf 30 40 Td ($text) Tj ET\n".toByteArray(Charsets.US_ASCII)) }
                })
                doc.addPage(page)
            }
            doc.save(target)
        }
        return target
    }

    private fun labels(doc: PDDocument): List<String> = (1..doc.numberOfPages).map { page ->
        PDFTextStripper().apply { startPage = page; endPage = page }.getText(doc).trim()
            .filterNot { it.isWhitespace() }
    }

    private fun assertMatchingBlank(blank: PDPage, reference: PDPage) {
        assertFalse(blank.hasContents())
        assertEquals(reference.rotation, blank.rotation)
        assertEquals(reference.userUnit, blank.userUnit, 0f)
        for ((actual, expected) in listOf(blank.mediaBox to reference.mediaBox, blank.cropBox to reference.cropBox,
            blank.trimBox to reference.trimBox, blank.bleedBox to reference.bleedBox, blank.artBox to reference.artBox)) {
            assertBox(actual, expected.lowerLeftX, expected.lowerLeftY, expected.upperRightX, expected.upperRightY)
        }
    }

    private fun assertBox(actual: PDRectangle, left: Float, bottom: Float, right: Float, top: Float) {
        assertEquals(left, actual.lowerLeftX, 0f)
        assertEquals(bottom, actual.lowerLeftY, 0f)
        assertEquals(right, actual.upperRightX, 0f)
        assertEquals(top, actual.upperRightY, 0f)
    }
}
