package dev.toolbox.feature.pdf

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.PointF
import com.tom_roush.pdfbox.android.PDFBoxResourceLoader
import com.tom_roush.pdfbox.io.MemoryUsageSetting
import com.tom_roush.pdfbox.pdmodel.PDDocument
import com.tom_roush.pdfbox.pdmodel.PDPage
import com.tom_roush.pdfbox.pdmodel.PDPageContentStream
import com.tom_roush.pdfbox.pdmodel.common.PDRectangle
import com.tom_roush.pdfbox.pdmodel.font.PDFont
import com.tom_roush.pdfbox.pdmodel.font.PDType0Font
import com.tom_roush.pdfbox.pdmodel.graphics.image.LosslessFactory
import com.tom_roush.pdfbox.pdmodel.graphics.state.PDExtendedGraphicsState
import com.tom_roush.pdfbox.util.Matrix
import dev.toolbox.core.processing.ProcessingLimits
import dev.toolbox.core.processing.PdfOperation
import dev.toolbox.core.processing.PdfOptions
import dev.toolbox.core.processing.parsePdfPages
import dev.toolbox.core.processing.validateRegion
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import java.io.File

internal suspend fun processPdfMarkup(
    options: PdfOptions, input: File, additional: File?, output: File, progress: suspend (Int) -> Unit,
) {
    options.validate()
    validatePdfInputs(listOfNotNull(input, additional), output, merge = additional != null)
    require(options.requiresAdditionalInput == (additional != null)) { "Choose the inputs required by this tool." }
    val scratch = MemoryUsageSetting.setupTempFileOnly(ProcessingLimits.PDF_SCRATCH_BYTES).setTempDir(output.absoluteFile.parentFile)
    var finished = false
    try {
        PDDocument.load(input, scratch).use { doc ->
            require(!doc.isEncrypted) { "Choose an unencrypted PDF." }
            validatePdfPageTree(doc)
            if (options.operation != PdfOperation.COMPARE) {
                checkMarkupFormTree(doc)
                require(doc.documentCatalog.cosObject.getDictionaryObject("Perms") == null && doc.signatureDictionaries.isEmpty()) {
                    "This operation requires a document without digital signatures."
                }
            }
            val count = doc.numberOfPages
            val targets = if (options.pages.isBlank()) (1..count).toList() else parsePdfPages(options.pages, count)
            when (options.operation) {
                PdfOperation.COMPARE -> PDDocument.load(requireNotNull(additional), scratch).use { second ->
                    require(!second.isEncrypted) { "Choose an unencrypted second PDF." }
                    validatePdfPageTree(second)
                    rasterPdf(input, count, additional, second.numberOfPages, output, emptySet(), emptyList(), progress)
                }
                PdfOperation.REDACT -> rasterPdf(input, count, null, 0, output, targets.toSet(), options.region, progress)
                else -> {
                    when (options.operation) {
                        PdfOperation.FILL_FORM -> fillPdfFields(doc, options.value, progress)
                        PdfOperation.FLATTEN -> flattenPdfAppearances(doc, progress)
                        else -> markPages(doc, options, targets, additional, progress)
                    }
                    currentCoroutineContext().ensureActive()
                    doc.saveWithCancellation(output)
                }
            }
        }
        currentCoroutineContext().ensureActive()
        finished = true
    } finally {
        if (!finished) output.delete()
    }
}

/** Maps an upright, bottom-left-origin crop to the original page's user space. */
internal class VisiblePdfPage(page: PDPage) {
    private val crop = page.cropBox
    private val rotation = Math.floorMod(page.rotation, 360)
    val width = if (rotation % 180 == 0) crop.width else crop.height
    val height = if (rotation % 180 == 0) crop.height else crop.width
    val toUser: Matrix

    init {
        require(width.isFinite() && height.isFinite() && width > 0 && height > 0) { "Invalid page dimensions." }
        toUser = when (rotation) {
            0 -> Matrix(1f, 0f, 0f, 1f, crop.lowerLeftX, crop.lowerLeftY)
            90 -> Matrix(0f, 1f, -1f, 0f, crop.upperRightX, crop.lowerLeftY)
            180 -> Matrix(-1f, 0f, 0f, -1f, crop.upperRightX, crop.upperRightY)
            270 -> Matrix(0f, -1f, 1f, 0f, crop.lowerLeftX, crop.upperRightY)
            else -> throw IllegalArgumentException("This page has an unsupported rotation.")
        }
    }

    fun rect(region: List<Float>): PDRectangle {
        validateRegion(region)
        return PDRectangle(width * region[0], height * (1f - region[3]), width * (region[2] - region[0]), height * (region[3] - region[1]))
    }
}

private suspend fun markPages(
    doc: PDDocument, options: PdfOptions, pages: List<Int>, additional: File?, progress: suspend (Int) -> Unit,
) {
    val signature = if (options.operation == PdfOperation.SIGN && options.mode == "image") {
        val image = loadSignature(requireNotNull(additional))
        try { LosslessFactory.createFromImage(doc, image) } finally { image.recycle() }
    } else null
    val strokes = if (options.operation == PdfOperation.SIGN && options.mode == "draw") signatureStrokes(options.points) else emptyList()
    val font by lazy {
        PDFBoxResourceLoader.getStream("com/tom_roush/pdfbox/resources/ttf/LiberationSans-Regular.ttf").use { PDType0Font.load(doc, it) }
    }
    for ((index, number) in pages.withIndex()) {
        currentCoroutineContext().ensureActive()
        val page = doc.getPage(number - 1)
        val visible = VisiblePdfPage(page)
        if (options.operation == PdfOperation.ANNOTATE) {
            annotatePdf(doc, page, visible, options, if (options.mode == "text") font else null)
        } else PDPageContentStream(doc, page, PDPageContentStream.AppendMode.APPEND, true, true).use { stream ->
            stream.transform(visible.toUser)
            when (options.operation) {
                PdfOperation.SIGN -> {
                    val rect = visible.rect(options.region)
                    when (options.mode) {
                        "image" -> {
                            val image = requireNotNull(signature)
                            val scale = minOf(rect.width / image.width, rect.height / image.height)
                            val w = image.width * scale
                            val h = image.height * scale
                            stream.drawImage(image, rect.lowerLeftX + (rect.width - w) / 2, rect.lowerLeftY + (rect.height - h) / 2, w, h)
                        }
                        "draw" -> {
                            stream.setLineWidth(minOf(rect.width, rect.height).times(0.025f).coerceAtMost(3f))
                            stream.setLineCapStyle(1)
                            stream.setLineJoinStyle(1)
                            for (stroke in strokes) {
                                for ((i, point) in stroke.withIndex()) {
                                    val x = rect.lowerLeftX + point.x * rect.width
                                    val y = rect.upperRightY - point.y * rect.height
                                    if (i == 0) stream.moveTo(x, y) else stream.lineTo(x, y)
                                }
                                stream.stroke()
                            }
                        }
                        else -> throw IllegalArgumentException("Choose a drawn or image signature.")
                    }
                }
                PdfOperation.WATERMARK -> {
                    stream.setGraphicsStateParameters(PDExtendedGraphicsState().apply { nonStrokingAlphaConstant = 0.35f })
                    stream.writeFittedText(options.value, visible.rect(options.region), font, 64f)
                }
                PdfOperation.HEADER_FOOTER -> {
                    val region = when (options.mode) {
                        "header" -> listOf(.05f, .018f, .95f, .075f)
                        "footer" -> listOf(.05f, .925f, .95f, .982f)
                        else -> throw IllegalArgumentException("Choose header or footer.")
                    }
                    val text = options.value.replace("{page}", number.toString()).replace("{pages}", doc.numberOfPages.toString())
                    stream.writeFittedText(text, visible.rect(region), font, 12f)
                }
                else -> error("Unknown page marking operation.")
            }
        }
        progress(90 * (index + 1) / pages.size)
    }
}

internal fun PDPageContentStream.writeFittedText(text: String, rect: PDRectangle, font: PDFont, maxSize: Float) {
    require(text.isNotBlank() && text.length <= 256 && text.none(Char::isISOControl)) { "Enter one line of 1–256 printable characters." }
    val units = try { font.getStringWidth(text) / 1000f } catch (e: IllegalArgumentException) {
        throw IllegalArgumentException("The bundled font cannot display one of these characters.", e)
    }
    require(units > 0) { "Choose text with visible characters." }
    val size = minOf(maxSize, rect.width * .94f / units, rect.height * .70f)
    beginText()
    setFont(font, size)
    newLineAtOffset(rect.lowerLeftX + (rect.width - units * size) / 2, rect.lowerLeftY + (rect.height - .70f * size) / 2)
    showText(text)
    endText()
}

private fun signatureStrokes(spec: String): List<List<PointF>> {
    var total = 0
    return spec.split(';').map { stroke ->
        stroke.trim().split(Regex("\\s+")).map { token ->
            require(++total <= 2048) { "Use at most 2,048 signature points." }
            val pair = token.split(',')
            require(pair.size == 2) { "Enter each signature point as x,y." }
            val (x, y) = pair.map {
                val coordinate = it.toFloatOrNull()
                require(coordinate != null && coordinate.isFinite() && coordinate in 0f..1f) { "Signature points must be between 0 and 1." }
                coordinate
            }
            PointF(x, y)
        }.also { require(it.size >= 2) { "Each signature stroke needs at least two points." } }
    }
}

private fun loadSignature(file: File): Bitmap {
    require(file.length() in 1L..16L * 1024 * 1024) { "Choose a signature image of at most 16 MiB." }
    val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
    BitmapFactory.decodeFile(file.path, bounds)
    require(bounds.outMimeType in setOf("image/png", "image/jpeg") && bounds.outWidth in 1..8192 && bounds.outHeight in 1..8192 &&
        bounds.outWidth.toLong() * bounds.outHeight <= minOf(4_000_000L, Runtime.getRuntime().maxMemory() / 48)) {
        "Choose a PNG or JPEG within the device’s 4-megapixel signature limit."
    }
    return requireNotNull(BitmapFactory.decodeFile(file.path)) { "The signature image could not be decoded." }
}
