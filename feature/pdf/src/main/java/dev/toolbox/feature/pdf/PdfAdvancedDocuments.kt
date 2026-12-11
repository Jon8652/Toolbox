package dev.toolbox.feature.pdf

import com.tom_roush.pdfbox.cos.COSArray
import com.tom_roush.pdfbox.cos.COSDictionary
import com.tom_roush.pdfbox.cos.COSName
import com.tom_roush.pdfbox.io.MemoryUsageSetting
import com.tom_roush.pdfbox.multipdf.PDFCloneUtility
import com.tom_roush.pdfbox.pdmodel.PDDocument
import com.tom_roush.pdfbox.pdmodel.PDPage
import com.tom_roush.pdfbox.pdmodel.encryption.InvalidPasswordException
import com.tom_roush.pdfbox.pdmodel.interactive.action.PDActionGoTo
import com.tom_roush.pdfbox.pdmodel.interactive.documentnavigation.destination.PDPageDestination
import com.tom_roush.pdfbox.pdmodel.interactive.documentnavigation.outline.PDDocumentOutline
import com.tom_roush.pdfbox.pdmodel.interactive.documentnavigation.outline.PDOutlineItem
import dev.toolbox.core.processing.ProcessingLimits
import dev.toolbox.core.processing.MAX_PDF_PAGES
import dev.toolbox.core.processing.PdfOperation
import dev.toolbox.core.processing.PdfOptions
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import java.io.File
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.util.Collections
import java.util.IdentityHashMap
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream
import kotlin.coroutines.CoroutineContext

internal const val advancedPdfBudget = ProcessingLimits.ARCHIVE_PAYLOAD_BYTES

internal suspend fun processAdvancedDocument(
    options: PdfOptions, input: File, output: File, progress: suspend (Int) -> Unit,
) {
    validatePdfInputs(listOf(input), output, merge = false)
    options.validate()
    val task = currentCoroutineContext()
    task.ensureActive()
    var complete = false
    try {
        progress(0)
        val document = try {
            PDDocument.load(input, scratchFor(output))
        } catch (ex: InvalidPasswordException) {
            throw IOException("Choose an unencrypted PDF.", ex)
        }
        document.use {
            require(!document.isEncrypted) { "Choose an unencrypted PDF." }
            validatePdfPageTree(document)
            if (options.operation != PdfOperation.IMAGES) {
                require(document.documentCatalog.cosObject.getDictionaryObject("Perms") == null &&
                    document.signatureDictionaries.isEmpty()) { "Editing would invalidate the PDF signature." }
            }
            progress(5)
            val track: suspend (Int) -> Unit = { progress(5 + it * 90 / 100) }
            when (options.operation) {
                PdfOperation.SPLIT_SIZE, PdfOperation.SPLIT_BOOKMARKS -> splitDocument(document, input.length(), options, output, track)
                PdfOperation.IMAGES -> extractImageObjects(document, output, track)
                PdfOperation.COMPRESS -> compressPageContent(document, input, output, track)
                PdfOperation.REPAIR -> document.saveWithCancellation(output)
                PdfOperation.METADATA -> {
                    editInformation(document, options.value)
                    document.saveWithCancellation(output)
                }
                PdfOperation.BOOKMARKS -> {
                    replaceOutline(document, options.value)
                    document.saveWithCancellation(output)
                }
                else -> error("Unexpected PDF operation.")
            }
        }
        task.ensureActive()
        progress(100)
        complete = true
    } finally {
        if (!complete) output.delete()
    }
}

private fun scratchFor(output: File): MemoryUsageSetting =
    MemoryUsageSetting.setupTempFileOnly(ProcessingLimits.PDF_SCRATCH_BYTES).setTempDir(output.absoluteFile.parentFile)

private fun editInformation(document: PDDocument, value: String) {
    val fields = setOf("Title", "Author", "Subject", "Keywords")
    val seen = mutableSetOf<String>()
    for (line in value.lineSequence().filter { it.isNotBlank() }) {
        val separator = line.indexOf('=')
        val field = line.substringBefore('=').trim()
        require(separator >= 0 && field in fields && seen.add(field)) {
            "Enter each of Title, Author, Subject or Keywords once as Field=value."
        }
        val newValue = line.substring(separator + 1)
        document.documentInformation.cosObject.setString(COSName.getPDFName(field), newValue.ifEmpty { null })
    }
    require(seen.isNotEmpty()) { "Enter at least one metadata field." }
}

private fun replaceOutline(document: PDDocument, value: String) {
    val catalog = document.documentCatalog
    if (value.isBlank()) {
        catalog.cosObject.removeItem(COSName.OUTLINES)
        // A viewer should no longer open an empty bookmarks pane.
        if (catalog.cosObject.getNameAsString(COSName.PAGE_MODE) == "UseOutlines") {
            catalog.cosObject.removeItem(COSName.PAGE_MODE)
        }
        return
    }
    val root = PDDocumentOutline()
    val pages = document.pages.toList()
    var count = 0
    for (line in value.lineSequence().filter { it.isNotBlank() }) {
        val separator = line.indexOf('|')
        require(separator > 0) { "Use one page | title per bookmark." }
        val number = line.substring(0, separator).trim().toIntOrNull()
        val title = line.substring(separator + 1).trim()
        require(number != null && number in 1..pages.size && title.isNotEmpty()) {
            "Every bookmark needs an existing page number and a title."
        }
        require(++count <= MAX_PDF_PAGES) { "Use up to 2,000 bookmarks." }
        root.addLast(PDOutlineItem().apply {
            this.title = title
            setDestination(pages[number - 1])
        })
    }
    root.openNode()
    catalog.documentOutline = root
}

private suspend fun splitDocument(
    document: PDDocument, inputBytes: Long, options: PdfOptions, output: File, progress: suspend (Int) -> Unit,
) {
    val byBookmark = options.operation == PdfOperation.SPLIT_BOOKMARKS
    // Projecting only pages cannot safely reproduce catalog-level rendering settings, links or form fields.
    val restricted = mutableListOf("AcroForm", "Names", "Dests", "StructTreeRoot", "PageLabels", "Threads",
        "OpenAction", "Collection", "OCProperties", "OutputIntents")
    if (!byBookmark) restricted += "Outlines"
    val catalog = document.documentCatalog.cosObject
    require(restricted.none { catalog.getDictionaryObject(it) != null }) {
        "Splitting requires plain pages without forms, tags, layers, named destinations or other document navigation."
    }
    val pages = document.pages.toList()
    for (page in pages) {
        val annotations = page.cosObject.getDictionaryObject("Annots")
        require(annotations == null || annotations is COSArray && annotations.size() == 0) {
            "Splitting requires pages without annotations or links."
        }
    }
    val byteLimit = if (byBookmark) advancedPdfBudget else options.value.trim().toLong() * 1024
    // Avoid cloning the entire document for an initial trial when the requested parts are much smaller.
    // This estimate only sets the starting range; the actual serialized length decides acceptance.
    val ranges = if (byBookmark) bookmarkRanges(document, pages) else {
        val estimatedPages = (byteLimit * pages.size / inputBytes).coerceIn(1L, pages.size.toLong()).toInt()
        (0 until pages.size step estimatedPages).map { start -> start until minOf(start + estimatedPages, pages.size) }
    }
    val staged = File.createTempFile("pdf-part-", ".tmp", output.parentFile)
    val task = currentCoroutineContext()
    try {
        ZipOutputStream(output.outputStream().buffered()).use { zip ->
            zip.setLevel(1)
            var payloadLength = 0L
            var partNumber = 0
            // Bisect oversized ranges. Only actually serialized PDFs that fit are ever added to the ZIP.
            suspend fun emit(range: IntRange) {
                task.ensureActive()
                if (!writeMeasuredPart(document, pages, range, staged, byteLimit)) {
                    require(range.first < range.last && !byBookmark) {
                        "A part containing page ${range.first + 1} exceeds the size limit."
                    }
                    val middle = (range.first + range.last) / 2
                    emit(range.first..middle)
                    emit(middle + 1..range.last)
                    return
                }
                payloadLength += staged.length()
                require(payloadLength <= advancedPdfBudget) { "Split files exceed the 4 GiB archive payload limit." }
                partNumber++
                zip.putNextEntry(ZipEntry("part-${partNumber.toString().padStart(4, '0')}.pdf"))
                staged.inputStream().use { copyPdfBytes(it, zip, task) }
                zip.closeEntry()
                progress(100 * (range.last + 1) / pages.size)
            }
            for (range in ranges) emit(range)
        }
    } finally {
        staged.delete()
    }
}

private fun bookmarkRanges(document: PDDocument, pages: List<PDPage>): List<IntRange> {
    var item = document.documentCatalog.documentOutline?.firstChild
    require(item != null) { "The PDF needs at least one top-level bookmark." }
    val numbers = IdentityHashMap<COSDictionary, Int>()
    pages.forEachIndexed { index, page -> numbers[page.cosObject] = index }
    val starts = sortedSetOf(0)
    val visited = Collections.newSetFromMap(IdentityHashMap<COSDictionary, Boolean>())
    while (item != null) {
        require(visited.size < MAX_PDF_PAGES && visited.add(item.cosObject)) { "The PDF contains an invalid or oversized outline." }
        val destination = item.destination ?: (item.action as? PDActionGoTo)?.destination
        val target = (destination as? PDPageDestination)?.page?.cosObject
        starts += requireNotNull(numbers[target]) { "Every top-level bookmark must point directly to a page in this PDF." }
        item = item.nextSibling
    }
    return (starts.toList() + pages.size).zipWithNext { start, end -> start until end }
}

private class PartTooLarge : IOException()

private suspend fun writeMeasuredPart(
    source: PDDocument, pages: List<PDPage>, range: IntRange, staged: File, limit: Long,
): Boolean {
    val task = currentCoroutineContext()
    PDDocument(scratchFor(staged)).use { part ->
        part.version = source.version
        val cloner = PDFCloneUtility(part)
        for (index in range) {
            task.ensureActive()
            val page = pages[index]
            val detached = PDPage(COSDictionary(page.cosObject).apply { removeItem(COSName.PARENT) })
            detached.resources = page.resources
            detached.mediaBox = page.mediaBox
            detached.cropBox = page.cropBox
            detached.rotation = page.rotation
            part.addPage(PDPage(cloner.cloneForNewDocument(detached) as COSDictionary))
        }
        var remaining = limit
        try {
            staged.outputStream().buffered().use { stream ->
                part.save(object : OutputStream() {
                    override fun write(b: Int) {
                        task.ensureActive()
                        if (remaining < 1) throw PartTooLarge()
                        remaining--
                        stream.write(b)
                    }

                    override fun write(b: ByteArray, off: Int, len: Int) {
                        task.ensureActive()
                        if (remaining < len) throw PartTooLarge()
                        remaining -= len
                        stream.write(b, off, len)
                    }
                })
            }
        } catch (_: PartTooLarge) {
            return false
        }
    }
    return true
}

internal fun copyPdfBytes(input: InputStream, output: OutputStream, task: CoroutineContext) {
    val buffer = ByteArray(64 * 1024)
    while (true) {
        task.ensureActive()
        val read = input.read(buffer)
        if (read < 0) return
        output.write(buffer, 0, read)
    }
}
