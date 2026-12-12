package dev.toolbox.feature.image

import dev.toolbox.core.catalog.ToolEntry
import dev.toolbox.core.catalog.ToolGroup
import dev.toolbox.core.catalog.ToolStatus
import dev.toolbox.core.processing.ImageOperation

val ImageOperation.description: String
    get() = when (this) {
        ImageOperation.RESIZE -> "Resample an image to an exact width and height."
        ImageOperation.UPSCALE -> "Enlarge a still image with smooth interpolation or sharp pixel-art edges."
        ImageOperation.ROTATE -> "Rotate a photo clockwise in quarter turns."
        ImageOperation.FLIP -> "Mirror an image horizontally or vertically."
        ImageOperation.CROP -> "Keep a rectangular region of the oriented image."
        ImageOperation.CONVERT -> "Convert a supported still image to JPEG, PNG, WebP, GIF, BMP, TIFF or HEIC."
        ImageOperation.ADJUST -> "Adjust brightness, contrast, saturation, exposure, sharpness or blur."
        ImageOperation.MASK -> "Draw a lasso and keep or remove the enclosed pixels."
        ImageOperation.CHROMA_KEY -> "Make a selected background color transparent using a color tolerance."
        ImageOperation.DRAW -> "Draw freehand strokes with a custom color and width."
        ImageOperation.TEXT_OVERLAY -> "Place a line of text inside a rectangle on the image."
        ImageOperation.WATERMARK -> "Add a text watermark with adjustable color and opacity."
        ImageOperation.PERSPECTIVE -> "Mark four corners and transform the quadrilateral into a rectangle."
        ImageOperation.SCAN -> "Mark the four document corners to straighten and export a grayscale scan."
        ImageOperation.COLOR_PICKER -> "Tap an image and export the sampled pixel color."
        ImageOperation.HISTOGRAM -> "Export channel histograms and pixel counts in a text report."
        ImageOperation.INFO -> "Inspect the image dimensions and file characteristics in a text report."
        ImageOperation.EXIF_VIEW -> "Export a report of available EXIF metadata."
        ImageOperation.EXIF_EDIT -> "Update supported EXIF tags in a new JPEG, PNG or WebP file."
        ImageOperation.EXIF_STRIP -> "Export an oriented PNG with source metadata removed."
        ImageOperation.COLLAGE -> "Arrange photos in a grid and adjust each photo’s framing."
        ImageOperation.CONTACT_SHEET -> "Arrange images into a numbered contact sheet."
        ImageOperation.BATCH -> "Resize, rotate, convert or watermark a set of images and save a ZIP."
    }

val imageTools = ToolGroup(
    id = "image",
    title = "Image",
    tools = listOf(
        ToolEntry(
            "Compress an image", ToolStatus.AVAILABLE,
            "Export one JPEG or PNG as a JPEG with adjustable quality.",
            kind = "image",
        ),
    ) + ImageOperation.entries.map { operation ->
        ToolEntry(operation.title, ToolStatus.AVAILABLE, operation.description, kind = operation.kind)
    },
)
