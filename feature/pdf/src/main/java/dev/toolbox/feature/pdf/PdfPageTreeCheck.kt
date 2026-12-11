package dev.toolbox.feature.pdf

import com.tom_roush.pdfbox.cos.COSArray
import com.tom_roush.pdfbox.cos.COSDictionary
import com.tom_roush.pdfbox.cos.COSName
import com.tom_roush.pdfbox.pdmodel.PDDocument
import dev.toolbox.core.processing.MAX_PDF_PAGES
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import java.util.Collections
import java.util.IdentityHashMap

/** PDFBox uses declared subtree counts for indexing and builds an eager queue for iteration. */
internal suspend fun validatePdfPageTree(document: PDDocument) {
    val job = currentCoroutineContext()
    val seen = Collections.newSetFromMap(IdentityHashMap<COSDictionary, Boolean>())
    var pages = 0
    val root = document.pages.cosObject
    require(root.getLong(COSName.COUNT, -1L) in 1L..MAX_PDF_PAGES.toLong()) {
        "Choose a PDF with 1–2,000 pages."
    }

    fun visit(node: COSDictionary, parent: COSDictionary?, depth: Int): Int {
        job.ensureActive()
        require(depth <= 128 && seen.size < 32_000) { "This PDF’s page tree is too complex." }
        require(seen.add(node) && node.getDictionaryObject(COSName.PARENT) === parent) {
            "The PDF contains inconsistent page references."
        }
        return when (node.getCOSName(COSName.TYPE)) {
            COSName.PAGE -> {
                require(parent != null && ++pages <= MAX_PDF_PAGES) { "The PDF exceeds the page limit." }
                1
            }
            COSName.PAGES -> {
                val children = node.getDictionaryObject(COSName.KIDS) as? COSArray
                require(children != null && children.size() <= 32_000 - seen.size) { "Invalid PDF page tree." }
                var childPages = 0
                for (index in 0 until children.size()) {
                    val child = children.getObject(index) as? COSDictionary
                    requireNotNull(child) { "The PDF contains an invalid page reference." }
                    childPages += visit(child, node, depth + 1)
                }
                require(node.getLong(COSName.COUNT, -1L) == childPages.toLong()) { "The PDF’s page count is inconsistent." }
                childPages
            }
            else -> throw IllegalArgumentException("Unrecognized object in the PDF page tree.")
        }
    }
    visit(root, null, 0)
}
