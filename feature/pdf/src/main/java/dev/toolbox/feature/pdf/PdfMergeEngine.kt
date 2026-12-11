package dev.toolbox.feature.pdf

import android.content.Context
import com.tom_roush.pdfbox.android.PDFBoxResourceLoader
import com.tom_roush.pdfbox.io.MemoryUsageSetting
import com.tom_roush.pdfbox.multipdf.PDFMergerUtility
import com.tom_roush.pdfbox.pdmodel.PDDocument
import com.tom_roush.pdfbox.pdmodel.encryption.InvalidPasswordException
import dagger.hilt.android.qualifiers.ApplicationContext
import dev.toolbox.core.processing.ProcessingLimits
import dev.toolbox.core.processing.ProcessingEngine
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import java.io.File
import java.io.IOException
import javax.inject.Inject

class PdfMergeEngine @Inject constructor(@ApplicationContext private val context: Context) : ProcessingEngine {
    override suspend fun process(
        inputs: List<File>,
        output: File,
        quality: Int,
        onProgress: suspend (Int) -> Unit,
    ): Unit = withContext(Dispatchers.IO) {
        validatePdfInputs(inputs, output)
        val jobContext = currentCoroutineContext()
        PDFBoxResourceLoader.init(context.applicationContext)
        val merger = PDFMergerUtility()
        val scratch = MemoryUsageSetting.setupTempFileOnly(ProcessingLimits.PDF_SCRATCH_BYTES)
            .setTempDir(output.absoluteFile.parentFile)
        var finished = false
        try {
            PDDocument(scratch).use { destination ->
                // Some document-level resources are resolved lazily during save.
                // Keep the bounded set of source documents open until then.
                suspend fun append(index: Int) {
                    jobContext.ensureActive()
                    if (index == inputs.size) {
                        destination.saveWithCancellation(output)
                        return
                    }
                    val source = try {
                        val input = inputs[index]
                        val sourceScratch = MemoryUsageSetting.setupTempFileOnly(
                            8L * 1024 * 1024 + 2 * input.length(),
                        ).setTempDir(output.absoluteFile.parentFile)
                        PDDocument.load(input, sourceScratch)
                    } catch (e: InvalidPasswordException) {
                        throw IOException("PDF ${index + 1} is password protected.", e)
                    }
                    source.use {
                        require(!source.isEncrypted) { "PDF ${index + 1} is encrypted." }
                        validatePdfPageTree(source)
                        val pages = source.numberOfPages
                        require(pages <= 2_000 - destination.numberOfPages) {
                            "A merge supports up to 2,000 pages."
                        }
                        jobContext.ensureActive()
                        merger.appendDocument(destination, source)
                        onProgress(90 * (index + 1) / inputs.size)
                        append(index + 1)
                    }
                }
                onProgress(0)
                append(0)
            }
            jobContext.ensureActive()
            onProgress(100)
            finished = true
        } finally {
            if (!finished) output.delete()
        }
    }
}
