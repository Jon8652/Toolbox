package dev.toolbox.feature.image

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Color
import androidx.exifinterface.media.ExifInterface
import androidx.test.platform.app.InstrumentationRegistry
import dev.toolbox.core.processing.ImageOperation
import dev.toolbox.core.processing.ImageOptions
import java.io.File
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class ImageUpscaleTest {
    @get:Rule val folder = TemporaryFolder(InstrumentationRegistry.getInstrumentation().targetContext.cacheDir)
    private val engine = ImageCompressionEngine()
    private fun source(format: Bitmap.CompressFormat = Bitmap.CompressFormat.PNG): File {
        val input = folder.newFile()
        val image = Bitmap.createBitmap(17, 33, Bitmap.Config.ARGB_8888)
        try {
            for (y in 0 until image.height) for (x in 0 until image.width) {
                image.setPixel(x, y, when {
                    x >= 8 -> Color.TRANSPARENT
                    y < 16 -> Color.RED
                    else -> Color.BLUE
                })
            }
            input.outputStream().use { assertTrue(image.compress(format, 100, it)) }
        } finally { image.recycle() }
        return input
    }

    @Test fun pixelArtRepeatsEveryPixelAtEachFactorAndKeepsAlpha() = runBlocking {
        val original = source()
        for (factor in 2..4) {
            val output = folder.newFile()
            engine.process(ImageOptions(ImageOperation.UPSCALE, amount = factor.toFloat(), mode = "pixel"), original, output) {}
            val result = requireNotNull(BitmapFactory.decodeFile(output.path))
            try {
                assertEquals(17 * factor, result.width)
                assertEquals(33 * factor, result.height)
                for (y in 0 until result.height) for (x in 0 until result.width) {
                    val expected = if (x / factor >= 8) Color.TRANSPARENT else if (y / factor < 16) Color.RED else Color.BLUE
                    assertEquals("Incorrect pixel at ($x,$y) at ${factor}×", expected, result.getPixel(x, y))
                }
            } finally { result.recycle() }
        }
    }

    @Test fun smoothBlendsColorAcrossStripsAndPreservesTransparentEdges() = runBlocking {
        val output = folder.newFile()
        engine.process(ImageOptions(ImageOperation.UPSCALE, amount = 2f, mode = "smooth"), source(), output) {}
        val image = requireNotNull(BitmapFactory.decodeFile(output.path))
        try {
            // The encoder's 32-row strip boundary lies in the middle of this red/blue transition.
            val upper = image.getPixel(3, 31)
            val lower = image.getPixel(3, 32)
            assertTrue(Color.red(upper) in 180..200 && Color.blue(upper) in 55..75)
            assertTrue(Color.red(lower) in 55..75 && Color.blue(lower) in 180..200)
            val edge = image.getPixel(16, 10)
            assertTrue(Color.alpha(edge) in 55..75)
            assertTrue(Color.red(edge) >= 250 && Color.blue(edge) == 0)
            assertEquals(Color.TRANSPARENT, image.getPixel(30, 10))
        } finally { image.recycle() }
    }

    @Test fun enlargesDisplayedExifOrientationAndKeepsSource() = runBlocking {
        val input = source(Bitmap.CompressFormat.JPEG)
        ExifInterface(input).apply { setAttribute(ExifInterface.TAG_ORIENTATION, "6"); saveAttributes() }
        val original = input.readBytes()
        val output = folder.newFile()
        engine.process(ImageOptions(ImageOperation.UPSCALE, amount = 3f, mode = "smooth"), input, output) {}
        val image = requireNotNull(BitmapFactory.decodeFile(output.path))
        try {
            assertEquals(99, image.width)
            assertEquals(51, image.height)
            assertTrue(Color.blue(image.getPixel(21, 9)) > 180)
        } finally { image.recycle() }
        assertArrayEquals(original, input.readBytes())
    }

    @Test fun cancellingBetweenStripsDiscardsPartialPng() = runBlocking {
        val output = folder.newFile()
        try {
            engine.process(ImageOptions(ImageOperation.UPSCALE, amount = 4f, mode = "smooth"), source(), output) {
                if (it > 10) throw CancellationException()
            }
            fail("Expected cancellation")
        } catch (_: CancellationException) { }
        assertFalse(output.exists())
    }

    @Test fun streamsAResultLargerThanTheEightMegapixelResizeBudget() = runBlocking {
        val input = folder.newFile()
        val bitmap = Bitmap.createBitmap(2000, 1500, Bitmap.Config.ARGB_8888)
        try {
            bitmap.eraseColor(Color.CYAN)
            input.outputStream().use { assertTrue(bitmap.compress(Bitmap.CompressFormat.PNG, 100, it)) }
        } finally { bitmap.recycle() }
        val output = folder.newFile()
        engine.process(ImageOptions(ImageOperation.UPSCALE, amount = 2f, mode = "smooth"), input, output) {}
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeFile(output.path, bounds)
        assertEquals(4000, bounds.outWidth)
        assertEquals(3000, bounds.outHeight)
        val sampled = requireNotNull(BitmapFactory.decodeFile(output.path, BitmapFactory.Options().apply { inSampleSize = 4 }))
        try {
            assertEquals(Color.CYAN, sampled.getPixel(sampled.width - 1, sampled.height - 1))
        } finally { sampled.recycle() }
    }
}
