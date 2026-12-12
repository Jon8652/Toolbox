package dev.toolbox.feature.image

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.RectF
import dev.toolbox.core.processing.CollagePlacement
import dev.toolbox.core.processing.ImageOperation
import dev.toolbox.core.processing.ImageOptions
import dev.toolbox.core.processing.ProcessingLimits
import java.io.File
import java.io.IOException
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive

internal suspend fun processImageCollection(
    options: ImageOptions,
    inputs: List<File>,
    output: File,
    progress: suspend (Int) -> Unit,
) {
    options.validate()
    options.validateInputCount(inputs.size)
    val destination = output.canonicalFile
    var remaining = ProcessingLimits.IMAGE_BYTES
    for (file in inputs) {
        require(file.isFile && file.length() in 1..remaining && file.canonicalFile != destination) {
            "Choose separate source images totaling less than 2 GiB."
        }
        remaining -= file.length()
    }
    require(!output.exists() || output.isFile && output.length() == 0L) {
        "Choose a new output file."
    }
    var complete = false
    try {
        progress(0)
        if (options.operation == ImageOperation.BATCH)
            exportBatch(options, inputs, output, progress)
        else drawGrid(options, inputs, output, progress)
        currentCoroutineContext().ensureActive()
        progress(100)
        complete = true
    } finally {
        if (!complete) output.delete()
    }
}

private suspend fun drawGrid(
    options: ImageOptions,
    inputs: List<File>,
    output: File,
    progress: suspend (Int) -> Unit,
) {
    val contact = options.operation == ImageOperation.CONTACT_SHEET
    val cols = minOf(options.columns, inputs.size)
    val width = cols * options.width
    val height = ((inputs.size + cols - 1) / cols) * options.height
    val limit = gridPixelBudget(Runtime.getRuntime().maxMemory())
    require(width <= 8192 && height <= 8192 && width.toLong() * height <= limit) {
        "Use smaller tiles for this device."
    }
    val grid = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
    try {
        val canvas = Canvas(grid)
        canvas.drawColor(Color.parseColor(options.color))
        val paint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)
        val captionHeight = if (contact) (options.height / 5).coerceIn(16, 32) else 0
        for ((index, file) in inputs.withIndex()) {
            currentCoroutineContext().ensureActive()
            val x = (index % cols * options.width).toFloat()
            val y = (index / cols * options.height).toFloat()
            val h = options.height - captionHeight
            val src = decodeEditableImage(file)
            try {
                if (contact) {
                    val scale = minOf(options.width.toFloat() / src.width, h.toFloat() / src.height)
                    val w = src.width * scale
                    val imageHeight = src.height * scale
                    val left = x + (options.width - w) / 2
                    val top = y + (h - imageHeight) / 2
                    canvas.save()
                    canvas.clipRect(x, y, x + options.width, y + h)
                    canvas.drawBitmap(src, null, RectF(left, top, left + w, top + imageHeight), paint)
                    canvas.restore()
                } else {
                    val placement = options.placements.getOrNull(index) ?: CollagePlacement()
                    canvas.save()
                    canvas.translate(x, y)
                    canvas.drawCollagePhoto(src, src.width, src.height, options.width.toFloat(), h.toFloat(), placement, paint)
                    canvas.restore()
                }
            } finally {
                src.recycle()
            }
            if (contact) {
                paint.color = Color.rgb(30, 30, 30)
                canvas.drawRect(x, y + h, x + options.width, y + options.height, paint)
                paint.color = Color.WHITE
                paint.textSize = captionHeight * 0.66f
                canvas.drawText(
                    (index + 1).toString(),
                    x + 4f,
                    y + h + captionHeight * 0.75f,
                    paint,
                )
            }
            progress(85 * (index + 1) / inputs.size)
        }
        currentCoroutineContext().ensureActive()
        output.outputStream().buffered().use {
            if (!grid.compress(Bitmap.CompressFormat.PNG, 100, it))
                throw IOException("Could not encode the image grid.")
        }
    } finally {
        grid.recycle()
    }
}

/** Render an EXIF-oriented photo into a tile, using its full display dimensions even for a thumbnail. */
fun Canvas.drawCollagePhoto(
    photo: Bitmap, sourceWidth: Int, sourceHeight: Int, tileWidth: Float, tileHeight: Float,
    placement: CollagePlacement, paint: Paint,
) {
    val frame = placement.frame(sourceWidth, sourceHeight, tileWidth, tileHeight)
    val halfWidth = (if (placement.swapsAxes) frame.height else frame.width) / 2f
    val halfHeight = (if (placement.swapsAxes) frame.width else frame.height) / 2f
    val previous = save()
    try {
        clipRect(0f, 0f, tileWidth, tileHeight)
        translate(frame.left + frame.width / 2f, frame.top + frame.height / 2f)
        rotate(90f * placement.quarterTurns)
        drawBitmap(photo, null, RectF(-halfWidth, -halfHeight, halfWidth, halfHeight), paint)
    } finally {
        restoreToCount(previous)
    }
}

private suspend fun exportBatch(
    options: ImageOptions,
    inputs: List<File>,
    output: File,
    progress: suspend (Int) -> Unit,
) {
    val child = options.batchOptions()
    val engine = ImageCompressionEngine()
    val task = currentCoroutineContext()
    val buffer = ByteArray(64 * 1024)
    var remaining = ProcessingLimits.ARCHIVE_PAYLOAD_BYTES
    ZipOutputStream(output.outputStream().buffered()).use { zip ->
        zip.setLevel(0)
        for ((index, input) in inputs.withIndex()) {
            task.ensureActive()
            val temp = File.createTempFile("batch-", ".img", output.absoluteFile.parentFile)
            try {
                engine.process(child, input, temp) {
                    progress((index * 100 + it.coerceIn(0, 100) * 9 / 10) / inputs.size)
                }
                require(temp.length() in 1..remaining) {
                    "The batch reaches 4 GiB of image data."
                }
                remaining -= temp.length()
                zip.putNextEntry(
                    ZipEntry((index + 1).toString().padStart(3, '0') + "-" + child.outputName())
                )
                temp.inputStream().use { source ->
                    while (true) {
                        task.ensureActive()
                        val n = source.read(buffer)
                        if (n == -1) break
                        zip.write(buffer, 0, n)
                    }
                }
                zip.closeEntry()
                progress((index + 1) * 100 / inputs.size)
            } finally {
                temp.delete()
            }
        }
    }
}
