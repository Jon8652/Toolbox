package dev.toolbox.feature.convert

import android.content.Context
import android.graphics.pdf.PdfDocument
import dev.toolbox.core.processing.ProcessingLimits
import dev.toolbox.core.processing.ConvertOperation
import dev.toolbox.core.processing.ConvertOperation.*
import dev.toolbox.feature.pdf.extractPdfTextPages
import dev.toolbox.feature.text.EpubWriter
import dev.toolbox.feature.text.MarkupTools
import dev.toolbox.feature.text.TableData
import java.io.File
import java.io.FilterOutputStream
import java.io.OutputStream
import kotlin.coroutines.CoroutineContext
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext

class DocumentConversions(context: Context) {
    private val app = context.applicationContext

    suspend fun process(operation: ConvertOperation, inputs: List<File>, output: File, progress: suspend (Int) -> Unit): Unit =
        process(operation, inputs, output, emptyList(), progress)

    suspend fun process(operation: ConvertOperation, inputs: List<File>, output: File, portfolioNames: List<String>, progress: suspend (Int) -> Unit): Unit =
        withContext(Dispatchers.IO) {
            val limit = when (operation) {
                IMAGE_PDF, PDF_HTML, PDF_MARKDOWN, PDF_EPUB, PDF_PORTFOLIO, HTML_PDF,
                MARKDOWN_PDF, XLSX_PDF, DOCX_PDF, PPTX_PDF, EPUB_PDF -> operation.inputLimit
                else -> error("Choose a document conversion.")
            }
            val minimumSize = if (operation == PDF_PORTFOLIO) 0L else 1L
            require(inputs.size in 1..operation.maxInputs && inputs.all { it.isFile && it.length() in minimumSize..limit } &&
                inputs.sumOf(File::length) <= limit) { "The input count or size exceeds the selected conversion limit." }
            require(inputs.none { it.canonicalFile == output.canonicalFile } &&
                (!output.exists() || output.isFile && output.length() == 0L)) { "Choose a separate empty output file." }
            val job = currentCoroutineContext()
            var complete = false
            try {
                job.ensureActive()
                progress(0)
                val file = inputs.first()
                if (operation == PDF_PORTFOLIO) {
                    writePortfolio(app, inputs, portfolioNames.ifEmpty { inputs.map { it.name } }, output, progress)
                } else if (operation == PDF_HTML || operation == PDF_MARKDOWN || operation == PDF_EPUB) {
                    val chapters = extractPdfTextPages(app, file, output.absoluteFile.parentFile, 256, markParagraphs = operation == PDF_MARKDOWN) {
                        progress(it * 60 / 100)
                    }
                    progress(65)
                    output.outputStream().use { raw ->
                        val sink = DocumentOutput(raw, job)
                        if (operation == PDF_EPUB) EpubWriter.write(chapters, sink) { job.ensureActive() }
                        else if (operation == PDF_MARKDOWN) sink.bufferedWriter(Charsets.UTF_8).use { writer ->
                            chapters.forEachIndexed { index, content ->
                                job.ensureActive()
                                writer.writePdfMarkdownPage(index + 1, content)
                                progress(65 + 30 * (index + 1) / chapters.size)
                            }
                        }
                        else sink.bufferedWriter(Charsets.UTF_8).use { writer ->
                            writer.appendLine("<!doctype html><html><head><meta charset=\"utf-8\"><title>PDF text</title></head><body>")
                            chapters.forEachIndexed { index, content ->
                                job.ensureActive()
                                writer.append("<section aria-label=\"Page ").append((index + 1).toString()).append("\"><pre>")
                                for (ch in content) when (ch) {
                                    '&' -> writer.append("&amp;")
                                    '<' -> writer.append("&lt;")
                                    '>' -> writer.append("&gt;")
                                    else -> writer.append(ch)
                                }
                                writer.appendLine("</pre></section>")
                                progress(65 + 30*(index+1)/chapters.size)
                            }
                            writer.appendLine("</body></html>")
                        }
                    }
                } else {
                    val pdf = PdfDocument()
                    try {
                        when (operation) {
                            IMAGE_PDF -> pdf.printImages(inputs, progress)
                            XLSX_PDF -> pdf.printCells(TableData.printableWorkbookRows(file.readBytes()), progress)
                            HTML_PDF, MARKDOWN_PDF -> {
                                val styled = styledMarkup(MarkupTools.printable(utf8(file.readBytes()), operation == HTML_PDF))
                                pdf.printChapters(listOf(styled), progress)
                            }
                            DOCX_PDF -> pdf.printChapters(listOf(wordText(file)), progress)
                            PPTX_PDF -> pdf.printChapters(slideText(file), progress)
                            EPUB_PDF -> pdf.printChapters(epubText(file), progress)
                            else -> error("Choose a PDF creation tool.")
                        }
                        job.ensureActive()
                        progress(90)
                        output.outputStream().use { pdf.writeTo(DocumentOutput(it, job)) }
                    } finally { pdf.close() }
                }
                job.ensureActive()
                require(output.length() > 0) { "No output was produced." }
                progress(100)
                complete = true
            } finally {
                if (!complete) output.delete()
            }
        }
}

internal class DocumentOutput(stream: OutputStream, private val job: CoroutineContext, private val limit: Long = ProcessingLimits.PDF_BYTES): FilterOutputStream(stream) {
    private var count = 0L
    private fun account(n: Int) {
        job.ensureActive()
        count += n
        require(count <= limit) { "The document output exceeds ${limit / (1024 * 1024)} MiB." }
    }
    override fun write(b: Int) { account(1); out.write(b) }
    override fun write(b: ByteArray, off: Int, len: Int) { account(len); out.write(b,off,len) }
}
