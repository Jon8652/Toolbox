package dev.toolbox.feature.image

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Color
import androidx.exifinterface.media.ExifInterface
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import java.io.File
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class ImageCompressionEngineTest {
    @get:Rule val folder = TemporaryFolder(InstrumentationRegistry.getInstrumentation().targetContext.cacheDir)

    @Test fun transparentPixelsBecomeWhiteInARealJpeg() = runBlocking {
        val source = image(Bitmap.CompressFormat.PNG, Color.TRANSPARENT)
        val result = folder.newFile()
        ImageCompressionEngine().process(listOf(source), result, 90) {}
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeFile(result.path, bounds)
        assertEquals("image/jpeg", bounds.outMimeType)
        val pixels = BitmapFactory.decodeFile(result.path)
        try {
            assertEquals(64, pixels.width)
            assertEquals(32, pixels.height)
            val center = pixels.getPixel(32, 16)
            assertTrue(listOf(Color.red(center), Color.green(center), Color.blue(center)).all { it >= 250 })
        } finally {
            pixels.recycle()
        }
    }

    @Test fun compressesLargeEncodedFileWithSmallDecodedImage() = runBlocking {
        val source = image(Bitmap.CompressFormat.JPEG, Color.BLUE)
        java.io.RandomAccessFile(source, "rw").use { it.setLength(129L * 1024 * 1024) }
        val output = folder.newFile()
        ImageCompressionEngine().process(listOf(source), output, 80) {}
        val bitmap = requireNotNull(BitmapFactory.decodeFile(output.path))
        try {
            assertEquals(64, bitmap.width)
            assertEquals(32, bitmap.height)
            assertTrue(Color.blue(bitmap.getPixel(0, 0)) > 240)
        } finally { bitmap.recycle() }
    }

    @Test fun appliesOrientationAndDropsSourceMetadata() = runBlocking {
        val source = image(Bitmap.CompressFormat.JPEG, Color.RED)
        ExifInterface(source).apply {
            setAttribute(ExifInterface.TAG_ORIENTATION, ExifInterface.ORIENTATION_ROTATE_90.toString())
            setAttribute(ExifInterface.TAG_ARTIST, "Example")
            saveAttributes()
        }
        val result = folder.newFile()
        ImageCompressionEngine().process(listOf(source), result, 75) {}
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeFile(result.path, bounds)
        assertEquals(32, bounds.outWidth)
        assertEquals(64, bounds.outHeight)
        assertNull(ExifInterface(result).getAttribute(ExifInterface.TAG_ARTIST))
    }

    @Test fun malformedImageFailsWithoutLeavingOutput() {
        val source = folder.newFile().apply { writeText("invalid") }
        val result = folder.newFile()
        assertThrows(IllegalArgumentException::class.java) {
            runBlocking { ImageCompressionEngine().process(listOf(source), result, 85) {} }
        }
        assertFalse(result.exists())
    }

    private fun image(format: Bitmap.CompressFormat, color: Int): File {
        val source = folder.newFile()
        val pixels = Bitmap.createBitmap(64, 32, Bitmap.Config.ARGB_8888)
        try {
            pixels.eraseColor(color)
            source.outputStream().use { stream -> assertTrue(pixels.compress(format, 90, stream)) }
        } finally {
            pixels.recycle()
        }
        return source
    }
}
