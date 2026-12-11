package dev.toolbox.feature.convert

import android.graphics.Bitmap
import android.graphics.Color
import android.graphics.pdf.PdfRenderer
import android.os.ParcelFileDescriptor
import androidx.exifinterface.media.ExifInterface
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.tom_roush.pdfbox.android.PDFBoxResourceLoader
import com.tom_roush.pdfbox.pdmodel.PDDocument
import com.tom_roush.pdfbox.pdmodel.PDPage
import com.tom_roush.pdfbox.pdmodel.PDPageContentStream
import com.tom_roush.pdfbox.pdmodel.font.PDType1Font
import com.tom_roush.pdfbox.text.PDFTextStripper
import dev.toolbox.core.processing.ConvertOperation
import dev.toolbox.core.processing.ConvertOperation.*
import dev.toolbox.feature.text.TableData
import java.io.File
import java.nio.file.Files
import java.util.zip.ZipEntry
import java.util.zip.ZipFile
import java.util.zip.ZipOutputStream
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.*
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class DocumentConversionsTest {
    private val context = InstrumentationRegistry.getInstrumentation().targetContext
    private val dir = Files.createTempDirectory(context.cacheDir.toPath(), "convert-").toFile()
    private val docs = DocumentConversions(context)
    private val rel = "http://schemas.openxmlformats.org/officeDocument/2006/relationships"
    private val relationships = "http://schemas.openxmlformats.org/package/2006/relationships"
    private val w = "http://schemas.openxmlformats.org/wordprocessingml/2006/main"
    private val p = "http://schemas.openxmlformats.org/presentationml/2006/main"
    private val a = "http://schemas.openxmlformats.org/drawingml/2006/main"

    @Before fun initialize() { PDFBoxResourceLoader.init(context) }
    @After fun removeFiles() { dir.deleteRecursively() }

    private suspend fun convert(op: ConvertOperation, vararg files: File): File {
        val result = File(dir, "converted-${op.name}.${op.extension}")
        val reported = mutableListOf<Int>()
        docs.process(op,files.toList(),result) { reported += it }
        assertEquals(0, reported.first())
        assertEquals(100, reported.last())
        assertEquals(reported.sorted(), reported)
        return result
    }

    private fun pdfText(file: File): List<String> = PDDocument.load(file).use { doc ->
        (1..doc.numberOfPages).map { page ->
            PDFTextStripper().apply { startPage = page; endPage = page }.getText(doc).trim()
        }
    }

    private fun simplePdf(vararg text: String): File = File(dir, "input.pdf").also { file ->
        PDDocument().use { doc ->
            for (value in text) {
                val page = PDPage()
                doc.addPage(page)
                if (value.isNotEmpty()) PDPageContentStream(doc,page).use {
                    it.beginText()
                    it.setFont(PDType1Font.HELVETICA,12f)
                    it.newLineAtOffset(40f, 600f)
                    it.showText(value)
                    it.endText()
                }
            }
            doc.save(file)
        }
    }

    private fun pkg(name: String, members: Map<String,String>): File = File(dir,name).also { file ->
        ZipOutputStream(file.outputStream()).use { zip ->
            members.forEach { (path, contents) ->
                zip.putNextEntry(ZipEntry(path))
                zip.write(contents.toByteArray())
                zip.closeEntry()
            }
        }
    }

    private fun office(part: String, contentType: String, contents: String): Map<String,String> = mapOf(
        "[Content_Types].xml" to """<Types xmlns="http://schemas.openxmlformats.org/package/2006/content-types"><Override PartName="/$part" ContentType="application/vnd.openxmlformats-officedocument.$contentType.main+xml"/></Types>""",
        "_rels/.rels" to """<Relationships xmlns="$relationships"><Relationship Id="main" Type="$rel/officeDocument" Target="$part"/></Relationships>""",
        part to contents,
    )

    private fun bitmapFile(name: String, color: Int, jpeg: Boolean): File = File(dir,name).also { file ->
        val image = Bitmap.createBitmap(80,40, Bitmap.Config.ARGB_8888)
        try {
            image.eraseColor(color)
            file.outputStream().use { assertTrue(image.compress(if (jpeg) Bitmap.CompressFormat.JPEG else Bitmap.CompressFormat.PNG,95,it)) }
        } finally { image.recycle() }
    }

    @Test fun imagePdfKeepsOrderAndDisplaysExifOrientation() = runBlocking {
        val red = bitmapFile("red.jpg",Color.RED,true)
        ExifInterface(red).apply {
            setAttribute(ExifInterface.TAG_ORIENTATION, ExifInterface.ORIENTATION_ROTATE_90.toString())
            saveAttributes()
        }
        val blue = bitmapFile("blue.png",Color.BLUE,false)
        val output = convert(IMAGE_PDF,red,blue)
        PdfRenderer(ParcelFileDescriptor.open(output,ParcelFileDescriptor.MODE_READ_ONLY)).use { reader ->
            assertEquals(2,reader.pageCount)
            for (index in 0..1) reader.openPage(index).use { page ->
                assertEquals(index == 0,page.height > page.width)
                val bitmap = Bitmap.createBitmap(page.width,page.height,Bitmap.Config.ARGB_8888)
                try {
                    page.render(bitmap,null,null,PdfRenderer.Page.RENDER_MODE_FOR_DISPLAY)
                    val c = bitmap.getPixel(page.width/2,page.height/2)
                    assertTrue(if (index == 0) Color.red(c) > 235 && Color.blue(c) < 25 else Color.blue(c) > 235)
                } finally { bitmap.recycle() }
            }
        }
    }

    @Test fun pdfHtmlEscapesContentAndKeepsEmptyPageBoundaries() = runBlocking {
        val input = simplePdf("one <script> &", "", "third page")
        val html = convert(PDF_HTML,input).readText()
        assertEquals(3, Regex("<section ").findAll(html).count())
        assertTrue(html.contains("&lt;script&gt; &amp;"))
        assertFalse(html.contains("<script>"))
        assertTrue(html.indexOf("third page") > html.indexOf("one "))
    }

    @Test fun pdfEpubExportsOrderedEscapedChapters() = runBlocking {
        val book = convert(PDF_EPUB,simplePdf("First & second","Last page"))
        ZipFile(book).use { zip ->
            assertEquals("application/epub+zip", zip.getInputStream(zip.getEntry("mimetype")).bufferedReader().use { it.readText() })
            for ((path,value) in listOf("EPUB/page-1.xhtml" to "First &amp; second", "EPUB/page-2.xhtml" to "Last page")) {
                assertTrue(zip.getInputStream(zip.getEntry(path)).bufferedReader().use { it.readText() }.contains(value))
            }
        }
    }

    @Test fun markdownExportsOrderedLiteralTextAndKeepsTheScannedPageNumber() = runBlocking {
        val source = simplePdf("# Café [one] & two", "", "1. Final <page>")
        val result = convert(PDF_MARKDOWN, source)
        assertEquals("## Page 1\n\n\\# Café \\[one\\] &amp; two\n\n## Page 2\n\n## Page 3\n\n1\\. Final &lt;page&gt;\n", result.readText())
        val rendered = dev.toolbox.feature.text.MarkupTools.markdown(result.readText(), "HTML")
        assertTrue(rendered, "<h2>Page 2</h2>" in rendered && "<p>1. Final &lt;page&gt;</p>" in rendered)
    }

    @Test fun markdownDistinguishesWrappedLinesFromSeparateParagraphs() = runBlocking {
        val file = File(dir, "poem.pdf")
        PDDocument().use { document ->
            val page = PDPage()
            document.addPage(page)
            PDPageContentStream(document, page).use { drawing ->
                drawing.beginText()
                drawing.setFont(PDType1Font.HELVETICA, 12f)
                drawing.newLineAtOffset(48f, 700f)
                drawing.showText("First line")
                drawing.newLineAtOffset(0f, -14f)
                drawing.showText("Wrap")
                drawing.newLineAtOffset(0f, -50f)
                drawing.showText("New paragraph")
                drawing.endText()
            }
            document.save(file)
        }
        assertEquals("## Page 1\n\nFirst line\nWrap\n\nNew paragraph\n", convert(PDF_MARKDOWN, file).readText())
    }

    @Test fun markdownRejectsImageOnlyOrEncryptedPdfsAndCleansUpAfterCancellation() = runBlocking {
        val scan = convert(IMAGE_PDF, bitmapFile("scanned.png", Color.RED, false))
        val text = simplePdf("Exportable content")
        val encrypted = File(dir, "encrypted.pdf")
        PDDocument.load(text).use { pdf ->
            val permission = com.tom_roush.pdfbox.pdmodel.encryption.AccessPermission().apply { setCanExtractContent(false) }
            pdf.protect(com.tom_roush.pdfbox.pdmodel.encryption.StandardProtectionPolicy("owner", "", permission))
            pdf.save(encrypted)
        }
        val output = File(dir, "result.md")
        for (source in listOf(scan, encrypted)) {
            assertTrue(runCatching { docs.process(PDF_MARKDOWN, listOf(source), output) {} }.isFailure)
            assertFalse(output.exists())
        }
        val stopped = runCatching {
            docs.process(PDF_MARKDOWN, listOf(text), output) { if (it >= 65) throw CancellationException("Cancel") }
        }
        assertTrue(stopped.exceptionOrNull() is CancellationException)
        assertFalse(output.exists())
    }

    @Test fun htmlPdfIncludesReadableContentAndOmitsInactiveResources() = runBlocking {
        val input = File(dir,"input.html").apply {
            writeText("""<h1>Chapter</h1><p>Safe <b>body</b> &amp; <img src="https://example.invalid/no" alt="map"></p><script>unwanted()</script>""")
        }
        val text = pdfText(convert(HTML_PDF,input)).single()
        assertTrue(text.contains("Chapter") && text.contains("Safe body & map"))
        assertFalse(text.contains("unwanted") || text.contains("example.invalid"))
    }

    @Test fun markdownPdfPaginatesThroughTheLastParagraph() = runBlocking {
        val input = File(dir,"input.md").apply {
            writeText("# Heading\n\n" + (1..85).joinToString("\n\n") { "Paragraph **item$it**." } + "\n\nFinal marker")
        }
        val pages = pdfText(convert(MARKDOWN_PDF,input))
        assertTrue(pages.size > 1)
        assertTrue(pages.first().contains("Heading") && pages.last().contains("Final marker"))
        assertEquals(1, Regex("Final marker").findAll(pages.joinToString()).count())
    }

    @Test fun docxPdfReadsPackageRelationshipAndOrderedTextRunsAndTableCells() = runBlocking {
        val body = """<w:document xmlns:w="$w"><w:body><w:p><w:r><w:t>First</w:t></w:r><w:r><w:t xml:space="preserve"> word</w:t></w:r></w:p><w:tbl><w:tr><w:tc><w:p><w:r><w:t>Left</w:t></w:r></w:p></w:tc><w:tc><w:p><w:r><w:t>Right</w:t></w:r></w:p></w:tc></w:tr></w:tbl></w:body></w:document>"""
        val input = pkg("input.docx",office("word/custom.xml","wordprocessingml.document", body))
        val text = pdfText(convert(DOCX_PDF,input)).single()
        assertTrue(text.contains("First word"))
        assertTrue(text.contains("Left | Right"))
    }

    @Test fun xlsxPdfPrintsAllCellsAcrossColumnBands() = runBlocking {
        val input = File(dir,"input.xlsx").apply {
            writeBytes(TableData.exportWorkbook("One,B,C,D,E,F,G,H,LastColumn\r\n\"x,y\",2,3,4,5,6,7,8,LastValue"))
        }
        val pages = pdfText(convert(XLSX_PDF,input))
        assertEquals(2,pages.size)
        assertTrue(pages.first().contains("One") && pages.first().contains("x,y"))
        assertTrue(pages.last().contains("LastColumn") && pages.last().contains("LastValue"))
    }

    @Test fun pptxPdfUsesSlideRelationshipsAndExplicitPresentationOrder() = runBlocking {
        val ppt = """<p:presentation xmlns:p="$p" xmlns:r="$rel"><p:sldIdLst><p:sldId id="258" r:id="two"/><p:sldId id="257" r:id="one"/></p:sldIdLst></p:presentation>"""
        fun slide(text: String) = """<p:sld xmlns:p="$p" xmlns:a="$a"><p:cSld><p:spTree><p:sp><p:txBody><a:p><a:r><a:t>$text</a:t></a:r></a:p></p:txBody></p:sp></p:spTree></p:cSld></p:sld>"""
        val input = pkg("input.pptx", office("ppt/presentation.xml","presentationml.presentation",ppt) + mapOf(
            "ppt/_rels/presentation.xml.rels" to """<Relationships xmlns="$relationships"><Relationship Id="one" Type="$rel/slide" Target="slides/one.xml"/><Relationship Id="two" Type="$rel/slide" Target="slides/two.xml"/></Relationships>""",
            "ppt/slides/one.xml" to slide("Last"), "ppt/slides/two.xml" to slide("First"),
        ))
        assertEquals(listOf("First","Last"),pdfText(convert(PPTX_PDF,input)))
    }

    private val epubParts get() = mapOf(
        "mimetype" to "application/epub+zip",
        "META-INF/container.xml" to """<container xmlns="urn:oasis:names:tc:opendocument:xmlns:container"><rootfiles><rootfile full-path="OEBPS/book.opf"/></rootfiles></container>""",
        "OEBPS/book.opf" to """<package xmlns="http://www.idpf.org/2007/opf" version="3.0"><manifest><item id="a" href="a.xhtml" media-type="application/xhtml+xml"/><item id="b" href="b.xhtml" media-type="application/xhtml+xml"/></manifest><spine><itemref idref="b"/><itemref idref="a"/></spine></package>""",
        "OEBPS/a.xhtml" to """<html xmlns="http://www.w3.org/1999/xhtml"><body><p>After</p></body></html>""",
        "OEBPS/b.xhtml" to """<html xmlns="http://www.w3.org/1999/xhtml"><body><p>Before</p></body></html>""",
    )

    @Test fun epubPdfReadsXhtmlInSpineOrder() = runBlocking {
        assertEquals(listOf("Before","After"),pdfText(convert(EPUB_PDF,pkg("book.epub",epubParts))))
    }

    @Test fun unsupportedScanEncryptedBookAndNontextOfficeContentFailCleanly() = runBlocking {
        val badDoc = """<w:document xmlns:w="$w"><w:body><w:p><w:r><w:drawing/></w:r></w:p></w:body></w:document>"""
        val encrypted = pkg("locked.epub",epubParts + ("META-INF/encryption.xml" to "<encryption/>"))
        val external = pkg("external.epub", epubParts + ("OEBPS/book.opf" to epubParts.getValue("OEBPS/book.opf").replace("b.xhtml","https://example.invalid/b.xhtml")))
        val plainSheet = File(dir,"sheet.xlsx").apply { writeBytes(TableData.exportWorkbook("private")) }
        val sheetParts = ZipFile(plainSheet).use { zip ->
            zip.entries().asSequence().associate { it.name to zip.getInputStream(it).bufferedReader().use { reader -> reader.readText() } }
        }
        val worksheet = "xl/worksheets/sheet1.xml"
        val hidden = pkg("hidden.xlsx",sheetParts + (worksheet to sheetParts.getValue(worksheet).replace("<row r=", "<row hidden=\"1\" r=")))
        val formula = pkg("formula.xlsx",sheetParts + (worksheet to sheetParts.getValue(worksheet).replace("<is>", "<f>1+1</f><is>")))
        val tests = listOf(PDF_HTML to simplePdf(""), EPUB_PDF to encrypted, EPUB_PDF to external,
            XLSX_PDF to hidden, XLSX_PDF to formula,
            DOCX_PDF to pkg("picture.docx",office("word/document.xml","wordprocessingml.document", badDoc)))
        for ((op,input) in tests) {
            val output = File(dir,"unused")
            assertTrue(runCatching { docs.process(op,listOf(input),output) {} }.isFailure)
            assertFalse(output.exists())
            assertTrue(input.length() > 0)
        }
    }

    @Test fun cancellationAndOccupiedDestinationPreserveSource() = runBlocking {
        val input = File(dir,"input.md").apply { writeText("# Hello\n\nBody") }
        val out = File(dir,"result.pdf")
        val cancel = runCatching {
            docs.process(MARKDOWN_PDF,listOf(input),out) { if (it >= 85) throw CancellationException("Cancel") }
        }
        assertTrue(cancel.exceptionOrNull() is CancellationException)
        assertFalse(out.exists())
        out.writeText("existing")
        assertTrue(runCatching { docs.process(MARKDOWN_PDF,listOf(input),out) {} }.isFailure)
        assertEquals("existing",out.readText())
        assertEquals("# Hello\n\nBody",input.readText())
    }
}
