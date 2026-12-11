package dev.toolbox.feature.image

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Color
import androidx.exifinterface.media.ExifInterface
import androidx.test.platform.app.InstrumentationRegistry
import dev.toolbox.core.processing.ImageOperation
import dev.toolbox.core.processing.ImageOptions
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

class ImageTransformTest {
    @get:Rule val folder = TemporaryFolder(InstrumentationRegistry.getInstrumentation().targetContext.cacheDir)
    private val engine = ImageCompressionEngine()
    private fun fixture(jpeg: Boolean = false): File {
        val file = folder.newFile()
        val bitmap = Bitmap.createBitmap(32, 16, Bitmap.Config.ARGB_8888)
        try {
            for (y in 0 until 16) for (x in 0 until 32) {
                bitmap.setPixel(x, y, when {
                    x < 16 && y < 8 -> Color.RED
                    x >= 16 && y < 8 -> Color.GREEN
                    x < 16 -> Color.BLUE
                    else -> Color.TRANSPARENT
                })
            }
            file.outputStream().use { assertTrue(bitmap.compress(if (jpeg) Bitmap.CompressFormat.JPEG else Bitmap.CompressFormat.PNG, 100, it)) }
        } finally { bitmap.recycle() }
        return file
    }

    private fun result(edit: ImageOptions, verify: (Bitmap) -> Unit) = runBlocking {
        val file = folder.newFile()
        engine.process(edit, fixture(), file) {}
        val header = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeFile(file.path, header)
        assertEquals(edit.outputMime(), header.outMimeType)
        val image = requireNotNull(BitmapFactory.decodeFile(file.path))
        try { verify(image) } finally { image.recycle() }
    }

    @Test fun resizeResamplesToExactDimensions() {
        for ((width, height) in listOf(80 to 40, 8 to 4)) {
            result(ImageOptions(ImageOperation.RESIZE, width = width, height = height)) {
                assertEquals(width, it.width); assertEquals(height, it.height)
                assertEquals(Color.RED, it.getPixel(width / 4, height / 4))
            }
        }
    }

    @Test fun quarterTurnsRotateTheActualPixels() {
        for ((angle, color) in listOf(90 to Color.BLUE, 180 to Color.TRANSPARENT, 270 to Color.GREEN)) {
            result(ImageOptions(ImageOperation.ROTATE, degrees = angle)) {
                assertEquals(if (angle == 180) 32 else 16, it.width)
                assertEquals(color, it.getPixel(2, 2))
            }
        }
    }

    @Test fun flipMirrorsBothAxes() {
        for ((axis, color) in listOf("horizontal" to Color.GREEN, "vertical" to Color.BLUE)) {
            result(ImageOptions(ImageOperation.FLIP, axis = axis)) { assertEquals(color, it.getPixel(2, 2)) }
        }
    }

    @Test fun cropUsesTheRequestedEdges() {
        result(ImageOptions(ImageOperation.CROP, region = listOf(0.5f, 0f, 1f, 0.5f))) {
            assertEquals(16, it.width); assertEquals(8, it.height)
            assertEquals(Color.GREEN, it.getPixel(0, 0)); assertEquals(Color.GREEN, it.getPixel(15, 7))
        }
    }

    @Test fun formatConversionReopensAndPreservesAlphaOrMattesOnWhite() {
        for (format in listOf("png", "jpeg", "webp")) {
            result(ImageOptions(ImageOperation.CONVERT, format = format, quality = 95)) {
                val pixel = it.getPixel(29, 13)
                if (format == "jpeg") {
                    assertTrue(Color.red(pixel) > 225 && Color.green(pixel) > 225 && Color.blue(pixel) > 225)
                } else assertEquals(0, Color.alpha(pixel))
            }
        }
    }

    @Test fun cropUsesExifDisplayCoordinatesAndOmitsArtist() = runBlocking {
        val source = fixture(true)
        ExifInterface(source).apply {
            setAttribute(ExifInterface.TAG_ORIENTATION, "6")
            setAttribute(ExifInterface.TAG_ARTIST, "Example")
            saveAttributes()
        }
        val output = folder.newFile()
        engine.process(ImageOptions(ImageOperation.CROP, region = listOf(0f, 0f, 0.5f, 0.5f)), source, output) {}
        val image = BitmapFactory.decodeFile(output.path)
        try {
            assertEquals(8, image.width); assertEquals(16, image.height)
            assertTrue(Color.blue(image.getPixel(3, 8)) > 220)
        } finally { image.recycle() }
        assertNull(ExifInterface(output).getAttribute(ExifInterface.TAG_ARTIST))
    }

    @Test fun cancelledConversionLeavesNoPartialImage() {
        val output = folder.newFile()
        assertThrows(CancellationException::class.java) {
            runBlocking { engine.process(ImageOptions(ImageOperation.CONVERT), fixture(), output) { if (it >= 70) throw CancellationException() } }
        }
        assertFalse(output.exists())
    }
}
