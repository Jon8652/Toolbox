package dev.toolbox.core.processing

import java.io.File

enum class ImageOperation(val kind: String, val title: String, val fileName: String) {
    RESIZE("image_resize", "Resize image", "resized.png"),
    UPSCALE("image_upscale", "Upscale image", "upscaled.png"),
    ROTATE("image_rotate", "Rotate image", "rotated.png"),
    FLIP("image_flip", "Flip image", "flipped.png"),
    CROP("image_crop", "Crop image", "cropped.png"),
    CONVERT("image_convert", "Convert image format", "converted.png"),
    ADJUST("image_adjust", "Adjust image", "adjusted.png"),
    MASK("image_mask", "Lasso mask", "masked.png"),
    CHROMA_KEY("image_chroma_key", "Chroma key", "keyed.png"),
    DRAW("image_draw", "Draw on image", "drawing.png"),
    TEXT_OVERLAY("image_text_overlay", "Add text to image", "captioned.png"),
    WATERMARK("image_watermark", "Watermark image", "watermarked.png"),
    PERSPECTIVE("image_perspective", "Correct perspective", "corrected.png"),
    SCAN("image_scan", "Scan a document", "scanned.png"),
    COLOR_PICKER("image_color_picker", "Pick a color", "color.txt"),
    HISTOGRAM("image_histogram", "Image histogram", "histogram.txt"),
    INFO("image_info", "Image information", "image-info.txt"),
    EXIF_VIEW("image_exif_view", "View EXIF", "exif.txt"),
    EXIF_EDIT("image_exif_edit", "Edit EXIF", "metadata.png"),
    EXIF_STRIP("image_exif_strip", "Strip EXIF", "stripped.png"),
    COLLAGE("image_collage", "Make a collage", "collage.png"),
    CONTACT_SHEET("image_contact_sheet", "Make a contact sheet", "contact-sheet.png"),
    BATCH("image_batch", "Batch process images", "batch-images.zip");

    val mime: String
        get() =
            when (this) {
                COLOR_PICKER,
                HISTOGRAM,
                INFO,
                EXIF_VIEW -> "text/plain"
                BATCH -> "application/zip"
                else -> "image/png"
            }

    val minInputs: Int
        get() = if (this == COLLAGE || this == CONTACT_SHEET) 2 else 1

    val maxInputs: Int
        get() = if (this == COLLAGE || this == CONTACT_SHEET || this == BATCH) 16 else 1

    companion object {
        fun fromKind(kind: String): ImageOperation? = entries.find { it.kind == kind }
    }
}

data class ImageOptions(
    val operation: ImageOperation,
    val width: Int = 0,
    val height: Int = 0,
    val degrees: Int = 90,
    val axis: String = "horizontal",
    val region: List<Float> = listOf(0f, 0f, 1f, 1f),
    val format: String = "png",
    val quality: Int = 85,
    val mode: String = "",
    val value: String = "",
    val color: String = "#000000",
    val amount: Float = 1f,
    val points: String = "",
    val columns: Int = 2,
    val placements: List<CollagePlacement> = emptyList(),
) {
    fun validate() {
        require(placements.isEmpty() || operation == ImageOperation.COLLAGE && placements.size <= operation.maxInputs) {
            "Choose framing for up to 16 collage photos."
        }
        require(
            mode.length <= 32 &&
                value.length <= 8192 &&
                points.length <= 65_536 &&
                amount.isFinite()
        ) {
            "Invalid or oversized image settings."
        }
        when (operation) {
            ImageOperation.UPSCALE -> {
                require(amount in listOf(2f, 3f, 4f)) { "Choose a 2×, 3× or 4× enlargement." }
                require(mode == "smooth" || mode == "pixel") { "Choose smooth or pixel art interpolation." }
            }
            ImageOperation.RESIZE ->
                require(
                    width in 1..8192 && height in 1..8192 && width.toLong() * height <= 8_000_000
                ) {
                    "Choose dimensions up to 8,192 pixels per side and 8 megapixels."
                }
            ImageOperation.ROTATE ->
                require(degrees in setOf(90, 180, 270)) { "Choose a clockwise quarter turn." }
            ImageOperation.FLIP ->
                require(axis == "horizontal" || axis == "vertical") { "Choose a flip direction." }
            ImageOperation.CROP -> validateRegion(region)
            ImageOperation.CONVERT ->
                require(format in imageFormats && quality in 1..100) {
                    "Choose a supported image format and a quality from 1 to 100."
                }
            ImageOperation.EXIF_EDIT ->
                require(format in setOf("jpeg", "png", "webp") && value.isNotBlank()) {
                    "Enter the EXIF assignments for a JPEG, PNG or WebP."
                }
            ImageOperation.ADJUST -> {
                val range =
                    when (mode) {
                        "brightness" -> -1f..1f
                        "contrast",
                        "saturation",
                        "sharpen" -> 0f..2f
                        "exposure" -> -2f..2f
                        "blur" -> 1f..32f
                        else -> throw IllegalArgumentException("Choose an adjustment.")
                    }
                require(amount in range) {
                    "Choose a value between ${range.start} and ${range.endInclusive}."
                }
            }
            ImageOperation.MASK ->
                require(mode in setOf("keep", "remove") && points.isNotBlank()) {
                    "Draw a lasso with at least three points."
                }
            ImageOperation.CHROMA_KEY ->
                require(hexColor.matches(color) && amount in 0f..1f) {
                    "Choose a key color and tolerance between 0 and 1."
                }
            ImageOperation.DRAW ->
                require(hexColor.matches(color) && points.isNotBlank() && amount in 1f..128f) {
                    "Draw at least one stroke and choose a width from 1 to 128 pixels."
                }
            ImageOperation.TEXT_OVERLAY,
            ImageOperation.WATERMARK -> {
                validateRegion(region)
                require(
                    hexColor.matches(color) &&
                        value.isNotBlank() &&
                        !value.contains('\n') &&
                        !value.contains('\r')
                ) {
                    "Enter one line of text and a six-digit color."
                }
                if (operation == ImageOperation.WATERMARK)
                    require(amount in 0f..1f) { "Choose opacity between 0 and 1." }
            }
            ImageOperation.PERSPECTIVE,
            ImageOperation.SCAN,
            ImageOperation.COLOR_PICKER ->
                require(points.isNotBlank()) { "Select the required points on the image." }
            ImageOperation.COLLAGE,
            ImageOperation.CONTACT_SHEET ->
                require(
                    width in 32..1024 &&
                        height in 32..1024 &&
                        columns in 1..8 &&
                        hexColor.matches(color)
                ) {
                    "Use 1–8 columns, 32–1,024 pixel tile dimensions and a six-digit background color."
                }
            ImageOperation.BATCH -> batchOptions().validate()
            ImageOperation.INFO,
            ImageOperation.HISTOGRAM,
            ImageOperation.EXIF_VIEW,
            ImageOperation.EXIF_STRIP -> Unit
        }
    }

    fun validateInputCount(count: Int) {
        require(count in operation.minInputs..operation.maxInputs) {
            "Choose ${operation.minInputs}–${operation.maxInputs} input images."
        }
        require(placements.isEmpty() || placements.size == count) { "Collage framing must match the ordered photos." }
    }

    fun batchOptions() =
        copy(
            operation =
                when (mode) {
                    "resize" -> ImageOperation.RESIZE
                    "rotate" -> ImageOperation.ROTATE
                    "convert", "compress" -> ImageOperation.CONVERT
                    "watermark" -> ImageOperation.WATERMARK
                    else -> throw IllegalArgumentException("Choose a batch operation.")
                },
            format = if (mode == "compress") "jpeg" else format,
        )

    fun outputMime() =
        if (operation == ImageOperation.CONVERT || operation == ImageOperation.EXIF_EDIT)
            "image/$format"
        else operation.mime

    fun outputName() =
        if (operation == ImageOperation.CONVERT || operation == ImageOperation.EXIF_EDIT)
            operation.fileName.substringBeforeLast('.') +
                "." +
                (if (format == "jpeg") "jpg" else format)
        else operation.fileName
}

val imageFormats = listOf("png", "jpeg", "webp", "heic", "bmp", "tiff", "gif")
private val hexColor = Regex("#[0-9A-Fa-f]{6}")

fun interface ImageProcessor {
    suspend fun process(
        options: ImageOptions,
        input: File,
        output: File,
        progress: suspend (Int) -> Unit,
    )

    suspend fun processInputs(
        options: ImageOptions,
        inputs: List<File>,
        output: File,
        progress: suspend (Int) -> Unit,
    ) {
        process(options, inputs.single(), output, progress)
    }
}
