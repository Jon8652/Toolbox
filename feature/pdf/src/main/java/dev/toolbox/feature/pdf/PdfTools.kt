package dev.toolbox.feature.pdf

import dev.toolbox.core.catalog.ToolEntry
import dev.toolbox.core.catalog.ToolGroup
import dev.toolbox.core.catalog.ToolStatus
import dev.toolbox.core.processing.PdfOperation

val PdfOperation.description: String
    get() = when (this) {
        PdfOperation.EXTRACT -> "Copy selected pages into a new PDF in the order you specify."
        PdfOperation.REORDER -> "Set a new order for all pages in one document."
        PdfOperation.DELETE -> "Remove selected pages and save the remaining pages in a new PDF."
        PdfOperation.ROTATE -> "Turn selected pages clockwise in quarter turns."
        PdfOperation.CROP -> "Inset page crop boxes. Cropped content stays in the document."
        PdfOperation.INSERT_BLANK -> "Insert a blank page before a page or at the end."
        PdfOperation.SPLIT_COUNT -> "Split a document into PDFs with a fixed number of pages and save them in a ZIP."
        PdfOperation.SPLIT_RANGES -> "Choose page groups and save each group as a PDF in a ZIP."
        PdfOperation.RENDER -> "Render selected pages to PNG images and save them in a ZIP."
        PdfOperation.TEXT -> "Export existing text as UTF-8. Scanned pages need an existing text layer."
        PdfOperation.EDIT_TEXT -> "Find and replace selectable page text and save an edited PDF. Text in images, forms and separate drawing commands is outside this editor’s scope."
        PdfOperation.PROPERTIES -> "Save a plain-text report of document properties."
        PdfOperation.SPLIT_SIZE -> "Split pages into separate PDFs under a target file size, packaged in a ZIP."
        PdfOperation.SPLIT_BOOKMARKS -> "Split at top-level bookmark destinations and save the parts in a ZIP."
        PdfOperation.METADATA -> "Update the document title, author, subject or keywords."
        PdfOperation.BOOKMARKS -> "Replace the document outline with a list of named page destinations."
        PdfOperation.IMAGES -> "Export embedded image objects as PNG files in a ZIP archive."
        PdfOperation.REPAIR -> "Rewrite a readable PDF to rebuild its basic file structure."
        PdfOperation.COMPRESS -> "Losslessly compress uncompressed page content. Output size depends on the document."
        PdfOperation.SIGN -> "Draw a signature or place a signature image on selected pages."
        PdfOperation.ANNOTATE -> "Add a markup annotation, comment, shape or text box to a page region."
        PdfOperation.WATERMARK -> "Place a text watermark inside a selected region."
        PdfOperation.HEADER_FOOTER -> "Add a header or footer with optional page numbers."
        PdfOperation.FILL_FORM -> "Set named text and checkbox fields in a PDF form."
        PdfOperation.FLATTEN -> "Flatten supported annotations and forms using their embedded appearances."
        PdfOperation.REDACT -> "Permanently mask a region in a new, rasterized PDF."
        PdfOperation.COMPARE -> "Render two documents and save a visual difference report as a PDF."
        PdfOperation.PROTECT -> "Encrypt a new PDF with a password using AES-256."
        PdfOperation.UNLOCK -> "Save an unencrypted copy using the PDF’s owner password."
    }

val pdfTools = ToolGroup(
    id = "pdf",
    title = "PDF",
    tools = listOf(
        ToolEntry(
            "Merge PDFs", ToolStatus.AVAILABLE,
            "Combine 2–32 unencrypted documents in the order you choose.",
            kind = "pdf",
        ),
    ) + PdfOperation.entries.map { operation ->
        ToolEntry(operation.title, ToolStatus.AVAILABLE, operation.description, kind = operation.kind)
    },
)
