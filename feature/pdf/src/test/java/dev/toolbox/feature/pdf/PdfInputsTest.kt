package dev.toolbox.feature.pdf

import dev.toolbox.core.processing.ProcessingLimits
import java.io.RandomAccessFile
import org.junit.Assert.assertThrows
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class PdfInputsTest {
    @get:Rule val folder = TemporaryFolder()

    @Test fun countsAllInputBytesBeforeStarting() {
        val first = folder.newFile().apply { writeBytes(byteArrayOf(1)) }
        val second = folder.newFile()
        RandomAccessFile(second, "rw").use { it.setLength(ProcessingLimits.PDF_BYTES) }
        assertThrows(IllegalArgumentException::class.java) {
            validatePdfInputs(listOf(first, second), folder.newFile())
        }
    }

    @Test fun acceptsPdfLargerThanThePreviousCombinedLimit() {
        val input = folder.newFile()
        RandomAccessFile(input, "rw").use { it.setLength(300L * 1024 * 1024) }
        validatePdfInputs(listOf(input), folder.newFile(), merge = false)
    }

    @Test fun refusesToOverwriteAnInput() {
        val source = folder.newFile().apply { writeBytes(byteArrayOf(1)) }
        assertThrows(IllegalArgumentException::class.java) {
            validatePdfInputs(listOf(source, source), source)
        }
    }
}
