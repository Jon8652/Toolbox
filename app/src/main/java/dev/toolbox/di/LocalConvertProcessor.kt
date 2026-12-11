package dev.toolbox.di

import dev.toolbox.core.processing.*
import dev.toolbox.core.processing.ConvertOperation.*
import dev.toolbox.feature.audio.AudioFileProcessor
import dev.toolbox.feature.convert.DocumentConversions
import dev.toolbox.feature.text.StructuredConversions
import dev.toolbox.feature.text.decodeText
import java.io.File
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext

/** File conversions and editor shortcuts use the same format implementations. */
internal class LocalConvertProcessor(
    private val documents: DocumentConversions,
    private val audio: AudioFileProcessor,
    private val pdf: PdfProcessor,
    private val image: ImageProcessor,
    private val video: VideoProcessor,
    private val text: TextProcessor,
    private val companionAudio: dev.toolbox.feature.audio.AudioCompanionTools = dev.toolbox.feature.audio.AudioCompanionTools(),
) : ConvertProcessor {
    override suspend fun process(options: ConvertOptions, inputs: List<File>, output: File, progress: suspend (Int) -> Unit) =
        withContext(Dispatchers.IO) {
            options.validate()
            val op = options.operation
            require(inputs.size in op.minInputs..op.maxInputs) { "Select the required conversion inputs." }
            require(inputs.all { it.isFile && it.length() in 0..op.inputLimit } && inputs.sumOf(File::length) <= op.inputLimit) {
                "The selected files exceed the input limit."
            }
            require(inputs.none { it.canonicalFile == output.canonicalFile } &&
                (!output.exists() || output.isFile && output.length() == 0L)) { "Choose a new file separate from the sources." }
            var complete = false
            try {
                currentCoroutineContext().ensureActive()
                progress(0)
                when (op) {
                    PDF_PORTFOLIO -> documents.process(op, inputs, output, options.portfolioNames, progress)
                    IMAGE_PDF, PDF_HTML, PDF_MARKDOWN, HTML_PDF, MARKDOWN_PDF, DOCX_PDF, XLSX_PDF, PPTX_PDF, EPUB_PDF, PDF_EPUB ->
                        documents.process(op, inputs, output, progress)
                    PDF_IMAGES, PDF_TEXT -> pdf.process(PdfOptions(if (op == PDF_IMAGES) PdfOperation.RENDER else PdfOperation.TEXT),
                        inputs.single(), output, progress)
                    VIDEO_FORMAT -> video.processInputs(VideoOptions(VideoOperation.CONVERT, mode = options.videoFormat), inputs, output, progress)
                    IMAGE_FORMAT -> image.process(ImageOptions(ImageOperation.CONVERT, format = options.imageFormat), inputs.single(), output, progress)
                    AUDIO_TAGS, AUDIO_WAVEFORM, AUDIO_NOTES -> companionAudio.process(options, inputs.single(), output, progress)
                    AUDIO_FORMAT, AUDIO_TRIM, AUDIO_NORMALIZE, AUDIO_SPLIT, AUDIO_MERGE, AUDIO_MIX, AUDIO_COMPRESS,
                    AUDIO_FADE, AUDIO_DENOISE, AUDIO_EQ, AUDIO_PITCH, AUDIO_SPEED, AUDIO_RESAMPLE, AUDIO_SILENCE,
                    AUDIO_RINGTONE -> audio.processInputs(options, inputs, output, progress)
                    STRUCTURED, HTML_MARKDOWN, HTML_TEXT, MARKDOWN_HTML, MARKDOWN_TEXT -> {
                        val source = decodeText(inputs.single().readBytes(), "UTF-8")
                        require(source.length <= TEXT_INPUT_LIMIT) { "Text inputs support up to 131,072 characters." }
                        progress(25)
                        val rendered = if (op == STRUCTURED) StructuredConversions.convert(source, options.from, options.to) else {
                            val operation = if (op == HTML_MARKDOWN || op == HTML_TEXT) TextOperation.HTML else TextOperation.MARKDOWN
                            val mode = when (op) {
                                HTML_MARKDOWN -> "Markdown"
                                MARKDOWN_HTML -> "HTML"
                                else -> "Plain text"
                            }
                            text.transform(TextRequest(operation, source, mode = mode))
                        }
                        currentCoroutineContext().ensureActive()
                        output.writeText(rendered, Charsets.UTF_8)
                    }
                }
                currentCoroutineContext().ensureActive()
                progress(100)
                complete = true
            } finally {
                if (!complete) output.delete()
            }
        }
}
