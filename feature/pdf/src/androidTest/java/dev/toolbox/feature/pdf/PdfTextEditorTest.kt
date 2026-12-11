package dev.toolbox.feature.pdf

import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.tom_roush.pdfbox.android.PDFBoxResourceLoader
import com.tom_roush.pdfbox.cos.COSDictionary
import com.tom_roush.pdfbox.cos.COSName
import com.tom_roush.pdfbox.pdmodel.PDDocument
import com.tom_roush.pdfbox.pdmodel.PDPage
import com.tom_roush.pdfbox.pdmodel.PDPageContentStream
import com.tom_roush.pdfbox.pdmodel.PDResources
import com.tom_roush.pdfbox.pdmodel.common.PDStream
import com.tom_roush.pdfbox.pdmodel.font.PDType0Font
import com.tom_roush.pdfbox.pdmodel.font.PDType1Font
import com.tom_roush.pdfbox.text.PDFTextStripper
import dev.toolbox.core.processing.PdfOperation
import dev.toolbox.core.processing.PdfOptions
import java.io.File
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class PdfTextEditorTest {
    private val context = InstrumentationRegistry.getInstrumentation().targetContext
    @get:Rule val folder = TemporaryFolder(context.cacheDir)
    private val engine = PdfDocumentEngine(context)
    private val output get() = File(folder.root, "edited.pdf")

    @Before fun resources() = PDFBoxResourceLoader.init(context)

    private fun fixture(commands: String, certified: Boolean = false): File {
        val input = folder.newFile()
        PDDocument().use { doc ->
            doc.documentInformation.title = "Fixture"
            if (certified) doc.documentCatalog.cosObject.setItem("Perms", COSDictionary())
            val shared = PDStream(doc)
            shared.createOutputStream().use { it.write(commands.toByteArray(Charsets.US_ASCII)) }
            repeat(2) {
                val page = PDPage()
                doc.addPage(page)
                page.resources = PDResources().apply { put(COSName.getPDFName("F1"), PDType1Font.HELVETICA) }
                page.setContents(shared)
            }
            doc.save(input)
        }
        return input
    }

    private fun options(find: String, replacement: String, pages: String = "1") =
        PdfOptions(PdfOperation.EDIT_TEXT, pages = pages, findText = find, replacementText = replacement)

    private fun text(doc: PDDocument, page: Int) = PDFTextStripper().apply {
        startPage = page
        endPage = page
    }.getText(doc).trim()

    @Test fun replacesRepeatedSubstringsInTextOperatorsWithoutChangingSharedPageOrGraphics() = runBlocking {
        val graphics = "0 0 1 rg 20 40 50 10 re f"
        val input = fixture("$graphics\nBT /F1 12 Tf 20 600 Td (April April) Tj 0 -30 Td [(April) -80 ( total)] TJ ET")
        val before = input.readBytes()
        engine.process(options("April", "June"), input, output) {}
        assertArrayEquals(before, input.readBytes())
        PDDocument.load(output).use { doc ->
            assertTrue(text(doc,1), text(doc,1).contains("June June"))
            assertEquals(3, Regex("June").findAll(text(doc,1)).count())
            assertFalse(text(doc,1).contains("April"))
            assertEquals(3, Regex("April").findAll(text(doc,2)).count())
            assertEquals("Fixture", doc.documentInformation.title)
            val commands = doc.getPage(0).contents.use { it.readBytes().toString(Charsets.US_ASCII) }
            assertTrue(commands, Regex("""20\s+40\s+50\s+10\s+re""").containsMatchIn(commands))
        }
    }

    @Test fun tapMapSelectsOnlyOneRepeatedRunAndPreviewMatchesTheSavedPage() = runBlocking {
        val input = fixture("BT /F1 16 Tf 20 620 Td (Repeat) Tj 0 -80 Td [(Repeat) -120 ( others)] TJ ET")
        val source = android.net.Uri.fromFile(input)
        val preview = PdfTextPreview.open(context, source)
        val before = input.readBytes()
        try {
            val first = preview.render(1, emptyList())
            assertEquals(3, first.hits.size)
            val lower = first.hits.first { it.target.operatorIndex == 1 && it.target.stringIndex == 0 }
            assertTrue(lower.bounds.centerY() > first.hits.first().bounds.centerY())
            val edit = lower.target.copy(replacement = "Edited")
            val changed = preview.render(1, listOf(edit))
            assertFalse(first.image.sameAs(changed.image))
            assertTrue(first.image.sameAs(preview.render(1, emptyList()).image))
            val options = PdfOptions(PdfOperation.EDIT_TEXT, runEdits = listOf(edit))
            engine.process(options, input, output) {}
            val saved = PdfTextPreview.open(context, android.net.Uri.fromFile(output))
            try { assertTrue("Export and preview must render identically", changed.image.sameAs(saved.render(1, emptyList()).image)) }
            finally { saved.close() }
            PDDocument.load(output).use { doc ->
                assertEquals(1, Regex("Repeat").findAll(text(doc, 1)).count())
                assertTrue(text(doc, 1).contains("Edited"))
                assertEquals(2, Regex("Repeat").findAll(text(doc, 2)).count())
            }
            assertArrayEquals(before, input.readBytes())
        } finally { preview.close() }
    }

    @Test fun rotatedCroppedPageMapsTapAndMultiplePageEditsAreVerifiedAgainstOriginalText() = runBlocking {
        val raw = fixture("BT /F1 18 Tf 80 100 Td (First) Tj 22 TL (Second) ' ET")
        val input = folder.newFile()
        PDDocument.load(raw).use { doc ->
            doc.getPage(0).apply {
                cropBox = com.tom_roush.pdfbox.pdmodel.common.PDRectangle(30f, 50f, 200f, 220f)
                rotation = 90
            }
            doc.save(input)
        }
        val session = PdfTextPreview.open(context, android.net.Uri.fromFile(input))
        try {
            val hits = session.render(1, emptyList()).hits
            assertEquals(listOf("First", "Second"), hits.map { it.target.original })
            assertTrue(hits[0].bounds.contains(53f / 220, 57f / 200))
            assertTrue(hits[1].bounds.centerX() < hits[0].bounds.centerX())
            val edits = listOf(hits[0].target.copy(replacement = ""), hits[1].target.copy(page = 2, replacement = "Other"))
            engine.process(PdfOptions(PdfOperation.EDIT_TEXT, runEdits = edits), input, output) {}
            PDDocument.load(output).use { doc ->
                // PDFTextStripper can insert line separators between rotated glyphs.
                assertEquals("Second", text(doc, 1).filterNot(Char::isWhitespace))
                assertTrue(text(doc, 2).contains("Other"))
            }
            val stale = runCatching { session.render(1, listOf(edits.first().copy(original = "Outdated"))) }.exceptionOrNull()
            assertTrue(stale?.message.orEmpty().contains("changed"))
            assertEquals("First", session.render(1, emptyList()).hits.first().target.original)
        } finally { session.close() }
    }

    @Test fun editsSubsetUnicodeTextUsingOriginalEncodedGlyphs() = runBlocking {
        val input = folder.newFile()
        PDDocument().use { doc ->
            val page = PDPage()
            doc.addPage(page)
            val font = PDFBoxResourceLoader.getStream("com/tom_roush/pdfbox/resources/ttf/LiberationSans-Regular.ttf").use { PDType0Font.load(doc,it) }
            PDPageContentStream(doc, page).use { stream ->
                stream.beginText()
                stream.setFont(font, 18f)
                stream.newLineAtOffset(30f,500f)
                stream.showText("Café été")
                stream.endText()
            }
            doc.save(input)
        }
        engine.process(options("Café", "été"), input, output) {}
        PDDocument.load(output).use { assertEquals("été été", text(it,1)) }
    }

    @Test fun emptyReplacementDeletesGlyphsFromAllSelectedPages() = runBlocking {
        val input = fixture("BT /F1 12 Tf (KeepX) Tj ET")
        engine.process(options("X", "", ""), input, output) {}
        PDDocument.load(output).use {
            assertEquals("Keep", text(it,1))
            assertEquals("Keep", text(it,2))
        }
    }

    @Test fun rejectsUnrepresentableGlyphsMissingMatchesAlternateTextAndCertifiedDocuments() = runBlocking {
        val plain = fixture("BT /F1 12 Tf (before) Tj ET")
        val alternate = fixture("/Span << /ActualText (before) >> BDC BT /F1 12 Tf (before) Tj ET EMC")
        val certified = fixture("BT /F1 12 Tf (before) Tj ET", certified = true)
        val scan = fixture("0 0 1 rg 20 40 50 10 re f")
        for ((source, settings) in listOf(plain to options("before","😀"), plain to options("missing","new"),
            alternate to options("before","new"), certified to options("before","new"), scan to options("before","new"))) {
            val failure = runCatching { engine.process(settings, source, output) {} }.exceptionOrNull()
            assertTrue(failure.toString(), failure is IllegalArgumentException || failure is java.io.IOException)
            assertFalse(output.exists())
        }
    }

    @Test fun cancelAtPageBoundaryDiscardsChangedPagesAndLeavesSourceIntact() = runBlocking {
        val input = fixture("BT /F1 12 Tf (old) Tj ET")
        val before = input.readBytes()
        val failure = runCatching {
            engine.process(options("old","new",""), input, output) { if (it > 5) throw CancellationException("stop") }
        }.exceptionOrNull()
        assertTrue(failure is CancellationException)
        assertFalse(output.exists())
        assertArrayEquals(before, input.readBytes())
    }
}
