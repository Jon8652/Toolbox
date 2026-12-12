package dev.toolbox.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Slider
import androidx.compose.material3.Text
import androidx.compose.material3.OutlinedTextField
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.saveable.listSaver
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import dev.toolbox.core.processing.ImageOperation
import dev.toolbox.core.processing.ImageOptions
import dev.toolbox.core.processing.SourceAspectRatio
import dev.toolbox.feature.image.validateImagePoints
import dev.toolbox.feature.image.readDisplayImageSize
import dev.toolbox.feature.image.suggestImageDimensions
import dev.toolbox.feature.image.upscaledImageDimensions
import kotlin.math.roundToInt
import java.util.Locale
import android.os.Build

private data class ImageHeader(val source: String, val width: Int, val height: Int)
private val headerSaver = listSaver<ImageHeader, Any>(
    save = { listOf(it.source, it.width, it.height) },
    restore = { ImageHeader(it[0] as String, it[1] as Int, it[2] as Int) },
)

internal sealed interface ImageSizeSuggestion {
    data object Reading : ImageSizeSuggestion
    data class Ready(val width: Int, val height: Int, val ratio: SourceAspectRatio) : ImageSizeSuggestion
}

@Composable
internal fun suggestedImageSize(operation: ImageOperation?, draft: ImageDraft, selected: List<SelectedDocument>): ImageSizeSuggestion? {
    if (operation == null || selected.isEmpty()) return null
    val grid = operation == ImageOperation.COLLAGE || operation == ImageOperation.CONTACT_SHEET
    if (!grid && operation != ImageOperation.RESIZE && operation != ImageOperation.UPSCALE && !(operation == ImageOperation.BATCH && draft.mode == "resize")) return null
    val first = selected.first().uri
    val source = first.toString()
    val context = LocalContext.current
    // A returning output picker can deliver its result immediately after activity recreation.
    var header by rememberSaveable(first, stateSaver = headerSaver) { mutableStateOf(ImageHeader("", 0, 0)) }
    LaunchedEffect(first) {
        if (header.source != source) {
            val size = readDisplayImageSize(context, first)
            header = ImageHeader(source, size?.width ?: 0, size?.height ?: 0)
        }
    }
    if (header.source != source) return ImageSizeSuggestion.Reading
    if (header.width <= 0 || header.height <= 0) return null
    val (width, height) = if (operation == ImageOperation.UPSCALE) header.width to header.height
        else suggestImageDimensions(operation, header.width, header.height, selected.size, draft.columns.toIntOrNull() ?: 2)
    return ImageSizeSuggestion.Ready(width, height, SourceAspectRatio(header.width, header.height))
}

internal data class ImageDraft(
    val width: String = "", val height: String = "", val degrees: Int = 90, val axis: String = "horizontal",
    val region: List<String> = listOf("0.10", "0.10", "0.90", "0.90"),
    val format: String = "png", val quality: Int = 85,
    val mode: String = "", val value: String = "", val color: String = "#FFFFFF",
    val amount: Float = 1f, val points: String = "", val columns: String = "2",
) {
    fun options(operation: ImageOperation, sourceFormat: String? = null): ImageOptions {
        if (operation == ImageOperation.UPSCALE) {
            val sourceWidth = width.toIntOrNull()
            val sourceHeight = height.toIntOrNull()
            if (sourceWidth != null && sourceHeight != null) upscaledImageDimensions(sourceWidth, sourceHeight, amount.toInt())
            return ImageOptions(operation, amount = amount, mode = mode).also { it.validate() }
        }
        val box = if (operation in boxTools || operation == ImageOperation.BATCH && mode == "watermark")
            parsedRegion(region) else listOf(0f, 0f, 1f, 1f)
        if (operation in pointEditTools) validateImagePoints(operation, points)
        if (operation == ImageOperation.WATERMARK || operation == ImageOperation.TEXT_OVERLAY || operation == ImageOperation.BATCH && mode == "watermark") {
            require(value.isNotBlank() && value.length <= 256 && value.none(Char::isISOControl) &&
                android.graphics.Paint().measureText(value) > 0f) { "Enter one visible, printable line of up to 256 characters." }
        }
        if (format == "heic" && (operation == ImageOperation.CONVERT || operation == ImageOperation.BATCH && mode == "convert")) {
            require(Build.VERSION.SDK_INT >= 29) { "HEIC output requires Android 10 or later." }
        }
        return ImageOptions(operation, width = width.trim().toIntOrNull() ?: 0, height = height.trim().toIntOrNull() ?: 0,
            degrees = degrees, axis = axis, region = box, format = sourceFormat ?: format, quality = quality,
            mode = mode, value = value, color = color, amount = amount, points = points, columns = columns.trim().toIntOrNull() ?: 0,
        ).also { it.validate() }
    }

    companion object {
        fun initial(operation: ImageOperation?, mode: String? = null) = when (operation) {
            ImageOperation.UPSCALE -> ImageDraft(mode = "smooth", amount = 2f)
            ImageOperation.ADJUST -> {
                val setting = adjustments.firstOrNull { it.id == mode } ?: adjustments.first()
                ImageDraft(mode = setting.id, amount = setting.initial)
            }
            ImageOperation.MASK -> ImageDraft(mode = "keep")
            ImageOperation.DRAW -> ImageDraft(color = "#CD312B", amount = 5f)
            ImageOperation.CHROMA_KEY -> ImageDraft(color = "#00FF00", amount = 0.12f)
            ImageOperation.TEXT_OVERLAY, ImageOperation.WATERMARK -> ImageDraft(
                amount = if (operation == ImageOperation.WATERMARK) 0.35f else 1f,
                region = listOf("0.08", "0.75", "0.92", "0.95"),
            )
            ImageOperation.COLLAGE, ImageOperation.CONTACT_SHEET -> ImageDraft(width = "240", height = "180")
            ImageOperation.BATCH -> ImageDraft(width = "512", height = "512", mode = if (mode == "compress") "compress" else "resize", amount = 0.35f,
                region = listOf("0", "0", "1", "1"))
            else -> ImageDraft()
        }
        val Saver = listSaver<ImageDraft, String>(
            save = { listOf(it.width, it.height, it.degrees.toString(), it.axis, it.format, it.quality.toString()) + it.region +
                listOf(it.mode, it.value, it.color, it.amount.toString(), it.points, it.columns) },
            restore = {
                val base = ImageDraft(it[0], it[1], it[2].toInt(), it[3], it.subList(6, 10), it[4], it[5].toInt())
                if (it.size == 10) base else base.copy(mode = it[10], value = it[11], color = it[12],
                    amount = it[13].toFloat(), points = it[14], columns = it[15])
            },
        )
    }
}

@Composable
internal fun ImageSettings(operation: ImageOperation, draft: ImageDraft, change: (ImageDraft) -> Unit, enabled: Boolean,
    sourceFormat: String?, showBatchActions: Boolean = true, aspectLock: @Composable () -> Unit) {
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        val batch = operation == ImageOperation.BATCH
        val grid = operation == ImageOperation.COLLAGE || operation == ImageOperation.CONTACT_SHEET
        if (operation == ImageOperation.UPSCALE) {
            val scale = draft.amount.toInt()
            ChoiceChips("Enlargement", scale.toString(), listOf("2" to "2×", "3" to "3×", "4" to "4×"), enabled) {
                change(draft.copy(amount = it.toFloat()))
            }
            ChoiceChips("Interpolation", draft.mode, listOf("smooth" to "Smooth photo", "pixel" to "Pixel art"), enabled) {
                change(draft.copy(mode = it))
            }
            Supporting(if (draft.mode == "smooth") "Blend neighboring pixels to soften steps along edges."
                else "Repeat each source pixel as a sharp square of the same color.")
            val width = draft.width.toIntOrNull()
            val height = draft.height.toIntOrNull()
            if (width != null && height != null) Supporting("Output · ${width.toLong() * scale} × ${height.toLong() * scale} px · PNG")
        }
        if (batch && showBatchActions) ChoiceChips("Batch action", draft.mode, listOf("resize" to "Resize", "rotate" to "Rotate", "convert" to "Convert", "watermark" to "Watermark"), enabled) {
            change(draft.copy(mode = it))
        }
        if (grid || operation == ImageOperation.RESIZE || (batch && draft.mode == "resize")) {
                SectionTitle(if (grid) "Tile dimensions" else "Output dimensions")
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    NumberField("Width (px)", draft.width, enabled, Modifier.weight(1f)) { change(draft.copy(width = it)) }
                    NumberField("Height (px)", draft.height, enabled, Modifier.weight(1f)) { change(draft.copy(height = it)) }
                }
                if (grid) {
                    NumberField("Columns", draft.columns, enabled) { change(draft.copy(columns = it)) }
                    Supporting("The first image sets the initial tile size. Choose 1–8 columns and 32–1,024 pixels per tile side.")
                } else {
                    aspectLock()
                    if (batch) Supporting("The first image sets the aspect ratio. All images use the displayed output dimensions.")
                }
        }
        if (operation == ImageOperation.ROTATE || (batch && draft.mode == "rotate")) ChoiceChips("Clockwise rotation", draft.degrees.toString(),
                listOf("90" to "90°", "180" to "180°", "270" to "270°"), enabled) { change(draft.copy(degrees = it.toInt())) }
        if (operation == ImageOperation.FLIP) ChoiceChips("Flip direction", draft.axis,
                listOf("horizontal" to "Left to right", "vertical" to "Top to bottom"), enabled) { change(draft.copy(axis = it)) }
        if (operation in boxTools || batch && draft.mode == "watermark") {
            RegionFields(draft.region, enabled) { change(draft.copy(region = it)) }
        }
        val converting = operation == ImageOperation.CONVERT || (batch && draft.mode == "convert")
        if (converting) {
            val availableFormats = if (Build.VERSION.SDK_INT >= 29) formats else formats.filter { it.first != "heic" }
            ChoiceChips("Output format", draft.format, availableFormats, enabled) {
                change(draft.copy(format = it))
            }
            if (draft.format == "heic" || Build.VERSION.SDK_INT < 29) Supporting("HEIC export requires Android 10 or later and a compatible device encoder.")
        }
        if (batch && draft.mode == "compress" || converting && draft.format in setOf("jpeg", "webp", "heic")) {
            Text("Encoding quality · ${draft.quality}", style = MaterialTheme.typography.titleMedium)
            Slider(
                value = draft.quality.toFloat(), onValueChange = { change(draft.copy(quality = it.roundToInt())) },
                enabled = enabled, valueRange = 1f..100f, steps = 98,
                modifier = Modifier.fillMaxWidth().semantics { contentDescription = "Encoding quality" },
            )
        }
        if (operation == ImageOperation.EXIF_EDIT) {
            if (!sourceFormat.isNullOrEmpty()) Supporting("Output format · ${sourceFormat.uppercase(Locale.ROOT)}")
            OutlinedTextField(draft.value, { change(draft.copy(value = it.take(16_385))) }, Modifier.fillMaxWidth(),
                label = { Text("EXIF assignments") }, placeholder = { Text("Artist=Alex\nCopyright=Studio") },
                supportingText = { Text("One Tag=value per line. Use Artist, Copyright, ImageDescription, Make, Model or DateTimeOriginal. An empty value clears a tag. Dates use YYYY:MM:DD HH:MM:SS.") },
                minLines = 3, maxLines = 8, enabled = enabled)
        }
        if (operation == ImageOperation.MASK) ChoiceChips("Lasso action", draft.mode, listOf("keep" to "Keep inside", "remove" to "Remove inside"), enabled) {
            change(draft.copy(mode = it))
        }
        if (operation == ImageOperation.ADJUST) {
            ChoiceChips("Adjustment", draft.mode, adjustments.map { it.id to it.title }, enabled) { id ->
                change(draft.copy(mode = id, amount = adjustments.first { it.id == id }.initial))
            }
            val setting = adjustments.firstOrNull { it.id == draft.mode } ?: adjustments.first()
            AmountControl(setting.title, draft.amount, setting.range, enabled, setting.id == "blur") { change(draft.copy(amount = it)) }
        }
        val lettering = operation == ImageOperation.TEXT_OVERLAY || operation == ImageOperation.WATERMARK || (batch && draft.mode == "watermark")
        if (lettering) OutlinedTextField(draft.value, { change(draft.copy(value = it.take(257))) }, Modifier.fillMaxWidth(),
            label = { Text("Overlay text") }, supportingText = { Text("One line, up to 256 characters.") }, singleLine = true, enabled = enabled)
        if (lettering || grid || operation == ImageOperation.DRAW || operation == ImageOperation.CHROMA_KEY) {
            OutlinedTextField(draft.color, { change(draft.copy(color = it.take(8))) }, Modifier.fillMaxWidth(), enabled = enabled,
                label = { Text(if (grid) "Background color" else if (operation == ImageOperation.CHROMA_KEY) "Color to remove" else "Ink color") },
                supportingText = { Text("Enter a six-digit hex color, such as #FFFFFF.") }, singleLine = true)
        }
        if (operation == ImageOperation.CHROMA_KEY) AmountControl("Color tolerance", draft.amount, 0f..1f, enabled) { change(draft.copy(amount = it)) }
        if (operation == ImageOperation.DRAW) AmountControl("Stroke width (px)", draft.amount, 1f..128f, enabled, true) { change(draft.copy(amount = it)) }
        if (operation == ImageOperation.WATERMARK || (batch && draft.mode == "watermark")) AmountControl("Opacity", draft.amount, 0f..1f, enabled) { change(draft.copy(amount = it)) }
    }
}

internal val boxTools = setOf(ImageOperation.CROP, ImageOperation.TEXT_OVERLAY, ImageOperation.WATERMARK)
private val formats = listOf("png" to "PNG", "jpeg" to "JPEG", "webp" to "WebP", "gif" to "GIF", "bmp" to "BMP", "tiff" to "TIFF", "heic" to "HEIC")
private data class Adjustment(val id: String, val title: String, val range: ClosedFloatingPointRange<Float>, val initial: Float)
private val adjustments = listOf(
    Adjustment("brightness", "Brightness", -1f..1f, 0f), Adjustment("contrast", "Contrast", 0f..2f, 1f),
    Adjustment("saturation", "Saturation", 0f..2f, 1f), Adjustment("exposure", "Exposure (EV)", -2f..2f, 0f),
    Adjustment("sharpen", "Sharpen", 0f..2f, 1f), Adjustment("blur", "Blur radius (px)", 1f..32f, 3f),
)

@Composable
private fun AmountControl(label: String, amount: Float, range: ClosedFloatingPointRange<Float>, enabled: Boolean,
                          whole: Boolean = false, change: (Float) -> Unit) {
    Text("$label · ${if (whole) amount.roundToInt().toString() else String.format(Locale.ROOT, "%.2f", amount)}")
    Slider(value = amount.coerceIn(range), onValueChange = { change(if (whole) it.roundToInt().toFloat() else (it * 100f).roundToInt() / 100f) },
        valueRange = range, enabled = enabled, modifier = Modifier.fillMaxWidth().semantics { contentDescription = label })
}
