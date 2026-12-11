package dev.toolbox.feature.pdf

import android.graphics.Bitmap
import android.graphics.Color
import android.graphics.Matrix
import android.graphics.pdf.PdfRenderer
import android.os.ParcelFileDescriptor
import com.tom_roush.pdfbox.cos.COSDictionary
import com.tom_roush.pdfbox.cos.COSArray
import com.tom_roush.pdfbox.cos.COSName
import com.tom_roush.pdfbox.io.MemoryUsageSetting
import com.tom_roush.pdfbox.multipdf.PDFCloneUtility
import com.tom_roush.pdfbox.pdmodel.PDDocument
import com.tom_roush.pdfbox.pdmodel.PDPage
import dev.toolbox.core.processing.ProcessingLimits
import dev.toolbox.core.processing.PdfOperation
import dev.toolbox.core.processing.PdfOptions
import dev.toolbox.core.processing.parsePdfGroups
import dev.toolbox.core.processing.parsePdfPages
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch
import java.io.File
import java.io.IOException
import java.io.OutputStream
import java.util.zip.Deflater
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream
import kotlin.coroutines.CoroutineContext

private const val archiveBudget = ProcessingLimits.ARCHIVE_PAYLOAD_BYTES
private const val textBudget = 32L * 1024 * 1024

internal suspend fun exportPdf(
    document: PDDocument,
    input: File,
    output: File,
    options: PdfOptions,
    progress: suspend (Int) -> Unit,
) {
    when (options.operation) {
        PdfOperation.SPLIT_COUNT, PdfOperation.SPLIT_RANGES -> splitPdf(document, output, options, progress)
        PdfOperation.RENDER -> renderPages(input, output, document.numberOfPages, options, progress)
        PdfOperation.TEXT -> extractText(document, output, progress)
        PdfOperation.PROPERTIES -> exportProperties(document, input.length(), output, progress)
        else -> error("This operation does not export a PDF.")
    }
}

private suspend fun splitPdf(document: PDDocument, output: File, options: PdfOptions, progress: suspend (Int) -> Unit) {
    val catalog = document.documentCatalog.cosObject
    require(catalog.getDictionaryObject("OCProperties") == null && catalog.getDictionaryObject("OutputIntents") == null) {
        "Splitting cannot preserve this document’s layer visibility or color output intent."
    }
    val count = document.numberOfPages
    val groups = if (options.operation == PdfOperation.SPLIT_COUNT) {
        require(options.chunkSize in 1..2_000) { "Choose 1–2,000 pages per part." }
        (1..count).chunked(options.chunkSize)
    } else parsePdfGroups(options.pages, count)
    val total = groups.sumOf { it.size }
    var copied = 0
    val job = currentCoroutineContext()
    ZipOutputStream(output.outputStream().buffered()).use { zip ->
        zip.setLevel(Deflater.BEST_SPEED)
        val payload = ExportStream(zip, archiveBudget, job)
        for ((index, group) in groups.withIndex()) {
            job.ensureActive()
            val scratch = MemoryUsageSetting.setupTempFileOnly(ProcessingLimits.PDF_SCRATCH_BYTES).setTempDir(output.parentFile)
            PDDocument(scratch).use { part ->
                part.version = document.version
                val cloner = PDFCloneUtility(part)
                for (pageNo in group) {
                    job.ensureActive()
                    val source = document.getPage(pageNo - 1)
                    // Detach the original page tree before copying streams. Materialize its inheritable fields.
                    val detached = PDPage(COSDictionary(source.cosObject).apply { removeItem(COSName.PARENT) })
                    detached.mediaBox = source.mediaBox
                    detached.cropBox = source.cropBox
                    detached.rotation = source.rotation
                    detached.resources = source.resources
                    part.addPage(PDPage(cloner.cloneForNewDocument(detached) as COSDictionary))
                    copied++
                    progress(95 * copied / total)
                }
                zip.putNextEntry(ZipEntry(numberedName("part", index + 1, "pdf")))
                part.save(payload)
                zip.closeEntry()
            }
        }
    }
}

private fun numberedName(prefix: String, number: Int, extension: String): String =
    "${prefix}-${number.toString().padStart(4, '0')}.${extension}"

private suspend fun renderPages(
    input: File, output: File, count: Int, options: PdfOptions, progress: suspend (Int) -> Unit,
) {
    require(options.dpi == 72 || options.dpi == 144) { "Choose 72 or 144 DPI." }
    val pages = if (options.pages.isBlank()) (1..count).toList() else parsePdfPages(options.pages, count)
    val scale = options.dpi / 72
    val pixelBudget = minOf(8_000_000L, Runtime.getRuntime().maxMemory() / 16)
    val transform = Matrix().apply { setScale(scale.toFloat(), scale.toFloat()) }
    val job = currentCoroutineContext()
    val descriptor = ParcelFileDescriptor.open(input, ParcelFileDescriptor.MODE_READ_ONLY)
    val renderer = try {
        PdfRenderer(descriptor)
    } catch (failure: Throwable) {
        descriptor.close()
        throw failure
    }
    renderer.use {
        require(renderer.pageCount == count) { "The PDF readers disagree on the number of pages." }
        ZipOutputStream(output.outputStream().buffered()).use { zip ->
            zip.setLevel(Deflater.NO_COMPRESSION)
            val payload = ExportStream(zip, archiveBudget, job)
            for ((index, pageNo) in pages.withIndex()) {
                job.ensureActive()
                renderer.openPage(pageNo - 1).use { page ->
                    val width = page.width.toLong() * scale
                    val height = page.height.toLong() * scale
                    require(width in 1..8192 && height in 1..8192 && width * height <= pixelBudget) {
                        "Page $pageNo exceeds this device’s image budget at ${options.dpi} DPI."
                    }
                    val bitmap = Bitmap.createBitmap(width.toInt(), height.toInt(), Bitmap.Config.ARGB_8888)
                    try {
                        bitmap.eraseColor(Color.WHITE)
                        page.render(bitmap, null, transform, PdfRenderer.Page.RENDER_MODE_FOR_DISPLAY)
                        job.ensureActive()
                        zip.putNextEntry(ZipEntry(numberedName("page", pageNo, "png")))
                        if (!bitmap.compress(Bitmap.CompressFormat.PNG, 100, payload)) {
                            throw IOException("Could not encode page $pageNo as PNG.")
                        }
                        zip.closeEntry()
                    } finally {
                        bitmap.recycle()
                    }
                }
                progress(95 * (index + 1) / pages.size)
            }
        }
    }
}

private suspend fun extractText(document: PDDocument, output: File, progress: suspend (Int) -> Unit) = coroutineScope {
    val job = currentCoroutineContext()
    val updates = Channel<Int>(Channel.CONFLATED)
    launch { for (percent in updates) progress(percent) }
    try {
        var containsText = false
        val pageCount = document.numberOfPages
        val stripper = object : BoundedTextStripper(job) {
            override fun writeString(text: String) {
                if (!containsText) containsText = text.any { !it.isWhitespace() }
                super.writeString(text)
            }

            override fun endPage(page: PDPage) {
                super.endPage(page)
                updates.trySend(95 * currentPageNo / pageCount)
            }
        }
        output.outputStream().use { file ->
            ExportStream(file, textBudget, job).bufferedWriter(Charsets.UTF_8).use { stripper.writeText(document, it) }
        }
        require(containsText) { "This PDF contains no extractable text." }
    } finally {
        updates.close()
    }
}

private suspend fun exportProperties(
    document: PDDocument, size: Long, output: File, progress: suspend (Int) -> Unit,
) {
    val info = document.documentInformation
    output.bufferedWriter(Charsets.UTF_8).use { writer ->
        fun field(label: String, value: Any?) {
            val line = value?.toString().orEmpty().take(4096).map { if (it.isISOControl()) ' ' else it }.joinToString("")
            writer.append(label).append('\t').appendLine(line)
        }
        field("PDF version", document.version)
        field("File size (bytes)", size)
        field("Pages", document.numberOfPages)
        field("Encrypted", if (document.isEncrypted) "Yes" else "No")
        if (document.isEncrypted) {
            field("Security handler", document.encryption.filter)
            field("Encryption revision", document.encryption.revision)
            field("Key length (bits)", document.encryption.length)
            field("Password access", if (document.currentAccessPermission.isReadOnly) "User" else "Owner")
        }
        field("Extraction allowed", if (document.currentAccessPermission.canExtractContent()) "Yes" else "No")
        field("Printing allowed", if (document.currentAccessPermission.canPrint()) "Yes" else "No")
        field("Title", info.title)
        field("Author", info.author)
        field("Subject", info.subject)
        field("Keywords", info.keywords)
        field("Creator", info.creator)
        field("Producer", info.producer)
        field("Created (UTC)", info.creationDate?.toInstant())
        field("Modified (UTC)", info.modificationDate?.toInstant())
        if (document.currentAccessPermission.canExtractContent()) reportFormFields(document, ::field)
        val count = document.numberOfPages
        for ((index, page) in document.pages.withIndex()) {
            currentCoroutineContext().ensureActive()
            val box = page.cropBox
            field("Page ${index + 1}", "${box.width} × ${box.height} user units, rotation ${page.rotation}°")
            progress(95 * (index + 1) / count)
        }
    }
}

private suspend fun reportFormFields(document: PDDocument, field: (String, Any?) -> Unit) {
    val form = document.documentCatalog.cosObject.getDictionaryObject("AcroForm") as? COSDictionary ?: return
    val roots = form.getDictionaryObject("Fields") as? COSArray ?: return
    val seen = java.util.Collections.newSetFromMap(java.util.IdentityHashMap<COSDictionary, Boolean>())
    val job = currentCoroutineContext()
    fun visit(nodes: COSArray, parent: String, inheritedType: String?, depth: Int) {
        require(depth <= 32 && nodes.size() <= 2_000 - seen.size) { "The form exceeds the field-report limit." }
        for (index in 0 until nodes.size()) {
            job.ensureActive()
            val entry = nodes.getObject(index) as? COSDictionary ?: continue
            require(seen.add(entry) && seen.size <= 2_000) { "The form contains repeated or excessive fields." }
            val name = entry.getString("T") ?: continue
            val fullName = (if (parent.isEmpty()) name else "$parent.$name").take(1024)
            val type = entry.getNameAsString("FT") ?: inheritedType
            if (type != null) field("Form field", "$fullName [$type]")
            (entry.getDictionaryObject("Kids") as? COSArray)?.let { visit(it, fullName, type, depth + 1) }
        }
    }
    visit(roots, "", null, 0)
}

/** The caller owns the underlying stream. PDFBox may close this view after writing each ZIP entry. */
private class ExportStream(
    private val target: OutputStream, private var remaining: Long, private val job: CoroutineContext,
) : OutputStream() {
    private fun reserve(length: Int) {
        job.ensureActive()
        if (length > remaining) throw IOException("The exported data exceeds the output limit.")
        remaining -= length
    }

    override fun write(value: Int) {
        reserve(1)
        target.write(value)
    }

    override fun write(bytes: ByteArray, offset: Int, length: Int) {
        reserve(length)
        target.write(bytes, offset, length)
    }

    override fun flush() = target.flush()
}
