package dev.toolbox.feature.pdf

import android.graphics.pdf.PdfDocument
import android.graphics.pdf.PdfRenderer
import android.os.ParcelFileDescriptor
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import java.io.File
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class PdfMergeEngineTest {
    private val context = InstrumentationRegistry.getInstrumentation().targetContext
    @get:Rule val folder = TemporaryFolder(context.cacheDir)

    @Test fun rendersEveryPageInTheRequestedOrder() = runBlocking {
        val first = pdf(201, 202)
        val second = pdf(301)
        val result = folder.newFile()
        val progress = mutableListOf<Int>()
        PdfMergeEngine(context).process(listOf(second, first), result, 80) { progress += it }
        PdfRenderer(ParcelFileDescriptor.open(result, ParcelFileDescriptor.MODE_READ_ONLY)).use { reader ->
            assertEquals(3, reader.pageCount)
            val widths = (0 until reader.pageCount).map { page -> reader.openPage(page).use { it.width } }
            assertEquals(listOf(301, 201, 202), widths)
        }
        assertEquals(progress.sorted(), progress)
        assertEquals(100, progress.last())
    }

    @Test fun cancellationBeforeSaveLeavesNoResult() {
        val first = pdf(201)
        val second = pdf(202)
        val output = folder.newFile()
        assertThrows(CancellationException::class.java) {
            runBlocking {
                PdfMergeEngine(context).process(listOf(first, second), output, 80) { progress ->
                    if (progress > 0) throw CancellationException()
                }
            }
        }
        assertFalse(output.exists())
    }

    private fun pdf(vararg widths: Int): File {
        val target = folder.newFile()
        val doc = PdfDocument()
        try {
            widths.forEachIndexed { index, width ->
                val page = doc.startPage(PdfDocument.PageInfo.Builder(width, 400, index + 1).create())
                page.canvas.drawColor(android.graphics.Color.WHITE)
                doc.finishPage(page)
            }
            target.outputStream().use { doc.writeTo(it) }
        } finally {
            doc.close()
        }
        return target
    }
}
