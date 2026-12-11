package dev.toolbox.feature.convert

import dev.toolbox.core.catalog.ToolEntry
import dev.toolbox.core.catalog.ToolGroup
import dev.toolbox.core.catalog.ToolStatus
import dev.toolbox.core.processing.PdfOperation
import dev.toolbox.core.processing.ImageOperation
import dev.toolbox.core.processing.TextOperation
import dev.toolbox.core.processing.ConvertOperation
import dev.toolbox.core.media.nativeMediaUnavailableReason

private val ConvertOperation.description: String get() = when (this) {
    ConvertOperation.IMAGE_PDF -> "Place each selected image on its own PDF page in the order shown."
    ConvertOperation.PDF_IMAGES -> "Render PDF pages at 72 dpi and save the PNG files in a ZIP."
    ConvertOperation.PDF_TEXT -> "Read a PDF’s existing text and save it as UTF-8."
    ConvertOperation.PDF_HTML -> "Export the PDF’s existing text as escaped HTML, grouped by page."
    ConvertOperation.PDF_MARKDOWN -> "Save selectable PDF text as Markdown with numbered page headings and paragraphs."
    ConvertOperation.HTML_PDF -> "Lay out local HTML text on printable pages with basic formatting."
    ConvertOperation.MARKDOWN_PDF -> "Typeset supported Markdown text and headings into PDF pages."
    ConvertOperation.DOCX_PDF -> "Reflow body paragraphs and simple table text from a Word document."
    ConvertOperation.XLSX_PDF -> "Print a single values-only worksheet as a paginated table."
    ConvertOperation.PPTX_PDF -> "Print text-only slides in presentation order."
    ConvertOperation.EPUB_PDF -> "Reflow XHTML chapters from a DRM-free EPUB in reading order."
    ConvertOperation.PDF_EPUB -> "Create an EPUB from a PDF’s existing text with one chapter per page."
    ConvertOperation.STRUCTURED -> "Convert between CSV, JSON, XML and YAML using local files."
    ConvertOperation.MARKDOWN_HTML -> "Export a Markdown file as local HTML."
    ConvertOperation.MARKDOWN_TEXT -> "Save a plain-text reading copy of a Markdown file."
    ConvertOperation.HTML_MARKDOWN -> "Convert supported HTML elements to Markdown."
    ConvertOperation.HTML_TEXT -> "Extract readable text from local HTML."
    ConvertOperation.IMAGE_FORMAT -> "Choose JPEG, PNG, WebP, BMP, TIFF, GIF or device-supported HEIC."
    ConvertOperation.VIDEO_FORMAT -> "Re-encode supported video to MP4 or Matroska."
    ConvertOperation.AUDIO_FORMAT -> "Convert a supported local audio track to WAV, M4A, FLAC or Ogg."
    else -> error("Use the Audio group for audio edits.")
}

val convertTools = ToolGroup(
    id = "convert",
    title = "Convert",
    tools = ConvertOperation.entries.filter { it.kind.startsWith("convert_") }.map { op ->
        val unavailable = if (op.needsNativeMedia) nativeMediaUnavailableReason() else null
        if (unavailable == null) ToolEntry(op.title, ToolStatus.AVAILABLE, op.description, op.kind)
        else ToolEntry(op.title, ToolStatus.UNSUPPORTED, unavailable)
    } + listOf(
        ToolEntry("Batch conversion queue", ToolStatus.AVAILABLE, "Convert up to 16 files with common settings into a selected folder.", "convert_batch"),
        ToolEntry("Conversion presets", ToolStatus.AVAILABLE, "Save and reuse the settings for file conversions.", "convert_presets"),
        ToolEntry(
            "PDF to PNG", ToolStatus.AVAILABLE,
            "Render pages at 72 or 144 dpi and save the PNG files in a ZIP.", PdfOperation.RENDER.kind,
        ),
        ToolEntry(
            "PDF to text", ToolStatus.AVAILABLE,
            "Export a document’s existing text to a UTF-8 file.", PdfOperation.TEXT.kind,
        ),
        ToolEntry(
            "Image format conversion", ToolStatus.AVAILABLE,
            "Convert still images between the seven supported formats, subject to device and codec limits.", ImageOperation.CONVERT.kind,
        ),
        ToolEntry(
            TextOperation.DELIMITER.title, ToolStatus.AVAILABLE,
            "Convert quoted CSV, TSV and semicolon-delimited text.", TextOperation.DELIMITER.kind,
        ),
        ToolEntry(TextOperation.TABLE.title, ToolStatus.AVAILABLE,
            "Convert CSV, TSV, JSON and a single XLSX worksheet.", TextOperation.TABLE.kind),
        ToolEntry(TextOperation.MARKDOWN.title, ToolStatus.AVAILABLE,
            "Preview Markdown and export HTML or plain text.", TextOperation.MARKDOWN.kind),
        ToolEntry(TextOperation.HTML.title, ToolStatus.AVAILABLE,
            "Convert HTML into Markdown or plain text.", TextOperation.HTML.kind),
        ToolEntry("MOBI and DRM-protected e-books", ToolStatus.UNSUPPORTED,
            "This build has no MOBI reader or writer. The EPUB reader supports local, unencrypted publications."),
    ),
)
