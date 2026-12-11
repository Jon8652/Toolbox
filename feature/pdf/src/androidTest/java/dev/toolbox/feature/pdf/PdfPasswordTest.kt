package dev.toolbox.feature.pdf

import androidx.test.platform.app.InstrumentationRegistry
import com.tom_roush.pdfbox.cos.COSArray
import com.tom_roush.pdfbox.cos.COSDictionary
import com.tom_roush.pdfbox.pdmodel.PDDocument
import com.tom_roush.pdfbox.pdmodel.PDPage
import com.tom_roush.pdfbox.pdmodel.encryption.AccessPermission
import com.tom_roush.pdfbox.pdmodel.encryption.InvalidPasswordException
import com.tom_roush.pdfbox.pdmodel.encryption.StandardProtectionPolicy
import dev.toolbox.core.processing.PdfOperation
import dev.toolbox.core.processing.PdfOptions
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.io.IOException

class PdfPasswordTest {
    private val context = InstrumentationRegistry.getInstrumentation().targetContext
    @get:Rule val folder = TemporaryFolder(context.cacheDir)
    private val engine = PdfDocumentEngine(context)
    private fun fixture(configure: (PDDocument) -> Unit = {}): File = folder.newFile().also { file ->
        PDDocument().use { pdf ->
            pdf.addPage(PDPage())
            pdf.documentInformation.title = "Protected document fixture"
            configure(pdf)
            pdf.save(file)
        }
    }

    @Test fun protectCreatesAes256AndRequiresTheChosenPassword() = runBlocking {
        val input = fixture()
        val output = folder.newFile()
        val original = input.readBytes()
        engine.processInputs(PdfOptions(PdfOperation.PROTECT), listOf(input), "Local password!", output) {}
        assertThrows(InvalidPasswordException::class.java) { PDDocument.load(output).close() }
        PDDocument.load(output, "Local password!").use { pdf ->
            assertTrue(pdf.isEncrypted)
            assertEquals(256, pdf.encryption.length)
            assertEquals(5, pdf.encryption.version)
            assertEquals("Protected document fixture", pdf.documentInformation.title)
        }
        val restored = folder.newFile()
        engine.processInputs(PdfOptions(PdfOperation.UNLOCK), listOf(output), "Local password!", restored) {}
        PDDocument.load(restored).use { assertFalse(it.isEncrypted); assertEquals(1, it.numberOfPages) }
        assertArrayEquals(original, input.readBytes())
    }

    @Test fun removalRequiresOwnerAuthenticationEvenWhenUserHasEveryPermission() = runBlocking {
        val input = fixture { pdf ->
            pdf.protect(StandardProtectionPolicy("owner-password", "user-password", AccessPermission()).apply {
                encryptionKeyLength = 128; isPreferAES = true
            })
        }
        val before = input.readBytes()
        for ((password, error) in listOf("user-password" to IllegalArgumentException::class.java, "incorrect" to IOException::class.java)) {
            val refused = folder.newFile()
            assertThrows(error) { runBlocking { engine.processInputs(PdfOptions(PdfOperation.UNLOCK), listOf(input), password, refused) {} } }
            assertFalse(refused.exists())
        }
        val unlocked = folder.newFile()
        engine.processInputs(PdfOptions(PdfOperation.UNLOCK), listOf(input), "owner-password", unlocked) {}
        PDDocument.load(unlocked).use { assertFalse(it.isEncrypted); assertEquals("Protected document fixture", it.documentInformation.title) }
        assertArrayEquals(before, input.readBytes())
    }

    @Test fun signedPdfIsRefusedAndFormPropertiesOmitCurrentValues() {
        val input = fixture { pdf ->
            val field = COSDictionary().apply { setName("FT", "Tx"); setString("T", "contact"); setString("V", "private fixture") }
            pdf.documentCatalog.cosObject.setItem("AcroForm", COSDictionary().apply { setItem("Fields", COSArray().apply { add(field) }) })
            pdf.documentCatalog.cosObject.setItem("Perms", COSDictionary())
        }
        val output = folder.newFile()
        assertThrows(IllegalArgumentException::class.java) { runBlocking {
            engine.processInputs(PdfOptions(PdfOperation.PROTECT), listOf(input), "correct horse", output) {}
        } }
        assertFalse(output.exists())
        val report = folder.newFile()
        runBlocking { engine.process(PdfOptions(PdfOperation.PROPERTIES), input, report) {} }
        assertTrue(report.readText().contains("contact [Tx]"))
        assertFalse(report.readText().contains("private fixture"))
    }

    @Test fun propertiesDescribeUserAndOwnerAccessWithoutUnlockingTheSource() = runBlocking {
        val input = fixture { pdf ->
            pdf.protect(StandardProtectionPolicy("fixture-owner", "fixture-reader", AccessPermission().apply {
                setCanExtractContent(false)
            }).apply { encryptionKeyLength = 128; isPreferAES = true })
        }
        val original = input.readBytes()
        for ((password, role) in listOf("fixture-reader" to "User", "fixture-owner" to "Owner")) {
            val report = folder.newFile()
            engine.processInputs(PdfOptions(PdfOperation.PROPERTIES), listOf(input), password, report) {}
            val text = report.readText()
            assertTrue(text.contains("Encrypted\tYes"))
            assertTrue(text.contains("Key length (bits)\t128"))
            assertTrue(text.contains("Password access\t$role"))
            assertTrue(text.contains("Extraction allowed\t" + if (role == "User") "No" else "Yes"))
            assertFalse(text.contains(password))
        }
        assertArrayEquals(original, input.readBytes())
    }
}
