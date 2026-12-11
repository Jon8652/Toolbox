package dev.toolbox.feature.pdf

import android.graphics.Bitmap
import android.graphics.Color
import android.graphics.pdf.PdfRenderer
import android.os.ParcelFileDescriptor
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.tom_roush.pdfbox.android.PDFBoxResourceLoader
import com.tom_roush.pdfbox.cos.COSDictionary
import com.tom_roush.pdfbox.cos.COSName
import com.tom_roush.pdfbox.pdmodel.PDDocument
import com.tom_roush.pdfbox.pdmodel.PDPage
import com.tom_roush.pdfbox.pdmodel.PDPageContentStream
import com.tom_roush.pdfbox.pdmodel.PDResources
import com.tom_roush.pdfbox.pdmodel.common.PDRectangle
import com.tom_roush.pdfbox.pdmodel.font.PDType1Font
import com.tom_roush.pdfbox.pdmodel.graphics.image.PDImageXObject
import com.tom_roush.pdfbox.pdmodel.interactive.annotation.PDAnnotationText
import com.tom_roush.pdfbox.pdmodel.interactive.annotation.PDAppearanceDictionary
import com.tom_roush.pdfbox.pdmodel.interactive.annotation.PDAppearanceStream
import com.tom_roush.pdfbox.pdmodel.interactive.form.PDAcroForm
import com.tom_roush.pdfbox.pdmodel.interactive.form.PDCheckBox
import com.tom_roush.pdfbox.pdmodel.interactive.form.PDTextField
import com.tom_roush.pdfbox.text.PDFTextStripper
import dev.toolbox.core.processing.PdfOperation
import dev.toolbox.core.processing.PdfOptions
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import java.io.File

@RunWith(AndroidJUnit4::class)
class PdfMarkupTest {
    private val context = InstrumentationRegistry.getInstrumentation().targetContext
    @get:Rule val folder = TemporaryFolder(context.cacheDir)

    @Before fun init() = PDFBoxResourceLoader.init(context)

    @Test fun drawnSignatureKeepsPenLiftsAndUsesVisibleCoordinatesAfterRotation() = runBlocking {
        val source = fixture { doc ->
            doc.getPage(0).cropBox = PDRectangle(10f, 10f, 140f, 100f)
            doc.getPage(0).rotation = 90
        }
        val result = runTool(PdfOptions(PdfOperation.SIGN, pages = "1", mode = "draw",
            region = listOf(.1f, .1f, .9f, .5f), points = "0,0.5 0.3,0.5;0.7,0.5 1,0.5"), source)
        inspectPixels(result) { bitmap ->
            assertEquals(100, bitmap.width)
            assertEquals(140, bitmap.height)
            fun darkIn(x: Int) = (39..45).any { Color.red(bitmap.getPixel(x, it)) < 180 }
            assertTrue(darkIn(20))
            assertFalse(darkIn(50))
            assertTrue(darkIn(80))
        }
        inspectPixels(result, 1) { assertEquals(Color.WHITE, it.getPixel(20, 42)) }
    }

    @Test fun importedSignatureEmbedsPngAndJpegInsideTheSelectedRegion() = runBlocking {
        val source = fixture()
        for (format in listOf(Bitmap.CompressFormat.PNG, Bitmap.CompressFormat.JPEG)) {
            val file = folder.newFile()
            val image = Bitmap.createBitmap(10, 10, Bitmap.Config.ARGB_8888)
            try {
                image.eraseColor(Color.BLUE)
                file.outputStream().use { assertTrue(image.compress(format, 95, it)) }
            } finally { image.recycle() }
            val result = runTool(PdfOptions(PdfOperation.SIGN, mode = "image", region = listOf(.25f, .25f, .75f, .75f)), source, file)
            inspectPixels(result) {
                val center = it.getPixel(80, 60)
                assertTrue(Color.blue(center) > 220 && Color.red(center) < 20)
                assertEquals(Color.WHITE, it.getPixel(4, 4))
            }
        }
    }

    @Test fun everyAnnotationModeWritesAnEditableSubtypeAndEmbeddedAppearance() = runBlocking {
        val source = fixture()
        val subtypes = mapOf("highlight" to "Highlight", "underline" to "Underline", "strike" to "StrikeOut", "comment" to "Text",
            "rectangle" to "Square", "ellipse" to "Circle", "text" to "FreeText")
        for ((mode, subtype) in subtypes) {
            val result = runTool(PdfOptions(PdfOperation.ANNOTATE, mode = mode, pages = "2", value = "Review",
                region = listOf(.1f, .1f, .9f, .5f)), source)
            PDDocument.load(result).use { doc ->
                assertTrue(doc.getPage(0).annotations.isEmpty())
                val annotation = doc.getPage(1).annotations.single()
                assertEquals(subtype, annotation.subtype)
                assertEquals("Review", annotation.contents)
                assertTrue(annotation.isPrinted)
                assertEquals(16f, annotation.rectangle.lowerLeftX, .01f)
                val ap = requireNotNull(annotation.normalAppearanceStream)
                assertTrue(ap.cosObject.length > 0)
                if (mode in listOf("highlight", "underline", "strike")) assertEquals(8,
                    (annotation as com.tom_roush.pdfbox.pdmodel.interactive.annotation.PDAnnotationTextMarkup).quadPoints.size)
            }
            if (mode != "comment") {
                val flat = runTool(PdfOptions(PdfOperation.FLATTEN), result)
                inspectPixels(flat, 1) { image ->
                    assertTrue("Visible $mode", (12..60).any { y -> (16..144).any { x -> image.getPixel(x, y) != Color.WHITE } })
                }
            }
        }
    }

    @Test fun watermarkAndPageTemplatesAreReadableOnlyOnTargetPages() = runBlocking {
        val source = fixture()
        val marked = runTool(PdfOptions(PdfOperation.WATERMARK, value = "Café", pages = "2"), source)
        assertEquals(listOf("", "Café"), pageTexts(marked))
        for (mode in listOf("header", "footer")) {
            val numbered = runTool(PdfOptions(PdfOperation.HEADER_FOOTER, mode = mode, value = "Page {page} of {pages}"), source)
            assertEquals(listOf("Page 1 of 2", "Page 2 of 2"), pageTexts(numbered))
            inspectPixels(numbered) { bitmap ->
                val yRange = if (mode == "header") 0..12 else 107..119
                assertTrue(yRange.any { y -> (0 until bitmap.width).any { x -> bitmap.getPixel(x, y) != Color.WHITE } })
            }
        }
    }

    @Test fun fillAndFlattenRetainFieldValuesAndWidgetAppearance() = runBlocking {
        val source = formPdf()
        val filled = runTool(PdfOptions(PdfOperation.FILL_FORM, value = "name=Alice\napproved=on"), source)
        PDDocument.load(filled).use { doc ->
            val form = requireNotNull(doc.documentCatalog.acroForm)
            assertEquals("Alice", form.getField("name").valueAsString)
            assertTrue((form.getField("approved") as PDCheckBox).isChecked)
        }
        val cleared = runTool(PdfOptions(PdfOperation.FILL_FORM, value = "approved=off"), filled)
        PDDocument.load(cleared).use { assertFalse((it.documentCatalog.acroForm.getField("approved") as PDCheckBox).isChecked) }
        val flat = runTool(PdfOptions(PdfOperation.FLATTEN), filled)
        PDDocument.load(flat).use { doc ->
            assertNull(doc.documentCatalog.acroForm)
            assertTrue(doc.getPage(0).annotations.isEmpty())
            assertTrue(PDFTextStripper().getText(doc).contains("Alice"))
        }
        inspectPixels(flat) { image -> assertEquals(Color.BLACK, image.getPixel(125, 25)) }
    }

    @Test fun refusesMissingFieldAndUnsupportedAnnotationWithoutPublishingPartialOutput() {
        val source = formPdf()
        val notes = fixture { it.getPage(0).annotations.add(PDAnnotationText().apply { contents = "Private note"; rectangle = PDRectangle(20f, 20f) }) }
        for ((options, input) in listOf(PdfOptions(PdfOperation.FILL_FORM, value = "name=Changed\nmissing=fail") to source,
            PdfOptions(PdfOperation.FLATTEN) to notes)) {
            val out = folder.newFile()
            assertThrows(IllegalArgumentException::class.java) { runBlocking { processPdfMarkup(options, input, null, out) {} } }
            assertFalse(out.exists() && out.length() > 0)
        }
        PDDocument.load(source).use { assertEquals("Before", it.documentCatalog.acroForm.getField("name").valueAsString) }
    }

    @Test fun redactionProducesOnlySanitizedPixelsAndDropsAllSourceMetadataAndText() = runBlocking {
        val source = fixture { doc ->
            doc.documentInformation.title = "sensitive-source-metadata"
            doc.documentCatalog.cosObject.setItem(COSName.NAMES, COSDictionary().apply { setString("Private", "sensitive-attachment") })
            for (page in doc.pages) PDPageContentStream(doc, page).use { stream ->
                stream.setNonStrokingColor(1f, 0f, 0f)
                stream.addRect(0f, 0f, 160f, 120f)
                stream.fill()
                stream.beginText()
                stream.setNonStrokingColor(1f)
                stream.setFont(PDType1Font.HELVETICA, 12f)
                stream.newLineAtOffset(10f, 90f)
                stream.showText("PRIVATE")
                stream.endText()
            }
        }
        val result = runTool(PdfOptions(PdfOperation.REDACT, pages = "1", region = listOf(0f, 0f, .5f, .5f)), source)
        PDDocument.load(result).use { doc ->
            assertNull(doc.documentInformation.title)
            assertNull(doc.documentCatalog.names)
            assertTrue(PDFTextStripper().getText(doc).isBlank())
            for ((idx, page) in doc.pages.withIndex()) {
                assertTrue(page.resources.fontNames.none())
                assertTrue(page.annotations.isEmpty())
                val image = page.resources.getXObject(page.resources.xObjectNames.single()) as PDImageXObject
                assertNull(image.softMask)
                assertNull(image.mask)
                assertEquals(320, image.width)
                val pixels = image.image
                try {
                    if (idx == 0) for (y in 0 until 120) for (x in 0 until 160) assertEquals(Color.BLACK, pixels.getPixel(x, y))
                    else assertEquals(Color.RED, pixels.getPixel(5, 5))
                    assertEquals(Color.RED, pixels.getPixel(280, 190))
                } finally { pixels.recycle() }
            }
        }
        val raw = result.readBytes().toString(Charsets.ISO_8859_1)
        assertFalse(raw.contains("sensitive-"))
        assertFalse(raw.contains("PRIVATE"))
    }

    @Test fun comparisonMarksChangedPixelsAndMissingPagesWhileKeepingIdenticalAreasNeutral() = runBlocking {
        val first = fixture()
        val second = fixture { doc ->
            doc.removePage(1)
            PDPageContentStream(doc, doc.getPage(0)).use { stream ->
                stream.addRect(10f, 10f, 30f, 30f)
                stream.fill()
            }
        }
        val result = runTool(PdfOptions(PdfOperation.COMPARE), first, second)
        val changed = Color.rgb(220, 0, 125)
        inspectPixels(result) {
            assertEquals(changed, it.getPixel(20, 100))
            assertEquals(Color.WHITE, it.getPixel(60, 60))
        }
        inspectPixels(result, 1) { assertEquals(changed, it.getPixel(50, 50)) }
    }

    @Test fun cancellationDiscardsRasterOutput() {
        val out = folder.newFile()
        assertThrows(CancellationException::class.java) {
            runBlocking { processPdfMarkup(PdfOptions(PdfOperation.REDACT), fixture(), null, out) { throw CancellationException() } }
        }
        assertFalse(out.exists() && out.length() > 0)
    }

    private suspend fun runTool(options: PdfOptions, source: File, second: File? = null): File {
        val out = folder.newFile()
        PdfDocumentEngine(context).processInputs(options, listOfNotNull(source, second), null, out) {}
        return out
    }

    private fun fixture(setup: (PDDocument) -> Unit = {}): File = folder.newFile().also { file ->
        PDDocument().use { doc ->
            repeat(2) { doc.addPage(PDPage(PDRectangle(160f, 120f))) }
            setup(doc)
            doc.save(file)
        }
    }

    private fun formPdf(): File = fixture { doc ->
        val form = PDAcroForm(doc)
        doc.documentCatalog.acroForm = form
        form.defaultResources = PDResources().apply { put(COSName.getPDFName("Helv"), PDType1Font.HELVETICA) }
        form.defaultAppearance = "/Helv 12 Tf 0 g"
        val text = PDTextField(form)
        text.partialName = "name"
        val check = PDCheckBox(form)
        check.partialName = "approved"
        val page = doc.getPage(0)
        val nameWidget = text.widgets.single()
        nameWidget.rectangle = PDRectangle(10f, 82f, 90f, 22f)
        nameWidget.page = page
        val boxWidget = check.widgets.single()
        boxWidget.rectangle = PDRectangle(115f, 85f, 20f, 20f)
        boxWidget.page = page
        val normal = COSDictionary()
        for (state in listOf("Off", "Yes")) {
            val ap = PDAppearanceStream(doc).apply { bBox = PDRectangle(20f, 20f); resources = PDResources() }
            PDPageContentStream(doc, ap).use {
                it.setNonStrokingColor(if (state == "Yes") 0f else 1f)
                it.addRect(0f, 0f, 20f, 20f)
                it.fill()
            }
            normal.setItem(state, ap)
        }
        boxWidget.appearance = PDAppearanceDictionary().apply { cosObject.setItem(COSName.N, normal) }
        boxWidget.setAppearanceState("Off")
        form.fields.add(text)
        form.fields.add(check)
        page.annotations.add(nameWidget)
        page.annotations.add(boxWidget)
        text.value = "Before"
    }

    private fun pageTexts(file: File): List<String> = PDDocument.load(file).use { doc ->
        (1..doc.numberOfPages).map { page -> PDFTextStripper().apply { startPage = page; endPage = page }.getText(doc).trim() }
    }

    private fun inspectPixels(file: File, page: Int = 0, read: (Bitmap) -> Unit) {
        PdfRenderer(ParcelFileDescriptor.open(file, ParcelFileDescriptor.MODE_READ_ONLY)).use { renderer ->
            renderer.openPage(page).use {
                val pixels = Bitmap.createBitmap(it.width, it.height, Bitmap.Config.ARGB_8888)
                try {
                    pixels.eraseColor(Color.WHITE)
                    it.render(pixels, null, null, PdfRenderer.Page.RENDER_MODE_FOR_DISPLAY)
                    read(pixels)
                } finally { pixels.recycle() }
            }
        }
    }
}
