package dev.toolbox.feature.image

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.ColorSpace
import android.graphics.ImageDecoder
import android.graphics.Matrix
import android.media.MediaMetadataRetriever
import android.net.Uri
import android.os.Build
import androidx.annotation.RequiresApi
import androidx.annotation.DoNotInline
import androidx.exifinterface.media.ExifInterface
import androidx.heifwriter.HeifWriter
import dev.toolbox.core.processing.ProcessingLimits
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import java.io.File
import java.io.IOException

internal suspend fun decodeEditableImage(input: File): Bitmap = decodeStill(input, false)

/** Caller owns the display-oriented bitmap for one PDF page. */
suspend fun decodePrintImage(input: File, maxEdge: Int): Bitmap {
    require(maxEdge in 1..2048)
    return decodeStill(input, true, maxEdge)
}

data class ToolImagePreview(val bitmap: Bitmap, val sourceWidth: Int, val sourceHeight: Int)

internal suspend fun decodeStill(input: File, allowSampling: Boolean, maxEdge: Int = 8192): Bitmap =
    decodeOriented(input, allowSampling, maxEdge).bitmap

internal suspend fun decodeUpscaleSource(input: File, factor: Int): Bitmap =
    decodeOriented(input, false, 32_768, factor).bitmap

private suspend fun decodeOriented(input: File, allowSampling: Boolean, maxEdge: Int, upscaleFactor: Int? = null): ToolImagePreview {
    require(input.isFile && input.length() in 1..ProcessingLimits.IMAGE_BYTES) { "Choose a nonempty image smaller than 2 GiB." }
    val job = currentCoroutineContext()
    job.ensureActive()
    val format = stillFormat(input)
    var sourceWidth = 0
    var sourceHeight = 0
    fun sample(width: Int, height: Int): Int {
        sourceWidth = width
        sourceHeight = height
        if (upscaleFactor != null) {
            upscaledImageDimensions(width, height, upscaleFactor)
            return 1
        }
        var factor = imageSampleSize(width, height, Runtime.getRuntime().maxMemory())
        require(allowSampling || factor == 1) { "The image exceeds this device’s editing budget. Resize it first." }
        while ((maxOf(width, height).toLong() + factor - 1) / factor > maxEdge) factor *= 2
        return factor
    }
    val (image, orientation) = when (format) {
        "tiff" -> readTiff(input, ::sample)
        "heic" -> {
            require(Build.VERSION.SDK_INT >= 28) { "HEIC decoding needs Android 9 or later." }
            decodeHeic(input, ::sample) to 1
        }
        else -> {
            val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            BitmapFactory.decodeFile(input.path, bounds)
            val opts = BitmapFactory.Options().apply {
                inSampleSize = sample(bounds.outWidth, bounds.outHeight)
                inPreferredConfig = Bitmap.Config.ARGB_8888
                inPreferredColorSpace = ColorSpace.get(ColorSpace.Named.SRGB)
                inScaled = false
            }
            val rotation = if (format in setOf("jpeg", "png", "webp"))
                ExifInterface(input).getAttributeInt(ExifInterface.TAG_ORIENTATION, 1) else 1
            (BitmapFactory.decodeFile(input.path, opts) ?: throw IOException("The image could not be decoded.")) to rotation
        }
    }
    try {
        job.ensureActive()
        val matrix = Matrix().apply {
            when (orientation) {
                2 -> setScale(-1f, 1f)
                3 -> setRotate(180f)
                4 -> setScale(1f, -1f)
                5 -> { setScale(-1f, 1f); postRotate(270f) }
                6 -> setRotate(90f)
                7 -> { setScale(-1f, 1f); postRotate(90f) }
                8 -> setRotate(270f)
            }
        }
        val bitmap = if (matrix.isIdentity) image else
            Bitmap.createBitmap(image, 0, 0, image.width, image.height, matrix, false).also { if (it !== image) image.recycle() }
        return if (orientation in 5..8) ToolImagePreview(bitmap, sourceHeight, sourceWidth)
        else ToolImagePreview(bitmap, sourceWidth, sourceHeight)
    } catch (e: Throwable) {
        image.recycle()
        throw e
    }
}

/** Providers may return pipes or descriptors that Android's decoder cannot reopen by path. */
suspend fun decodeToolPreview(context: Context, uri: Uri, maxEdge: Int = 900): Bitmap =
    decodeToolPreviewWithSize(context, uri, maxEdge).bitmap

suspend fun decodeToolPreviewWithSize(context: Context, uri: Uri, maxEdge: Int): ToolImagePreview = withContext(Dispatchers.IO) {
    require(maxEdge in 1..900)
    val job = currentCoroutineContext()
    job.ensureActive()
    val temp = File.createTempFile("toolbox-preview-", ".tmp", context.cacheDir)
    try {
        requireNotNull(context.contentResolver.openInputStream(uri)) { "The preview source is unavailable." }.use { source ->
            temp.outputStream().buffered().use { out ->
                val buffer = ByteArray(64 * 1024)
                var size = 0L
                while (true) {
                    job.ensureActive()
                    val n = source.read(buffer)
                    if (n < 0) break
                    size += n
                    require(size <= ProcessingLimits.IMAGE_BYTES) { "Preview input must be smaller than 2 GiB." }
                    out.write(buffer, 0, n)
                }
            }
        }
        decodeOriented(temp, true, maxEdge)
    } finally { temp.delete() }
}

@RequiresApi(28)
private fun decodeHeic(input: File, sample: (Int, Int) -> Int): Bitmap {
    val meta = MediaMetadataRetriever()
    try {
        input.inputStream().use { meta.setDataSource(it.fd) }
        require(meta.extractMetadata(MediaMetadataRetriever.METADATA_KEY_IMAGE_COUNT)?.toIntOrNull() == 1 &&
            meta.extractMetadata(MediaMetadataRetriever.METADATA_KEY_HAS_VIDEO) != "yes") { "Choose a single still HEIC image." }
    } finally { meta.release() }
    return ImageDecoder.decodeBitmap(ImageDecoder.createSource(input)) { decoder, info, _ ->
        require(!info.isAnimated) { "Animated HEIC is unsupported." }
        decoder.allocator = ImageDecoder.ALLOCATOR_SOFTWARE
        decoder.setTargetColorSpace(ColorSpace.get(ColorSpace.Named.SRGB))
        decoder.setTargetSampleSize(sample(info.size.width, info.size.height))
    }
}

internal suspend fun writeStill(image: Bitmap, format: String, quality: Int, output: File) {
    currentCoroutineContext().ensureActive()
    if (format == "heic") {
        require(Build.VERSION.SDK_INT >= 29) { "HEIC encoding needs Android 10 or later and a compatible encoder." }
        Api29HeicEncoder.encode(image, quality, output)
        return
    }
    output.outputStream().buffered().use { stream ->
        when (format) {
            "gif" -> writeGif(image, stream)
            "bmp" -> writeBmp(image, stream)
            "tiff" -> writeTiff(image, stream)
            else -> {
                @Suppress("DEPRECATION")
                val type = when (format) {
                    "jpeg" -> Bitmap.CompressFormat.JPEG
                    "png" -> Bitmap.CompressFormat.PNG
                    "webp" -> if (Build.VERSION.SDK_INT >= 30) Bitmap.CompressFormat.WEBP_LOSSY else Bitmap.CompressFormat.WEBP
                    else -> throw IllegalArgumentException("Unsupported image encoder.")
                }
                if (!image.compress(type, quality, stream)) throw IOException("This device could not encode the image.")
            }
        }
    }
}

/** Keep the optional API-29 library outside classes loaded by Android 8 and 9. */
@RequiresApi(29)
private object Api29HeicEncoder {
    @DoNotInline
    suspend fun encode(bitmap: Bitmap, quality: Int, output: File) {
        try {
            HeifWriter.Builder(output.path, bitmap.width, bitmap.height, HeifWriter.INPUT_MODE_BITMAP)
                .setQuality(quality).setMaxImages(1).build().use { writer ->
                    writer.start()
                    currentCoroutineContext().ensureActive()
                    writer.addBitmap(bitmap)
                    writer.stop(10_000L)
                }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            throw IOException("HEIC encoding is unavailable for this image size on this device.", e)
        }
        require(output.length() > 0) { "The HEIC encoder produced an empty image." }
    }
}
