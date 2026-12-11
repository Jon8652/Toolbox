package dev.toolbox.feature.pdf

import android.content.Context
import com.tom_roush.pdfbox.android.PDFBoxResourceLoader
import com.tom_roush.pdfbox.cos.COSArray
import com.tom_roush.pdfbox.io.MemoryUsageSetting
import com.tom_roush.pdfbox.pdmodel.PDDocument
import com.tom_roush.pdfbox.pdmodel.encryption.InvalidPasswordException
import dev.toolbox.core.processing.ProcessingLimits
import dev.toolbox.core.processing.PdfOperation
import dev.toolbox.core.processing.PdfOptions
import dev.toolbox.core.processing.PdfProcessor
import dev.toolbox.core.processing.validatePassword
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import java.io.File
import java.io.FilterOutputStream
import java.io.IOException

class PdfDocumentEngine(private val context: Context) : PdfProcessor {
    override suspend fun process(
        options: PdfOptions,
        input: File,
        output: File,
        progress: suspend (Int) -> Unit,
    ) = processInputs(options, listOf(input), null, output, progress)

    override suspend fun processInputs(
        options: PdfOptions, inputs: List<File>, password: String?, output: File, progress: suspend (Int) -> Unit,
    ): Unit = withContext(Dispatchers.IO) {
        require(inputs.size == if (options.requiresAdditionalInput) 2 else 1) { "Choose the required source documents." }
        validatePdfInputs(inputs, output, merge = options.requiresAdditionalInput)
        val input = inputs.first()
        options.validate()
        options.operation.validatePassword(password)
        val task = currentCoroutineContext()
        task.ensureActive()
        PDFBoxResourceLoader.init(context.applicationContext)
        val scratch = MemoryUsageSetting.setupTempFileOnly(ProcessingLimits.PDF_SCRATCH_BYTES).setTempDir(output.absoluteFile.parentFile)
        var finished = false
        try {
            progress(0)
            when (options.operation) {
                PdfOperation.SPLIT_SIZE, PdfOperation.SPLIT_BOOKMARKS, PdfOperation.METADATA, PdfOperation.BOOKMARKS,
                PdfOperation.IMAGES, PdfOperation.COMPRESS, PdfOperation.REPAIR ->
                    processAdvancedDocument(options, input, output, progress)
                PdfOperation.SIGN, PdfOperation.ANNOTATE, PdfOperation.WATERMARK, PdfOperation.HEADER_FOOTER,
                PdfOperation.FILL_FORM, PdfOperation.FLATTEN, PdfOperation.REDACT, PdfOperation.COMPARE ->
                    processPdfMarkup(options, input, inputs.getOrNull(1), output, progress)
                PdfOperation.PROTECT, PdfOperation.UNLOCK ->
                    processPdfPassword(options.operation, input, output, requireNotNull(password), scratch, progress)
                else -> processPages(options, input, output, scratch, password, progress)
            }
            task.ensureActive()
            progress(100)
            finished = true
        } finally {
            if (!finished) output.delete()
        }
    }

    private suspend fun processPages(options: PdfOptions, input: File, output: File, scratch: MemoryUsageSetting, password: String?, progress: suspend (Int) -> Unit) {
        val source = try {
            PDDocument.load(input, password.orEmpty(), scratch)
        } catch (ex: InvalidPasswordException) {
            throw IOException(if (options.operation == PdfOperation.PROPERTIES) "Enter a valid document password." else "This tool needs an unencrypted PDF.", ex)
        }
        source.use { document ->
            require(!document.isEncrypted || options.operation == PdfOperation.PROPERTIES) { "Choose an unencrypted PDF." }
            validatePdfPageTree(document)
            progress(5)
            when (options.operation) {
                PdfOperation.EDIT_TEXT -> {
                    checkMarkupFormTree(document)
                    require(document.documentCatalog.cosObject.getDictionaryObject("Perms") == null &&
                        document.signatureDictionaries.isEmpty()) { "Editing would invalidate the PDF signature." }
                    editPdfText(document, options) { progress(5 + it * 85 / 100) }
                    document.saveWithCancellation(output)
                }
                PdfOperation.EXTRACT, PdfOperation.REORDER, PdfOperation.DELETE, PdfOperation.INSERT_BLANK,
                PdfOperation.ROTATE, PdfOperation.CROP -> {
                    if (options.operation == PdfOperation.ROTATE || options.operation == PdfOperation.CROP) {
                        checkMarkupFormTree(document)
                        require(document.documentCatalog.cosObject.getDictionaryObject("Perms") == null &&
                            document.signatureDictionaries.isEmpty()) { "Editing would invalidate the PDF signature." }
                    } else {
                        requireIndependentPages(document)
                    }
                    editPdfPages(document, options) { progress(5 + it * 80 / 100) }
                    currentCoroutineContext().ensureActive()
                    document.saveWithCancellation(output)
                }
                PdfOperation.SPLIT_COUNT, PdfOperation.SPLIT_RANGES, PdfOperation.TEXT,
                PdfOperation.RENDER, PdfOperation.PROPERTIES -> {
                    if (options.operation == PdfOperation.SPLIT_COUNT || options.operation == PdfOperation.SPLIT_RANGES) {
                        requireIndependentPages(document)
                    }
                    exportPdf(document, input, output, options) { progress(5 + it * 94 / 100) }
                }
                else -> error("Unknown page operation.")
            }
        }
    }
}

/** Moving/removing pages can invalidate document-level references to the old page tree. */
private suspend fun requireIndependentPages(document: PDDocument) {
    val catalog = document.documentCatalog.cosObject
    val pageReferences = listOf("AcroForm", "Outlines", "Names", "Dests", "StructTreeRoot", "PageLabels", "Threads", "OpenAction", "Perms", "Collection")
    require(pageReferences.none { catalog.getDictionaryObject(it) != null }) {
        "This operation needs a PDF without forms, outlines, tags, page labels or document navigation."
    }
    val task = currentCoroutineContext()
    for (page in document.pages) {
        task.ensureActive()
        val annotations = page.cosObject.getDictionaryObject("Annots")
        require(annotations == null || annotations is COSArray && annotations.size() == 0) {
            "This operation needs a PDF without page annotations or links."
        }
    }
}

internal suspend fun PDDocument.saveWithCancellation(output: File) {
    val task = currentCoroutineContext()
    output.outputStream().buffered().use { stream ->
        save(object : FilterOutputStream(stream) {
            override fun write(b: Int) {
                task.ensureActive()
                out.write(b)
            }
            override fun write(bytes: ByteArray, off: Int, len: Int) {
                task.ensureActive()
                out.write(bytes, off, len)
            }
        })
    }
}
