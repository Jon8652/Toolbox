package dev.toolbox.feature.pdf

import android.content.Context
import android.graphics.Bitmap
import android.net.Uri
import android.os.ParcelFileDescriptor
import com.tom_roush.pdfbox.android.PDFBoxResourceLoader
import com.tom_roush.pdfbox.cos.COSName
import com.tom_roush.pdfbox.cos.COSStream
import com.tom_roush.pdfbox.io.MemoryUsageSetting
import com.tom_roush.pdfbox.io.ScratchFile
import com.tom_roush.pdfbox.pdfparser.PDFParser
import com.tom_roush.pdfbox.pdmodel.PDDocument
import com.tom_roush.pdfbox.rendering.ImageType
import com.tom_roush.pdfbox.rendering.PDFRenderer
import dev.toolbox.core.processing.PdfOperation
import dev.toolbox.core.processing.PdfOptions
import dev.toolbox.core.processing.PdfRunEdit
import dev.toolbox.core.processing.ProcessingLimits
import java.io.File
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

data class PdfTextPage(val image: Bitmap, val hits: List<PdfTextHit>)

/** The original document stays open read-only. Each preview temporarily changes only the in-memory page reference. */
class PdfTextPreview private constructor(private val document: PDDocument, private val cachedInput: File?) {
    val pages = document.numberOfPages
    private val lock = Mutex()

    suspend fun render(number: Int, changes: List<PdfRunEdit>): PdfTextPage = withContext(Dispatchers.IO) {
        lock.withLock {
            require(number in 1..pages)
            val page = document.getPage(number - 1)
            val view = VisiblePdfPage(page)
            val original = page.cosObject.getItem(COSName.CONTENTS)
            try {
                if (changes.isNotEmpty()) {
                    require(changes.all { it.page == number })
                    val options = PdfOptions(PdfOperation.EDIT_TEXT, runEdits = changes)
                    options.validate()
                    editPdfText(document, options) {}
                } else {
                    boundedEditCommands(page)
                }
                val task = currentCoroutineContext()
                val map = PdfTextHitMap(page, number, task)
                map.processPage(page)
                val edits = changes.associateBy { it.operatorIndex to it.stringIndex }
                val hits = map.hits.map { hit ->
                    val prior = edits[hit.target.operatorIndex to hit.target.stringIndex]
                    if (prior == null) hit else hit.copy(target = prior)
                }
                task.ensureActive()
                val renderer = PDFRenderer(document).apply { isSubsamplingAllowed = true }
                val image = renderer.renderImage(number - 1, 1100f / maxOf(view.width, view.height), ImageType.RGB)
                task.ensureActive()
                PdfTextPage(image, hits)
            } finally {
                val changed = page.cosObject.getItem(COSName.CONTENTS)
                if (changed !== original) {
                    page.cosObject.setItem(COSName.CONTENTS, original)
                    (changed as? COSStream)?.close()
                }
            }
        }
    }

    suspend fun close() = withContext(Dispatchers.IO) {
        lock.withLock {
            try { document.close() } finally { cachedInput?.delete() }
            Unit
        }
    }

    companion object {
        /** Called on the IO dispatcher. Seekable SAF documents use the descriptor directly; pipes are spooled once. */
        suspend fun open(context: Context, uri: Uri): PdfTextPreview {
            PDFBoxResourceLoader.init(context.applicationContext)
            val fd = requireNotNull(context.contentResolver.openFileDescriptor(uri, "r")) { "Could not open the selected PDF." }
            val scratch = MemoryUsageSetting.setupTempFileOnly(ProcessingLimits.PDF_BYTES).setTempDir(context.cacheDir)
            var cached: File? = null
            var parsed: PDDocument? = null
            try {
                val document = fd.use {
                    require(fd.statSize <= ProcessingLimits.PDF_BYTES) { "The selected PDF exceeds the PDF input limit." }
                    if (fd.statSize >= 0) {
                        val storage = ScratchFile(scratch)
                        val input = PdfDescriptorInput(ParcelFileDescriptor.dup(fd.fileDescriptor), fd.statSize)
                        try {
                            val parser = PDFParser(input, storage)
                            parser.parse()
                            parser.pdDocument
                        } catch (error: Throwable) {
                            try { input.close() } finally { storage.close() }
                            throw error
                        }
                    } else {
                        val file = File.createTempFile("text-preview-", ".pdf", context.cacheDir)
                        cached = file
                        ParcelFileDescriptor.AutoCloseInputStream(ParcelFileDescriptor.dup(fd.fileDescriptor)).use { input ->
                            file.outputStream().use { output ->
                                val buffer = ByteArray(128 * 1024)
                                var total = 0L
                                while (true) {
                                    currentCoroutineContext().ensureActive()
                                    val n = input.read(buffer)
                                    if (n < 0) break
                                    total += n
                                    require(total <= ProcessingLimits.PDF_BYTES) { "The selected PDF exceeds the PDF input limit." }
                                    output.write(buffer, 0, n)
                                }
                            }
                        }
                        PDDocument.load(file, scratch)
                    }
                }
                parsed = document
                require(!document.isEncrypted) { "Choose an unencrypted PDF." }
                validatePdfPageTree(document)
                checkMarkupFormTree(document)
                require(document.documentCatalog.cosObject.getDictionaryObject("Perms") == null && document.signatureDictionaries.isEmpty()) {
                    "Editing would invalidate the PDF signature."
                }
                currentCoroutineContext().ensureActive()
                return PdfTextPreview(document, cached)
            } catch (error: Throwable) {
                try { parsed?.close() } finally { cached?.delete() }
                throw error
            }
        }
    }
}
