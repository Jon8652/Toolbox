package dev.toolbox.feature.convert

import android.content.Context
import android.graphics.pdf.PdfDocument
import android.webkit.MimeTypeMap
import com.tom_roush.pdfbox.android.PDFBoxResourceLoader
import com.tom_roush.pdfbox.cos.COSDictionary
import com.tom_roush.pdfbox.cos.COSName
import com.tom_roush.pdfbox.io.MemoryUsageSetting
import com.tom_roush.pdfbox.pdmodel.PDDocument
import com.tom_roush.pdfbox.pdmodel.PDDocumentNameDictionary
import com.tom_roush.pdfbox.pdmodel.PDEmbeddedFilesNameTreeNode
import com.tom_roush.pdfbox.pdmodel.common.filespecification.PDComplexFileSpecification
import com.tom_roush.pdfbox.pdmodel.common.filespecification.PDEmbeddedFile
import dev.toolbox.core.processing.ProcessingLimits
import java.io.File
import java.util.Locale
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive

/** Convert a provider's display names into unique leaf names usable by attachment readers. */
internal fun portfolioFilenames(displayNames: List<String>): List<String> {
    val used = sortedSetOf(String.CASE_INSENSITIVE_ORDER)
    return displayNames.mapIndexed { index, raw ->
        val leaf = raw.substringAfterLast('/').substringAfterLast('\\')
        val safe = buildString {
            for (char in leaf.take(200)) {
                val unsafe = char.isISOControl() || char.category == CharCategory.FORMAT ||
                    char.category == CharCategory.LINE_SEPARATOR || char.category == CharCategory.PARAGRAPH_SEPARATOR ||
                    char in ":*?\"<>|"
                append(if (unsafe) '_' else char)
            }
        }.trim(' ', '.').trimEnd { Character.isHighSurrogate(it) }.ifBlank { "Attachment-${index + 1}" }
        val dot = safe.lastIndexOf('.').takeIf { it > 0 } ?: safe.length
        var name = safe
        var suffix = 2
        while (!used.add(name)) {
            name = "${safe.take(dot)} (${suffix++})${safe.substring(dot)}"
        }
        name
    }
}

internal suspend fun writePortfolio(
    context: Context, inputs: List<File>, displayNames: List<String>, output: File, progress: suspend (Int) -> Unit,
) {
    require(displayNames.size == inputs.size) { "Each attachment needs a display name." }
    val names = portfolioFilenames(displayNames)
    val sizes = inputs.map(File::length)
    val total = sizes.sum()
    val execution = currentCoroutineContext()
    val scratch = output.absoluteFile.parentFile
    val cover = File.createTempFile("portfolio-index-", ".pdf", scratch)
    try {
        val indexText = buildString {
            appendLine("PDF portfolio")
            appendLine()
            appendLine("Open the attachments panel in your PDF reader to access the original files.")
            appendLine()
            for ((index, name) in names.withIndex()) appendLine("${index + 1}.  $name  (${sizes[index]} bytes)")
        }
        val pages = PdfDocument()
        try {
            pages.printChapters(listOf(indexText)) { execution.ensureActive() }
            cover.outputStream().use { pages.writeTo(DocumentOutput(it, execution)) }
        } finally {
            pages.close()
        }
        progress(5)
        PDFBoxResourceLoader.init(context)
        val memory = MemoryUsageSetting.setupTempFileOnly(ProcessingLimits.PDF_SCRATCH_BYTES).setTempDir(scratch)
        PDDocument.load(cover, memory).use { pdf ->
            pdf.version = 1.7f
            pdf.documentInformation.title = "PDF portfolio"
            val catalog = pdf.documentCatalog
            // H shows the ordinary index pages initially, even in a collection-aware reader.
            catalog.cosObject.setItem("Collection", COSDictionary().apply {
                setName(COSName.TYPE, "Collection")
                setName("View", "H")
            })
            val attachments = linkedMapOf<String, PDComplexFileSpecification>()
            val buffer = ByteArray(64 * 1024)
            var copied = 0L
            var last = 5
            inputs.forEachIndexed { index, input ->
                execution.ensureActive()
                val name = names[index]
                val embedded = PDEmbeddedFile(pdf)
                embedded.subtype = MimeTypeMap.getSingleton().getMimeTypeFromExtension(
                    name.substringAfterLast('.', "").lowercase(Locale.ROOT)) ?: "application/octet-stream"
                var bytes = 0L
                input.inputStream().use { source ->
                    embedded.createOutputStream().use { target ->
                        while (true) {
                            execution.ensureActive()
                            val count = source.read(buffer)
                            if (count < 0) break
                            bytes += count
                            require(bytes <= sizes[index]) { "An attachment changed during export." }
                            target.write(buffer, 0, count)
                            copied += count
                            val percent = 5 + (copied * 80 / total.coerceAtLeast(1)).toInt()
                            if (percent > last) {
                                progress(percent)
                                last = percent
                            }
                        }
                    }
                }
                require(bytes == sizes[index]) { "An attachment changed during export." }
                embedded.size = bytes.toInt()
                // ASCII, fixed-width lookup keys preserve order across PDF name-tree implementations.
                val key = (index + 1).toString().padStart(2, '0')
                attachments[key] = PDComplexFileSpecification().apply {
                    file = name
                    fileUnicode = name
                    embeddedFile = embedded
                    embeddedFileUnicode = embedded
                }
            }
            catalog.names = PDDocumentNameDictionary(catalog).apply {
                embeddedFiles = PDEmbeddedFilesNameTreeNode().apply { setNames(attachments) }
            }
            execution.ensureActive()
            progress(90)
            val outputLimit = ProcessingLimits.PDF_BYTES + 16L * 1024 * 1024
            output.outputStream().use { pdf.save(DocumentOutput(it, execution, outputLimit)) }
        }
    } finally {
        cover.delete()
    }
}
