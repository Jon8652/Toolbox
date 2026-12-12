package dev.toolbox.feature.image

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.RectF
import dev.toolbox.core.processing.ImageOperation
import dev.toolbox.core.processing.ImageOptions
import dev.toolbox.core.processing.ImageProcessor
import dev.toolbox.core.processing.ProcessingEngine
import dev.toolbox.core.processing.ProcessingLimits
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import java.io.File
import java.io.IOException
import javax.inject.Inject
import kotlin.math.ceil
import kotlin.math.floor
import kotlin.math.roundToInt

class ImageCompressionEngine @Inject constructor() : ProcessingEngine, ImageProcessor {
    override suspend fun process(inputs: List<File>, output: File, quality: Int, onProgress: suspend (Int) -> Unit) {
        execute(ImageOptions(ImageOperation.CONVERT, format = "jpeg", quality = quality), inputs, output, true, onProgress)
    }

    override suspend fun process(options: ImageOptions, input: File, output: File, progress: suspend (Int) -> Unit) =
        processInputs(options, listOf(input), output, progress)

    override suspend fun processInputs(options: ImageOptions, inputs: List<File>, output: File, progress: suspend (Int) -> Unit) =
        execute(options, inputs, output, false, progress)

    private suspend fun execute(
        options: ImageOptions, inputs: List<File>, output: File, compressor: Boolean, progress: suspend (Int) -> Unit,
    ): Unit = withContext(Dispatchers.IO) {
        options.validate()
        val destination = output.canonicalFile
        require(inputs.isNotEmpty() && inputs.all { it.canonicalFile != destination }) { "Choose separate input and output documents." }
        require(inputs.all { it.isFile && it.length() in 1..ProcessingLimits.IMAGE_BYTES }) { "Choose nonempty images smaller than 2 GiB each." }
        require(!output.exists() || output.isFile && output.length() == 0L) { "The staged output must be empty." }
        var finished = false
        try {
            currentCoroutineContext().ensureActive()
            progress(0)
            if (options.operation in setOf(ImageOperation.COLLAGE, ImageOperation.CONTACT_SHEET, ImageOperation.BATCH)) {
                processImageCollection(options, inputs, output, progress)
            } else {
                val input = requireNotNull(inputs.singleOrNull()) { "Choose one image." }
                when (options.operation) {
                    ImageOperation.UPSCALE -> upscaleImage(input, output, options.amount.toInt(), options.mode == "smooth", progress)
                    ImageOperation.EXIF_VIEW, ImageOperation.EXIF_EDIT -> processExif(options, input, output, progress)
                    ImageOperation.RESIZE, ImageOperation.CONVERT, ImageOperation.ROTATE,
                    ImageOperation.CROP, ImageOperation.FLIP, ImageOperation.EXIF_STRIP -> {
                        if (compressor) require(stillFormat(input) in setOf("jpeg", "png")) { "Choose a JPEG or static PNG." }
                        val batchCompression = options.operation == ImageOperation.CONVERT && options.mode == "compress"
                        transform(options, input, output, compressor || batchCompression || options.operation == ImageOperation.RESIZE, progress)
                    }
                    else -> processImageEdit(options, input, output, progress)
                }
            }
            currentCoroutineContext().ensureActive()
            progress(100)
            finished = true
        } catch (e: OutOfMemoryError) {
            throw IOException("The device has too little memory for this image.", e)
        } finally {
            if (!finished) output.delete()
        }
    }

    private suspend fun transform(
        edit: ImageOptions, input: File, output: File, allowSampling: Boolean, progress: suspend (Int) -> Unit,
    ) {
        progress(10)
        val bitmap = decodeStill(input, allowSampling)
        var composed: Bitmap? = null
        try {
            progress(50)
            val matrix = Matrix()
            var width = bitmap.width
            var height = bitmap.height
            when (edit.operation) {
                ImageOperation.RESIZE -> {
                    matrix.setScale(edit.width.toFloat() / width, edit.height.toFloat() / height)
                    width = edit.width
                    height = edit.height
                }
                ImageOperation.CROP -> {
                    val left = floor(edit.region[0].toDouble() * width).toInt()
                    val top = floor(edit.region[1].toDouble() * height).toInt()
                    width = ceil(edit.region[2].toDouble() * width).toInt() - left
                    height = ceil(edit.region[3].toDouble() * height).toInt() - top
                    matrix.setTranslate(-left.toFloat(), -top.toFloat())
                }
                ImageOperation.ROTATE -> {
                    matrix.setRotate(edit.degrees.toFloat())
                    val rect = RectF(0f, 0f, width.toFloat(), height.toFloat())
                    matrix.mapRect(rect)
                    matrix.postTranslate(-rect.left, -rect.top)
                    width = rect.width().roundToInt()
                    height = rect.height().roundToInt()
                }
                ImageOperation.FLIP -> {
                    if (edit.axis == "horizontal") matrix.setScale(-1f, 1f, width / 2f, height / 2f)
                    else matrix.setScale(1f, -1f, width / 2f, height / 2f)
                }
                else -> Unit
            }
            require(imageSampleSize(width, height, Runtime.getRuntime().maxMemory()) == 1) { "Output exceeds the device's memory budget." }
            val format = if (edit.operation == ImageOperation.CONVERT) edit.format else "png"
            val matte = format in setOf("jpeg", "bmp", "heic") && bitmap.hasAlpha()
            val pixels = if (!matrix.isIdentity || width != bitmap.width || height != bitmap.height || matte) {
                Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888).also { target ->
                    composed = target
                    Canvas(target).apply {
                        if (matte) drawColor(Color.WHITE)
                        drawBitmap(bitmap, matrix, Paint(Paint.FILTER_BITMAP_FLAG))
                    }
                }
            } else bitmap
            progress(70)
            writeStill(pixels, format, edit.quality, output)
        } finally {
            composed?.recycle()
            bitmap.recycle()
        }
    }
}
