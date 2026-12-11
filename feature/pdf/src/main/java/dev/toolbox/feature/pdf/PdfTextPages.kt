package dev.toolbox.feature.pdf

import android.content.Context
import com.tom_roush.pdfbox.android.PDFBoxResourceLoader
import com.tom_roush.pdfbox.io.MemoryUsageSetting
import com.tom_roush.pdfbox.pdmodel.PDDocument
import com.tom_roush.pdfbox.pdmodel.PDPage
import com.tom_roush.pdfbox.text.PDFTextStripper
import com.tom_roush.pdfbox.text.TextPosition
import dev.toolbox.core.processing.ProcessingLimits
import java.io.File
import java.io.Writer
import kotlin.coroutines.CoroutineContext
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch

internal open class BoundedTextStripper(private val job: CoroutineContext) : PDFTextStripper() {
    private var glyphs = 0

    override fun startPage(page: PDPage) {
        job.ensureActive()
        glyphs = 0
        super.startPage(page)
    }

    override fun processTextPosition(text: TextPosition) {
        job.ensureActive()
        require(++glyphs <= 200_000) { "A page exceeds the 200,000-glyph extraction limit." }
        super.processTextPosition(text)
    }
}

/** Extract readable page text in one pass for reflowable document exports. */
suspend fun extractPdfTextPages(context: Context, input: File, scratch: File, pageLimit: Int, markParagraphs: Boolean = false,
                                progress: suspend (Int) -> Unit): List<String> = coroutineScope {
    require(input.isFile && input.length() in 1..ProcessingLimits.PDF_BYTES)
    PDFBoxResourceLoader.init(context.applicationContext)
    val job = currentCoroutineContext()
    val memory = MemoryUsageSetting.setupTempFileOnly(ProcessingLimits.PDF_SCRATCH_BYTES).setTempDir(scratch)
    PDDocument.load(input, memory).use { document ->
        require(!document.isEncrypted) { "Choose an unencrypted PDF." }
        validatePdfPageTree(document)
        require(document.numberOfPages <= pageLimit) { "This export supports up to $pageLimit source pages." }
        val pages = MutableList(document.numberOfPages) { "" }
        val pageText = StringBuilder()
        var total = 0
        val writer = object : Writer() {
            override fun write(chars: CharArray, off: Int, len: Int) {
                job.ensureActive()
                require(len <= 65_536 - pageText.length && len <= 1_000_000 - total) { "The extracted text exceeds the page or document limit." }
                pageText.append(chars, off, len)
                total += len
            }
            override fun flush() = Unit
            override fun close() = Unit
        }
        val updates = Channel<Int>(Channel.CONFLATED)
        launch { for (percent in updates) progress(percent) }
        try {
            val extractor = object : BoundedTextStripper(job) {
                override fun endPage(page: PDPage) {
                    super.endPage(page)
                    pages[currentPageNo - 1] = pageText.toString().trimEnd()
                    pageText.clear()
                    updates.trySend(currentPageNo * 100 / pages.size)
                }
            }
            if (markParagraphs) {
                extractor.lineSeparator = "\n"
                extractor.paragraphStart = "\n"
            }
            extractor.writeText(document, writer)
        } finally { updates.close() }
        require(pages.any(String::isNotBlank)) { "This PDF contains no extractable text." }
        pages
    }
}
