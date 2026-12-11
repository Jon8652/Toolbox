package dev.toolbox.feature.convert

import android.content.Context
import android.graphics.pdf.PdfRenderer
import android.os.ParcelFileDescriptor
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.tom_roush.pdfbox.cos.COSDictionary
import com.tom_roush.pdfbox.pdmodel.PDDocument
import com.tom_roush.pdfbox.text.PDFTextStripper
import dev.toolbox.core.processing.ConvertOperation.PDF_PORTFOLIO
import java.io.File
import java.io.RandomAccessFile
import java.nio.file.Files
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class PdfPortfolioTest {
    private val context: Context = InstrumentationRegistry.getInstrumentation().targetContext
    private val dir = Files.createTempDirectory(context.cacheDir.toPath(), "portfolio-").toFile()
    private val documents = DocumentConversions(context)
    private val output = File(dir, "portfolio.pdf")

    @After fun clean() { dir.deleteRecursively() }

    @Test fun opensAsAnOrdinaryPdfAndAsACollectionWithEveryOriginalByte() = runBlocking {
        val data = listOf("A plain-text attachment".encodeToByteArray(), ByteArray(8193) { (it * 73).toByte() }, byteArrayOf())
        val inputs = data.mapIndexed { index, bytes -> File(dir, "input-$index").also { it.writeBytes(bytes) } }
        val progress = mutableListOf<Int>()
        documents.process(PDF_PORTFOLIO, inputs, output, listOf("Résumé.txt", "../picture.bin", "Résumé.txt")) { progress += it }
        assertEquals(0, progress.first())
        assertEquals(100, progress.last())
        assertEquals(progress.sorted(), progress)
        val names = listOf("Résumé.txt", "picture.bin", "Résumé (2).txt")
        PdfRenderer(ParcelFileDescriptor.open(output, ParcelFileDescriptor.MODE_READ_ONLY)).use {
            assertEquals(1, it.pageCount)
        }
        PDDocument.load(output).use { pdf ->
            val text = PDFTextStripper().getText(pdf)
            assertTrue(text, text.contains("PDF portfolio"))
            assertTrue(text, names.all { it in text })
            assertTrue(text, text.indexOf(names.first()) < text.indexOf(names[1]))
            assertTrue(text, "8193 bytes" in text)
            val catalog = pdf.documentCatalog
            val collection = catalog.cosObject.getDictionaryObject("Collection") as COSDictionary
            assertEquals("Collection", collection.getNameAsString("Type"))
            assertEquals("H", collection.getNameAsString("View"))
            assertNull(collection.getDictionaryObject("D"))
            assertNull(catalog.openAction)
            assertNull(catalog.names.javaScript)
            val files = catalog.names.embeddedFiles.names.toSortedMap().values.toList()
            assertEquals(names, files.map { it.fileUnicode })
            files.forEachIndexed { index, spec ->
                assertEquals(names[index], spec.file)
                spec.embeddedFile.createInputStream().use { assertArrayEquals(data[index], it.readBytes()) }
                assertEquals(data[index].size, spec.embeddedFileUnicode.size)
            }
        }
    }

    @Test fun cancellingDuringCopyAndFinalSaveLeavesOnlyTheSource() = runBlocking {
        val input = File(dir, "raw.dat").apply { writeBytes(ByteArray(512 * 1024) { it.toByte() }) }
        for (cutoff in listOf(25, 90)) {
            try {
                documents.process(PDF_PORTFOLIO, listOf(input), output) {
                    if (it >= cutoff) throw CancellationException("Cancelled by test")
                }
                fail("Expected cancellation")
            } catch (_: CancellationException) {
                assertEquals(listOf(input), dir.listFiles()!!.toList())
            }
        }
    }

    @Test fun rejectsSizeAndCountViolationsAndProtectsExistingOutput() = runBlocking {
        val input = File(dir, "raw.bin").apply { writeText("small") }
        suspend fun reject(files: List<File>, names: List<String> = files.map { it.name }) {
            try {
                documents.process(PDF_PORTFOLIO, files, output, names) {}
                fail("Expected the portfolio to be rejected")
            } catch (_: IllegalArgumentException) {}
        }
        reject(List(17) { input })
        reject(listOf(input), listOf("first", "extra"))
        assertFalse(output.exists())
        output.writeText("old contents")
        reject(listOf(input))
        assertEquals("old contents", output.readText())
        RandomAccessFile(input, "rw").use { it.setLength(PDF_PORTFOLIO.inputLimit + 1) }
        reject(listOf(input))
        assertEquals("old contents", output.readText())
    }
}
