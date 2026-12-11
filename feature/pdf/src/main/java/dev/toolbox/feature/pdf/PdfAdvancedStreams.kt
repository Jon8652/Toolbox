package dev.toolbox.feature.pdf

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import com.tom_roush.pdfbox.cos.COSArray
import com.tom_roush.pdfbox.cos.COSDictionary
import com.tom_roush.pdfbox.cos.COSName
import com.tom_roush.pdfbox.cos.COSStream
import com.tom_roush.pdfbox.pdmodel.PDDocument
import com.tom_roush.pdfbox.pdmodel.PDResources
import com.tom_roush.pdfbox.pdmodel.graphics.form.PDFormXObject
import com.tom_roush.pdfbox.pdmodel.graphics.image.PDImageXObject
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import java.io.File
import java.io.IOException
import java.util.Collections
import java.util.IdentityHashMap
import java.util.zip.DeflaterOutputStream
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

internal suspend fun compressPageContent(
    document: PDDocument, source: File, output: File, progress: suspend (Int) -> Unit,
) {
    val task = currentCoroutineContext()
    val visited = Collections.newSetFromMap(IdentityHashMap<COSStream, Boolean>())
    val encoded = File.createTempFile("page-flate-", ".tmp", output.parentFile)
    var changed = false
    var references = 0
    try {
        for ((index, page) in document.pages.withIndex()) {
            task.ensureActive()
            val raw = page.cosObject.getDictionaryObject(COSName.CONTENTS)
            references += if (raw is COSArray) raw.size() else 1
            require(references <= 32_000) { "The PDF contains more than 32,000 page content references." }
            val contents = page.contentStreams
            while (contents.hasNext()) {
                task.ensureActive()
                val stream = contents.next().cosObject
                if (!visited.add(stream) || stream.filters != null || stream.length <= 32L ||
                    stream.containsKey(COSName.F) || stream.containsKey(COSName.DECODE_PARMS)
                ) continue
                // Stage encoded bytes before replacing a stream; readers and writers cannot open it concurrently.
                stream.createRawInputStream().use { original ->
                    DeflaterOutputStream(encoded.outputStream().buffered()).use { target ->
                        copyPdfBytes(original, target, task)
                    }
                }
                if (encoded.length() + 32 < stream.length) {
                    stream.createRawOutputStream().use { target ->
                        encoded.inputStream().use { copyPdfBytes(it, target, task) }
                    }
                    stream.setItem(COSName.FILTER, COSName.FLATE_DECODE)
                    changed = true
                }
            }
            progress(85 * (index + 1) / document.numberOfPages)
        }
        if (changed) document.saveWithCancellation(output)
        if (!changed || output.length() >= source.length()) {
            source.inputStream().use { original ->
                output.outputStream().buffered().use { copyPdfBytes(original, it, task) }
            }
        }
    } finally {
        encoded.delete()
    }
}

internal suspend fun extractImageObjects(document: PDDocument, output: File, progress: suspend (Int) -> Unit) {
    val task = currentCoroutineContext()
    val visited = Collections.newSetFromMap(IdentityHashMap<COSDictionary, Boolean>())
    var imageCount = 0
    var decodedPixels = 0L
    var references = 0
    document.resourceCache = null
    ZipOutputStream(output.outputStream().buffered()).use { zip ->
        zip.setLevel(0) // PNG has its own compression.
        fun walk(resources: PDResources?, depth: Int) {
            task.ensureActive()
            if (resources == null || !visited.add(resources.cosObject)) return
            require(depth <= 32) { "Image resources are nested more than 32 levels deep." }
            val xObjects = resources.cosObject.getDictionaryObject(COSName.XOBJECT) as? COSDictionary
            references += xObjects?.size() ?: 0
            require(references <= 32_000) { "The PDF contains more than 32,000 image resource references." }
            for (name in resources.xObjectNames) {
                task.ensureActive()
                val obj = resources.getXObject(name) ?: continue
                if (!visited.add(obj.cosObject)) continue
                require(visited.size <= 32_000) { "This PDF contains too many image resources." }
                when (obj) {
                    is PDFormXObject -> walk(obj.resources, depth + 1)
                    is PDImageXObject -> {
                        require(++imageCount <= 512 && !obj.isStencil) { "Export supports up to 512 image objects and excludes stencil images." }
                        var width = obj.width
                        var height = obj.height
                        for (image in listOfNotNull(obj, obj.softMask, obj.mask)) {
                            validateBitmapSize(image)
                            width = maxOf(width, image.width)
                            height = maxOf(height, image.height)
                        }
                        val pixels = width.toLong() * height
                        decodedPixels += pixels
                        require(pixels <= IMAGE_PIXELS && decodedPixels <= 48_000_000L) {
                            "Images exceed the 4-megapixel per-image or 48-megapixel export limit."
                        }
                        val bitmap = obj.image ?: throw IOException("The embedded image could not be decoded.")
                        try {
                            zip.putNextEntry(ZipEntry("image-${imageCount.toString().padStart(4, '0')}.png"))
                            if (!bitmap.compress(Bitmap.CompressFormat.PNG, 100, zip)) throw IOException("PNG encoding failed.")
                            zip.closeEntry()
                        } finally {
                            bitmap.recycle()
                        }
                    }
                }
            }
        }
        for ((index, page) in document.pages.withIndex()) {
            walk(page.resources, 0)
            progress(100 * (index + 1) / document.numberOfPages)
        }
        require(imageCount > 0) { "This PDF has no exportable image objects." }
    }
}

private const val IMAGE_PIXELS = 4_000_000L

private fun validateBitmapSize(image: PDImageXObject) {
    require(image.width > 0 && image.height > 0 && image.width.toLong() * image.height <= IMAGE_PIXELS) {
        "An embedded image or its mask exceeds the 4-megapixel limit."
    }
    val filters = when (val filter = image.cosObject.filters) {
        is COSName -> listOf(filter.name)
        is COSArray -> (0 until filter.size()).map { (filter.getObject(it) as? COSName)?.name }
        else -> emptyList()
    }
    require(filters.none { it == "JPXDecode" || it == "JBIG2Decode" }) { "JPEG 2000 and JBIG2 cannot be exported." }
    if (filters.any { it == "DCTDecode" || it == "DCT" }) {
        // JPEG dimensions inside the encoded file can differ from the PDF dictionary.
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        image.createInputStream(listOf("DCTDecode", "DCT")).use { BitmapFactory.decodeStream(it, null, bounds) }
        require(bounds.outWidth == image.width && bounds.outHeight == image.height) { "Invalid embedded JPEG dimensions." }
    }
}
