package dev.toolbox.core.processing

import java.io.File

/** The kind is stored in Room history and used in navigation routes. Keep these IDs stable. */
enum class PdfOperation(val kind: String, val title: String, val mime: String, val fileName: String) {
    EXTRACT("pdf_extract", "Extract pages", "application/pdf", "extracted.pdf"),
    REORDER("pdf_reorder", "Reorder pages", "application/pdf", "reordered.pdf"),
    DELETE("pdf_delete", "Delete pages", "application/pdf", "remaining-pages.pdf"),
    ROTATE("pdf_rotate", "Rotate pages", "application/pdf", "rotated.pdf"),
    CROP("pdf_crop", "Crop pages", "application/pdf", "cropped.pdf"),
    INSERT_BLANK("pdf_insert_blank", "Insert blank page", "application/pdf", "with-blank-page.pdf"),
    SPLIT_COUNT("pdf_split_count", "Split by page count", "application/zip", "split-pages.zip"),
    SPLIT_RANGES("pdf_split_ranges", "Split by ranges", "application/zip", "split-ranges.zip"),
    RENDER("pdf_render", "Export pages as PNG", "application/zip", "page-images.zip"),
    TEXT("pdf_text", "Extract PDF text", "text/plain", "document-text.txt"),
    EDIT_TEXT("pdf_edit_text", "Edit PDF text", "application/pdf", "edited-text.pdf"),
    PROPERTIES("pdf_properties", "Inspect PDF properties", "text/plain", "pdf-properties.txt"),
    SPLIT_SIZE("pdf_split_size", "Split by file size", "application/zip", "split-by-size.zip"),
    SPLIT_BOOKMARKS("pdf_split_bookmarks", "Split at bookmarks", "application/zip", "chapters.zip"),
    METADATA("pdf_metadata", "Edit PDF metadata", "application/pdf", "updated-metadata.pdf"),
    BOOKMARKS("pdf_bookmarks", "Edit bookmarks", "application/pdf", "bookmarked.pdf"),
    IMAGES("pdf_images", "Extract embedded images", "application/zip", "embedded-images.zip"),
    REPAIR("pdf_repair", "Repair PDF structure", "application/pdf", "repaired.pdf"),
    COMPRESS("pdf_compress", "Compress PDF", "application/pdf", "compressed.pdf"),
    SIGN("pdf_sign", "Add a signature", "application/pdf", "signed-visually.pdf"),
    ANNOTATE("pdf_annotate", "Annotate PDF", "application/pdf", "annotated.pdf"),
    WATERMARK("pdf_watermark", "Add a watermark", "application/pdf", "watermarked.pdf"),
    HEADER_FOOTER("pdf_header_footer", "Headers, footers and page numbers", "application/pdf", "numbered.pdf"),
    FILL_FORM("pdf_fill_form", "Fill a PDF form", "application/pdf", "filled-form.pdf"),
    FLATTEN("pdf_flatten", "Flatten forms and annotations", "application/pdf", "flattened.pdf"),
    REDACT("pdf_redact", "Redact page regions", "application/pdf", "redacted.pdf"),
    COMPARE("pdf_compare", "Compare two PDFs", "application/pdf", "comparison.pdf"),
    PROTECT("pdf_protect", "Password-protect PDF", "application/pdf", "protected.pdf"),
    UNLOCK("pdf_unlock", "Remove PDF password", "application/pdf", "unlocked.pdf");

    val needsPassword: Boolean get() = this == PROTECT || this == UNLOCK

    companion object {
        fun fromKind(kind: String): PdfOperation? = entries.find { it.kind == kind }
    }
}

/** A page-content text string. The original is revalidated against the source during export. */
data class PdfRunEdit(val page: Int, val operatorIndex: Int, val stringIndex: Int, val original: String, val replacement: String) {
    fun sameRun(other: PdfRunEdit) = page == other.page && operatorIndex == other.operatorIndex && stringIndex == other.stringIndex
}

data class PdfOptions(
    val operation: PdfOperation,
    val pages: String = "",
    val degrees: Int = 90,
    val position: Int = 0,
    val margins: List<Float> = listOf(0f, 0f, 0f, 0f),
    val chunkSize: Int = 1,
    val dpi: Int = 72,
    val value: String = "",
    val mode: String = "",
    val region: List<Float> = listOf(0f, 0f, 1f, 1f),
    val points: String = "",
    val findText: String = "",
    val replacementText: String = "",
    val runEdits: List<PdfRunEdit> = emptyList(),
) {
    val requiresAdditionalInput: Boolean get() = operation == PdfOperation.COMPARE || operation == PdfOperation.SIGN && mode == "image"
    /** Checks user input before the output picker opens. The engine also checks the actual document. */
    fun validate() {
        require(value.length <= 16_384 && mode.length <= 40 && points.length <= 65_536) { "The tool settings exceed the size limit." }
        when (operation) {
            PdfOperation.EXTRACT, PdfOperation.REORDER, PdfOperation.DELETE -> parsePdfPages(pages, MAX_PDF_PAGES)
            PdfOperation.SPLIT_RANGES -> parsePdfGroups(pages, MAX_PDF_PAGES)
            PdfOperation.ROTATE, PdfOperation.CROP, PdfOperation.RENDER, PdfOperation.SIGN, PdfOperation.ANNOTATE,
            PdfOperation.WATERMARK, PdfOperation.HEADER_FOOTER, PdfOperation.REDACT, PdfOperation.EDIT_TEXT ->
                if (pages.isNotBlank()) parsePdfPages(pages, MAX_PDF_PAGES)
            else -> Unit
        }
        when (operation) {
            PdfOperation.EDIT_TEXT -> {
                if (runEdits.isNotEmpty()) {
                    require(findText.isEmpty() && replacementText.isEmpty() && pages.isEmpty()) { "Choose one text editing mode." }
                    require(runEdits.size <= 256 && runEdits.distinctBy { Triple(it.page, it.operatorIndex, it.stringIndex) }.size == runEdits.size) {
                        "Make up to 256 distinct text edits per export."
                    }
                    require(runEdits.all {
                        it.page in 1..MAX_PDF_PAGES && it.operatorIndex >= 0 && it.stringIndex >= 0 &&
                            it.original.isNotBlank() && it.original.length <= 512 && it.replacement.length <= 512 &&
                            it.original.none(Char::isISOControl) && it.replacement.none(Char::isISOControl) && it.original != it.replacement
                    }) { "Choose editable single-line text and enter a different value of up to 512 characters." }
                    return
                }
                require(findText.isNotBlank() && findText.length <= 512 && replacementText.length <= 512 &&
                    findText.none(Char::isISOControl) && replacementText.none(Char::isISOControl)) {
                    "Enter single-line text to find and replace, up to 512 characters each."
                }
                require(findText != replacementText) { "Enter a different replacement or leave it empty to delete the matching text." }
            }
            PdfOperation.ROTATE -> require(degrees in setOf(-90, 90, 180, 270)) { "Choose a quarter-turn rotation." }
            PdfOperation.CROP -> require(margins.size == 4 && margins.all { it.isFinite() && it >= 0 } && margins.any { it > 0 }) {
                "Enter four nonnegative margins with at least one positive value."
            }
            PdfOperation.INSERT_BLANK -> require(position in 0..MAX_PDF_PAGES) { "Enter an existing page number, or 0 to append." }
            PdfOperation.SPLIT_COUNT -> require(chunkSize in 1..MAX_PDF_PAGES) { "Choose 1–2,000 pages per part." }
            PdfOperation.RENDER -> require(dpi == 72 || dpi == 144) { "Choose 72 or 144 dpi." }
            PdfOperation.SPLIT_SIZE -> require(value.trim().toIntOrNull() in 1..2_097_151) { "Enter a maximum part size of 1–2,097,151 KiB." }
            PdfOperation.REDACT -> validateRegion(region)
            PdfOperation.SIGN -> {
                validateRegion(region)
                require(mode == "image" || mode == "draw" && points.isNotBlank()) { "Import a signature image or draw a signature." }
            }
            PdfOperation.ANNOTATE -> {
                validateRegion(region)
                require(mode in setOf("highlight", "underline", "strike", "comment", "rectangle", "ellipse", "text")) { "Choose an annotation type." }
                if (mode == "comment" || mode == "text") require(value.isNotBlank()) { "Enter the annotation text." }
            }
            PdfOperation.HEADER_FOOTER -> require(mode in setOf("header", "footer") && value.isNotBlank()) { "Choose a position and enter a template." }
            PdfOperation.WATERMARK -> {
                validateRegion(region)
                require(value.isNotBlank()) { "Enter the watermark text." }
            }
            PdfOperation.FILL_FORM, PdfOperation.METADATA ->
                require(value.isNotBlank()) { "Enter the requested text or field assignments." }
            else -> Unit
        }
    }
}

/** A semicolon starts a new output PDF. Outputs may omit pages, but cannot share one. */
fun parsePdfGroups(spec: String, pageCount: Int): List<List<Int>> {
    require(spec.length <= 16_384) { "The page range expression is too long." }
    val seen = mutableSetOf<Int>()
    return spec.splitToSequence(';').map { group ->
        val pages = parsePdfPages(group, pageCount)
        require(pages.all { seen.add(it) }) { "A page can appear in only one split group." }
        pages
    }.toList()
}

fun interface PdfProcessor {
    suspend fun process(options: PdfOptions, input: File, output: File, progress: suspend (Int) -> Unit)

    suspend fun processInputs(options: PdfOptions, inputs: List<File>, password: String?, output: File, progress: suspend (Int) -> Unit) {
        require(password == null && !options.operation.needsPassword && !options.requiresAdditionalInput) {
            "This processor does not implement credential or secondary-file processing."
        }
        process(options, inputs.single(), output, progress)
    }
}

fun validateRegion(rect: List<Float>) {
    require(rect.size == 4 && rect.all { it.isFinite() && it in 0f..1f } && rect[0] < rect[2] && rect[1] < rect[3]) {
        "Enter a positive rectangle within the page or image."
    }
}

fun PdfOperation.validatePassword(password: String?) {
    when (this) {
        PdfOperation.PROTECT -> require(password != null && password.length in 8..127 && password.all { it.code in 32..126 } && password.isNotBlank()) {
            "Use an 8–127 character password made of printable ASCII characters."
        }
        PdfOperation.UNLOCK -> require(!password.isNullOrEmpty() && password.length <= 1024) { "Enter the PDF owner password." }
        PdfOperation.PROPERTIES -> require(password == null || password.length <= 1024) { "The password exceeds the input limit." }
        else -> require(password == null) { "Unexpected password for this tool." }
    }
}
