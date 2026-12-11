package dev.toolbox.feature.pdf

import com.tom_roush.pdfbox.cos.COSName
import com.tom_roush.pdfbox.pdmodel.PDDocument
import com.tom_roush.pdfbox.pdmodel.PDPage
import com.tom_roush.pdfbox.pdmodel.PDPageTree
import com.tom_roush.pdfbox.pdmodel.common.PDRectangle
import dev.toolbox.core.processing.MAX_PDF_PAGES
import dev.toolbox.core.processing.PdfOperation
import dev.toolbox.core.processing.PdfOptions
import dev.toolbox.core.processing.parsePdfPages
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive

internal suspend fun editPdfPages(
    document: PDDocument,
    options: PdfOptions,
    progress: suspend (Int) -> Unit,
) {
    val count = document.numberOfPages
    require(count in 1..MAX_PDF_PAGES) { "Choose a PDF with 1–2,000 pages." }
    val pages = document.pages.asSequence().take(count + 1).toList()
    require(pages.size == count) { "The PDF's page tree is inconsistent." }
    currentCoroutineContext().ensureActive()
    if (options.operation == PdfOperation.INSERT_BLANK) {
        require(count < MAX_PDF_PAGES) { "The result would exceed 2,000 pages." }
        require(options.position in 0..count) { "Enter an existing page number or 0 to append." }
        val reference = if (options.position == 0) pages.last() else pages[options.position - 1]
        val blank = matchingBlankPage(reference)
        if (options.position == 0) document.addPage(blank) else document.pages.insertBefore(blank, reference)
        progress(100)
        return
    }

    val selection = if (options.pages.isBlank() &&
        options.operation in setOf(PdfOperation.ROTATE, PdfOperation.CROP)
    ) (1..count).toList() else parsePdfPages(options.pages, count)

    when (options.operation) {
        PdfOperation.EXTRACT, PdfOperation.REORDER, PdfOperation.DELETE -> {
            val order = when (options.operation) {
                PdfOperation.DELETE -> {
                    require(selection.size < count) { "Keep at least one page in the PDF." }
                    val removed = selection.toSet()
                    (1..count).filterNot { it in removed }
                }
                PdfOperation.REORDER -> {
                    require(selection.size == count) { "Include each of the $count pages exactly once." }
                    selection
                }
                else -> selection
            }
            val replacement = PDPageTree()
            order.forEachIndexed { i, number ->
                currentCoroutineContext().ensureActive()
                val page = pages[number - 1]
                // Reparenting a leaf changes inherited entries. Resolve all four before moving it.
                val leaf = page.cosObject
                for (key in inheritedPageKeys) {
                    if (!leaf.containsKey(key)) {
                        PDPageTree.getInheritableAttribute(leaf, key)?.let { leaf.setItem(key, it) }
                    }
                }
                replacement.add(page)
                progress((i + 1) * 100 / order.size)
            }
            document.documentCatalog.cosObject.setItem(COSName.PAGES, replacement)
        }
        PdfOperation.ROTATE, PdfOperation.CROP -> {
            if (options.operation == PdfOperation.ROTATE) {
                require(options.degrees in setOf(-90, 90, 180, 270)) { "Choose a quarter-turn or half-turn rotation." }
            } else {
                require(options.margins.size == 4 && options.margins.all { it.isFinite() && it >= 0f }) {
                    "Enter four finite, non-negative crop margins in points."
                }
            }
            selection.forEachIndexed { i, number ->
                currentCoroutineContext().ensureActive()
                val page = pages[number - 1]
                if (options.operation == PdfOperation.ROTATE) {
                    page.rotation = (page.rotation + options.degrees + 360) % 360
                } else {
                    cropPage(page, number, options.margins)
                }
                progress((i + 1) * 100 / selection.size)
            }
        }
        else -> error("This operation cannot be applied by the page editor.")
    }
}

private val inheritedPageKeys = listOf(COSName.MEDIA_BOX, COSName.CROP_BOX, COSName.RESOURCES, COSName.ROTATE)

private fun matchingBlankPage(reference: PDPage) = PDPage(reference.mediaBox).apply {
    cropBox = reference.cropBox
    bleedBox = reference.bleedBox
    trimBox = reference.trimBox
    artBox = reference.artBox
    rotation = reference.rotation
    userUnit = reference.userUnit
}

private fun cropPage(page: PDPage, number: Int, margins: List<Float>) {
    val box = page.cropBox
    val unit = page.userUnit
    val left = box.lowerLeftX + margins[0] / unit
    val bottom = box.lowerLeftY + margins[1] / unit
    val right = box.upperRightX - margins[2] / unit
    val top = box.upperRightY - margins[3] / unit
    require(listOf(left, bottom, right, top).all { it.isFinite() } && left < right && bottom < top) {
        "The crop margins leave no visible area on page $number."
    }
    page.cropBox = PDRectangle().apply {
        lowerLeftX = left
        lowerLeftY = bottom
        upperRightX = right
        upperRightY = top
    }
}
