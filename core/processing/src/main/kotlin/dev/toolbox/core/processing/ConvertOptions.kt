package dev.toolbox.core.processing

import java.io.File

private val imageTypes = listOf("image/jpeg", "image/png", "image/webp", "image/gif", "image/bmp", "image/x-ms-bmp", "image/tiff", "image/heic", "image/heif")
private val audioTypes = listOf("audio/mpeg", "audio/flac", "audio/x-flac", "audio/wav", "audio/x-wav", "audio/mp4", "audio/x-m4a", "audio/aac", "audio/x-aac", "audio/ogg", "application/ogg")
private val markdownTypes = listOf("text/plain", "text/markdown", "text/x-markdown")
private val dataTypes = listOf("text/csv", "text/plain", "application/json", "application/xml", "text/xml", "application/yaml", "application/x-yaml", "text/yaml")
private val pdfType = listOf("application/pdf")
private const val OFFICE = "application/vnd.openxmlformats-officedocument."

enum class ConvertOperation(val kind: String, val title: String, val inputMimes: List<String>, val extension: String) {
    IMAGE_PDF("convert_image_pdf", "Images to PDF", imageTypes, "pdf"),
    PDF_PORTFOLIO("media_pdf_portfolio", "Build a PDF portfolio", listOf("*/*"), "pdf"),
    PDF_IMAGES("convert_pdf_images", "PDF to PNG files", pdfType, "zip"),
    PDF_TEXT("convert_pdf_text", "PDF to text file", pdfType, "txt"),
    PDF_HTML("convert_pdf_html", "PDF to HTML", pdfType, "html"),
    PDF_MARKDOWN("convert_pdf_markdown", "PDF to Markdown", pdfType, "md"),
    HTML_PDF("convert_html_pdf", "HTML to PDF", listOf("text/html", "application/xhtml+xml", "text/plain"), "pdf"),
    MARKDOWN_PDF("convert_markdown_pdf", "Markdown to PDF", markdownTypes, "pdf"),
    DOCX_PDF("convert_docx_pdf", "DOCX to PDF", listOf(OFFICE + "wordprocessingml.document"), "pdf"),
    XLSX_PDF("convert_xlsx_pdf", "XLSX to PDF", listOf(OFFICE + "spreadsheetml.sheet"), "pdf"),
    PPTX_PDF("convert_pptx_pdf", "PPTX to PDF", listOf(OFFICE + "presentationml.presentation"), "pdf"),
    EPUB_PDF("convert_epub_pdf", "EPUB to PDF", listOf("application/epub+zip"), "pdf"),
    PDF_EPUB("convert_pdf_epub", "PDF to EPUB", pdfType, "epub"),
    STRUCTURED("convert_structured", "Convert structured data", dataTypes, "json"),
    MARKDOWN_HTML("convert_markdown_html", "Markdown file to HTML", markdownTypes, "html"),
    MARKDOWN_TEXT("convert_markdown_text", "Markdown file to plain text", markdownTypes, "txt"),
    HTML_MARKDOWN("convert_html_markdown", "HTML file to Markdown", listOf("text/html", "text/plain"), "md"),
    HTML_TEXT("convert_html_text", "HTML file to plain text", listOf("text/html", "text/plain"), "txt"),
    IMAGE_FORMAT("convert_image_format", "Convert an image file", imageTypes, "png"),
    VIDEO_FORMAT("convert_video_format", "Convert a video file", listOf("video/mp4","video/x-matroska"), "mp4"),
    AUDIO_FORMAT("convert_audio_format", "Convert an audio file", audioTypes, "wav"),
    AUDIO_TRIM("audio_trim", "Trim audio", audioTypes, "wav"),
    AUDIO_NORMALIZE("audio_normalize", "Normalize audio", audioTypes, "wav"),
    AUDIO_SPLIT("audio_split", "Split audio", audioTypes, "zip"),
    AUDIO_MERGE("audio_merge", "Merge audio", audioTypes, "wav"),
    AUDIO_MIX("audio_mix", "Mix tracks", audioTypes, "wav"),
    AUDIO_COMPRESS("audio_compress", "Compress audio", audioTypes, "wav"),
    AUDIO_FADE("audio_fade", "Fade in and out", audioTypes, "wav"),
    AUDIO_DENOISE("audio_denoise", "Reduce noise", audioTypes, "wav"),
    AUDIO_EQ("audio_eq", "Equalizer", audioTypes, "wav"),
    AUDIO_PITCH("audio_pitch", "Change pitch", audioTypes, "wav"),
    AUDIO_SPEED("audio_speed", "Change audio speed", audioTypes, "wav"),
    AUDIO_RESAMPLE("audio_resample", "Change sample rate and channels", audioTypes, "wav"),
    AUDIO_SILENCE("audio_silence", "Remove silence", audioTypes, "wav"),
    AUDIO_RINGTONE("audio_ringtone", "Create a ringtone", audioTypes, "wav"),
    AUDIO_TAGS("audio_tags", "Edit MP3 tags", listOf("audio/mpeg"), "mp3"),
    AUDIO_WAVEFORM("audio_waveform", "View waveform", audioTypes, "png"),
    AUDIO_NOTES("audio_notes", "Timestamped notes", audioTypes, "txt");

    val minInputs get() = if (this == AUDIO_MERGE || this == AUDIO_MIX) 2 else 1
    val maxInputs get() = when (this) {
        AUDIO_MERGE, AUDIO_MIX -> 8
        IMAGE_PDF, PDF_PORTFOLIO -> 16
        else -> 1
    }
    val isAudio get() = this == AUDIO_FORMAT || kind.startsWith("audio_")
    val hasAudioEncoder get() = isAudio && this != AUDIO_TAGS && this != AUDIO_NOTES && this != AUDIO_WAVEFORM
    val privateDraft get() = this == AUDIO_TAGS || this == AUDIO_NOTES
    val needsNativeMedia get() = hasAudioEncoder || this == AUDIO_WAVEFORM || this == AUDIO_NOTES || this == VIDEO_FORMAT
    val inputLimit: Long get() = when (this) {
        IMAGE_PDF, IMAGE_FORMAT -> ProcessingLimits.IMAGE_BYTES
        STRUCTURED, HTML_MARKDOWN, HTML_TEXT, MARKDOWN_HTML, MARKDOWN_TEXT, HTML_PDF, MARKDOWN_PDF -> 4L * TEXT_INPUT_LIMIT
        XLSX_PDF -> ProcessingLimits.WORKBOOK_BYTES.toLong()
        VIDEO_FORMAT -> ProcessingLimits.VIDEO_BYTES
        else -> if (isAudio) ProcessingLimits.AUDIO_BYTES else ProcessingLimits.PDF_BYTES
    }
    companion object {
        fun fromKind(kind: String) = entries.find { it.kind == kind }
    }
}

data class ConvertOptions(
    val operation: ConvertOperation,
    val from: String = "csv",
    val to: String = "json",
    val audioFormat: String = if (operation == ConvertOperation.AUDIO_COMPRESS) "m4a" else "wav",
    val startMs: Long = 0,
    val endMs: Long = 1000,
    val imageFormat: String = "png",
    val videoFormat: String = "mp4",
    val audioSettings: AudioSettings = AudioSettings(),
    val audioTags: String = "",
    val audioNotes: String = "",
    val portfolioNames: List<String> = emptyList(),
) {
    fun validate() {
        require(from in dataFormats && to in dataFormats && from != to) { "Choose different supported data formats." }
        require(audioFormat in audioFormats && imageFormat in imageFormats && videoFormat in videoFormats) { "Choose a supported output format." }
        audioSettings.validate(operation, audioFormat)
        if (operation == ConvertOperation.AUDIO_NOTES) require(audioNotes.isNotBlank() && audioNotes.length <= 32_768) { "Enter timestamped notes (up to 32,768 characters)." }
        if (operation == ConvertOperation.AUDIO_TAGS) require(audioTags.isNotBlank() && audioTags.length <= 8192) { "Enter at least one tag (up to 8,192 characters)." }
        if (operation == ConvertOperation.AUDIO_RINGTONE) require(endMs - startMs in 1..30_000) { "Choose a ringtone interval up to 30 seconds." }
        if (operation == ConvertOperation.AUDIO_TRIM || operation == ConvertOperation.AUDIO_RINGTONE) require(startMs in 0 until endMs && endMs <= 1_800_000) {
            "Enter an end time after the start, within 30 minutes."
        }
    }

    val outputExtension get() = when {
        operation.hasAudioEncoder && operation != ConvertOperation.AUDIO_SPLIT -> audioFormat
        operation == ConvertOperation.IMAGE_FORMAT -> if (imageFormat == "jpeg") "jpg" else imageFormat
        operation == ConvertOperation.VIDEO_FORMAT -> videoFormat
        operation == ConvertOperation.STRUCTURED -> to
        else -> operation.extension
    }
    val outputName get() = (when(operation) {
        ConvertOperation.AUDIO_TRIM -> "trimmed"
        ConvertOperation.AUDIO_NORMALIZE -> "normalized"
        ConvertOperation.PDF_IMAGES -> "pages"
        ConvertOperation.PDF_PORTFOLIO -> "portfolio"
        else -> if (operation.kind.startsWith("audio_")) operation.kind.removePrefix("audio_") else "converted"
    }) + "." + outputExtension
    val outputMime get() = when (outputExtension) {
        "pdf" -> "application/pdf"
        "epub" -> "application/epub+zip"
        "zip" -> "application/zip"
        "txt" -> "text/plain"
        "md" -> "text/markdown"
        "html" -> "text/html"
        "xml" -> "application/xml"
        "json" -> "application/json"
        "yaml" -> "application/yaml"
        "csv" -> "text/csv"
        "wav" -> "audio/wav"
        "m4a" -> "audio/mp4"
        "mp3" -> "audio/mpeg"
        "flac" -> "audio/flac"
        "ogg" -> "audio/ogg"
        "mp4" -> "video/mp4"
        "mkv" -> "video/x-matroska"
        "jpg" -> "image/jpeg"
        else -> "image/$outputExtension"
    }
    companion object {
        val dataFormats = listOf("csv", "json", "xml", "yaml")
        val audioFormats = listOf("wav", "m4a", "flac", "ogg")
        val imageFormats = listOf("png", "jpeg", "webp", "gif", "bmp", "tiff", "heic")
        val videoFormats = listOf("mp4", "mkv")
    }
}

fun interface ConvertProcessor {
    suspend fun process(options: ConvertOptions, inputs: List<File>, output: File, progress: suspend (Int) -> Unit)
}
