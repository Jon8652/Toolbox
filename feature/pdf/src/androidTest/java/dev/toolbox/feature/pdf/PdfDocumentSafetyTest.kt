package dev.toolbox.feature.pdf

import android.graphics.BitmapFactory
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.tom_roush.pdfbox.android.PDFBoxResourceLoader
import com.tom_roush.pdfbox.cos.COSArray
import com.tom_roush.pdfbox.cos.COSDictionary
import com.tom_roush.pdfbox.cos.COSName
import com.tom_roush.pdfbox.pdmodel.PDDocument
import com.tom_roush.pdfbox.pdmodel.PDPage
import com.tom_roush.pdfbox.pdmodel.PDPageContentStream
import com.tom_roush.pdfbox.pdmodel.common.PDRectangle
import com.tom_roush.pdfbox.pdmodel.encryption.AccessPermission
import com.tom_roush.pdfbox.pdmodel.encryption.StandardProtectionPolicy
import com.tom_roush.pdfbox.pdmodel.font.PDType1Font
import com.tom_roush.pdfbox.pdmodel.interactive.annotation.PDAnnotationText
import com.tom_roush.pdfbox.pdmodel.interactive.form.PDAcroForm
import com.tom_roush.pdfbox.pdmodel.interactive.form.PDSignatureField
import dev.toolbox.core.processing.PdfOperation
import dev.toolbox.core.processing.PdfOptions
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import java.io.File
import java.io.IOException
import java.util.zip.ZipFile

@RunWith(AndroidJUnit4::class)
class PdfDocumentSafetyTest {
    private val context = InstrumentationRegistry.getInstrumentation().targetContext
    @get:Rule val folder = TemporaryFolder(context.cacheDir)

    @Before fun loadResources() = PDFBoxResourceLoader.init(context)

    @Test fun structuralEditsRefuseDocumentLevelNavigationAndForms() {
        for (key in listOf("AcroForm", "Outlines", "Names", "Dests", "StructTreeRoot", "PageLabels",
            "Threads", "OpenAction", "Perms", "Collection")) {
            val input = fixture { document ->
                val value = if (key == "Threads") COSArray() else COSDictionary()
                document.documentCatalog.cosObject.setItem(COSName.getPDFName(key), value)
            }
            assertRejected(input, IllegalArgumentException::class.java) { output ->
                PdfDocumentEngine(context).process(PdfOptions(PdfOperation.EXTRACT, pages = "1"), input, output) {}
            }
        }
    }

    @Test fun pageStructuralEditsAndSplitsRefuseAnnotationsIncludingOnUnselectedPages() {
        val input = annotatedFixture()
        for (options in listOf(
            PdfOptions(PdfOperation.EXTRACT, pages = "1"),
            PdfOptions(PdfOperation.DELETE, pages = "1"),
            PdfOptions(PdfOperation.REORDER, pages = "2,1"),
            PdfOptions(PdfOperation.INSERT_BLANK),
            PdfOptions(PdfOperation.SPLIT_RANGES, pages = "1;2"),
            PdfOptions(PdfOperation.SPLIT_COUNT),
        )) {
            assertRejected(input, IllegalArgumentException::class.java) { output ->
                PdfDocumentEngine(context).process(options, input, output) {}
            }
        }
    }

    @Test fun pageGeometryEditsRefuseSignatureFieldsAndDocumentCertificationReferences() {
        val withField = fixture { document ->
            val form = PDAcroForm(document)
            document.documentCatalog.acroForm = form
            val field = PDSignatureField(form)
            // A field value is sufficient to signal a signature. This tool does not validate certificates.
            field.cosObject.setItem(COSName.V, COSDictionary().apply { setName(COSName.TYPE, "Sig") })
            form.fields.add(field)
        }
        val withCertification = fixture { document ->
            val permissions = COSDictionary()
            permissions.setItem(COSName.getPDFName("DocMDP"), COSDictionary().apply { setName(COSName.TYPE, "Sig") })
            document.documentCatalog.cosObject.setItem(COSName.getPDFName("Perms"), permissions)
        }
        for (input in listOf(withField, withCertification)) {
            for (options in listOf(PdfOptions(PdfOperation.ROTATE), PdfOptions(PdfOperation.CROP, margins = listOf(1f, 1f, 1f, 1f)))) {
                assertRejected(input, IllegalArgumentException::class.java) { output ->
                    PdfDocumentEngine(context).process(options, input, output) {}
                }
            }
        }
    }

    @Test fun rejectsBothPasswordGatedAndEmptyUserPasswordEncryption() {
        for (userPassword in listOf("open-test-fixture", "")) {
            val input = fixture { doc ->
                doc.protect(StandardProtectionPolicy("owner-test-fixture", userPassword, AccessPermission()).apply {
                    encryptionKeyLength = 128
                    isPreferAES = true
                })
            }
            val expected = if (userPassword.isEmpty()) IllegalArgumentException::class.java else IOException::class.java
            assertRejected(input, expected) { output ->
                PdfDocumentEngine(context).process(PdfOptions(PdfOperation.TEXT), input, output) {}
            }
            assertRejected(input, expected) { output ->
                PdfMergeEngine(context).process(listOf(input, fixture {}), output, 80) {}
            }
        }
    }

    @Test fun annotatedDocumentsCanBeReadWithoutModifyingTheInput() = runBlocking {
        val input = annotatedFixture()
        val original = input.readBytes()
        val engine = PdfDocumentEngine(context)
        val text = folder.newFile()
        engine.process(PdfOptions(PdfOperation.TEXT), input, text) {}
        assertTrue(text.readText().contains("Read this page"))

        val report = folder.newFile()
        engine.process(PdfOptions(PdfOperation.PROPERTIES), input, report) {}
        assertTrue(report.readLines().contains("Pages\t2"))

        val images = folder.newFile()
        engine.process(PdfOptions(PdfOperation.RENDER, pages = "2"), input, images) {}
        ZipFile(images).use { zip ->
            val opts = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            zip.getInputStream(zip.getEntry("page-0002.png")).use { BitmapFactory.decodeStream(it, null, opts) }
            assertEquals(110, opts.outWidth)
            assertEquals(90, opts.outHeight)
        }
        assertArrayEquals(original, input.readBytes())
    }

    @Test fun inconsistentDeclaredPageCountFailsBeforeExtraction() {
        val input = fixture { document -> document.pages.cosObject.setInt(COSName.COUNT, 1) }
        assertRejected(input, IllegalArgumentException::class.java) { output ->
            PdfDocumentEngine(context).process(PdfOptions(PdfOperation.TEXT), input, output) {}
        }
    }

    @Test fun splitProtectsLayerAndOutputIntentSettingsWhileRotationRetainsThem() {
        for (key in listOf("OCProperties", "OutputIntents")) {
            val input = fixture { document ->
                val settings = if (key == "OCProperties") {
                    COSDictionary().apply { setItem(COSName.getPDFName("OCGs"), COSArray()) }
                } else {
                    COSArray().apply { add(COSDictionary().apply { setName(COSName.TYPE, "OutputIntent") }) }
                }
                document.documentCatalog.cosObject.setItem(COSName.getPDFName(key), settings)
            }
            for (options in listOf(PdfOptions(PdfOperation.SPLIT_COUNT), PdfOptions(PdfOperation.SPLIT_RANGES, pages = "2;1"))) {
                assertRejected(input, IllegalArgumentException::class.java) { output ->
                    PdfDocumentEngine(context).process(options, input, output) {}
                }
            }
            val rotated = folder.newFile()
            runBlocking { PdfDocumentEngine(context).process(PdfOptions(PdfOperation.ROTATE, pages = "2"), input, rotated) {} }
            PDDocument.load(rotated).use { pdf ->
                assertEquals(90, pdf.getPage(1).rotation)
                assertTrue(pdf.documentCatalog.cosObject.containsKey(COSName.getPDFName(key)))
            }
        }
    }

    private fun annotatedFixture(): File = fixture { doc ->
        doc.getPage(1).annotations.add(PDAnnotationText().apply {
            rectangle = PDRectangle(5f, 5f, 15f, 15f)
            contents = "Note on page two"
        })
    }

    private fun fixture(configure: (PDDocument) -> Unit): File {
        val file = folder.newFile()
        PDDocument().use { doc ->
            doc.addPage(PDPage(PDRectangle(100f, 90f)))
            doc.addPage(PDPage(PDRectangle(110f, 90f)))
            PDPageContentStream(doc, doc.getPage(0)).use { stream ->
                stream.beginText()
                stream.setFont(PDType1Font.HELVETICA, 10f)
                stream.newLineAtOffset(2f, 20f)
                stream.showText("Read this page")
                stream.endText()
            }
            configure(doc)
            doc.save(file)
        }
        return file
    }

    private fun <T : Throwable> assertRejected(input: File, expected: Class<T>, run: suspend (File) -> Unit) {
        val original = input.readBytes()
        val output = folder.newFile()
        assertThrows(expected) { runBlocking { run(output) } }
        assertFalse(output.exists() && output.length() > 0)
        assertArrayEquals(original, input.readBytes())
    }
}
