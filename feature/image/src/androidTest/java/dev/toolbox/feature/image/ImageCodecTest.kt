package dev.toolbox.feature.image

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Color
import android.net.Uri
import android.util.Size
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
import java.io.IOException
import java.nio.ByteBuffer
import java.nio.ByteOrder

class ImageCodecTest {
    private val context = InstrumentationRegistry.getInstrumentation().targetContext
    @get:Rule val folder = TemporaryFolder(context.cacheDir)
    private val engine = ImageCompressionEngine()

    private fun fixture(width: Int = 64, height: Int = 32): File {
        val file = folder.newFile()
        val bitmap = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
        try {
            bitmap.eraseColor(Color.RED)
            for (y in 0 until height) for (x in width / 2 until width) bitmap.setPixel(x, y, Color.TRANSPARENT)
            file.outputStream().use { assertTrue(bitmap.compress(Bitmap.CompressFormat.PNG, 100, it)) }
        } finally { bitmap.recycle() }
        return file
    }

    private suspend fun run(op: ImageOperation, input: File, format: String = "png", value: String = ""): File {
        val output = folder.newFile()
        engine.process(ImageOptions(op, format = format, quality = 95, value = value), input, output) {}
        return output
    }

    @Test fun sixEncodersWriteRealPixelsAndSixDecodersReopenTheirFormats() = runBlocking {
        val original = fixture()
        val signatures = mapOf("png" to "\u0089PNG", "jpeg" to "ÿØ", "webp" to "RIFF", "gif" to "GIF89a",
            "bmp" to "BM", "tiff" to "II*\u0000")
        for ((format, magic) in signatures) {
            val encoded = run(ImageOperation.CONVERT, original, format)
            assertEquals(format, Size(64, 32), readDisplayImageSize(context, Uri.fromFile(encoded)))
            val bytes = encoded.readBytes()
            assertTrue(format, bytes.toString(Charsets.ISO_8859_1).startsWith(magic))
            if (format == "tiff") {
                // Independently inspect the strip bytes, including straight alpha.
                val header = ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN)
                val count = header.getShort(8).toInt()
                val stripTag = (0 until count).map { 10 + it * 12 }.single { header.getShort(it).toInt() == 273 }
                val offset = header.getInt(stripTag + 8)
                assertArrayEquals(byteArrayOf(-1, 0, 0, -1), bytes.copyOfRange(offset, offset + 4))
                assertEquals(0, bytes[offset + 60 * 4 + 3].toInt())
            } else {
                val independent = requireNotNull(BitmapFactory.decodeFile(encoded.path))
                try { assertEquals(format, 64, independent.width); assertEquals(format, 32, independent.height) }
                finally { independent.recycle() }
            }
            val roundTrip = BitmapFactory.decodeFile(run(ImageOperation.CONVERT, encoded).path)
            try {
                val red = roundTrip.getPixel(5, 5)
                assertTrue(format, Color.red(red) > 210 && Color.green(red) < 45)
                val clear = roundTrip.getPixel(60, 8)
                if (format == "jpeg" || format == "bmp") {
                    assertTrue(format, Color.red(clear) > 230 && Color.blue(clear) > 230 && Color.green(clear) > 230)
                } else assertEquals(format, 0, Color.alpha(clear))
            } finally { roundTrip.recycle() }
        }
    }

    @Test fun heicEncodesAndDecodesRealPixelsOrReturnsDeviceCapabilityFailure() = runBlocking {
        val output = folder.newFile()
        val options = ImageOptions(ImageOperation.CONVERT, format = "heic", quality = 95)
        try {
            engine.process(options, fixture(256, 128), output) {}
        } catch (e: Exception) {
            assertTrue(e is IOException || e is IllegalArgumentException)
            assertTrue(e.message.orEmpty().contains("HEIC encod"))
            assertFalse(output.exists())
            android.util.Log.i("ToolboxCodecTest", "HEIC encoder unavailable: ${e.cause?.javaClass?.simpleName ?: e.javaClass.simpleName}")
            return@runBlocking
        }
        assertEquals("ftyp", output.readBytes().copyOfRange(4, 8).toString(Charsets.US_ASCII))
        val png = BitmapFactory.decodeFile(run(ImageOperation.CONVERT, output).path)
        try {
            assertEquals(256, png.width); assertEquals(128, png.height)
            assertTrue(Color.red(png.getPixel(20, 40)) > 200 && Color.green(png.getPixel(20, 40)) < 55)
            assertTrue(Color.blue(png.getPixel(220, 40)) > 210)
            android.util.Log.i("ToolboxCodecTest", "HEIC encode and decode verified")
        } finally { png.recycle() }
    }

    @Test fun independentlyEncodedHeicDecodesColorChartAndRejectsACollection() = runBlocking {
        // Original 64×32 red/blue chart encoded with libheif via Pillow HEIF, outside Android.
        fun fixture(name: String): File = folder.newFile().also { file ->
            InstrumentationRegistry.getInstrumentation().context.assets.open(name).use { input ->
                file.outputStream().use { input.copyTo(it) }
            }
        }
        val chart = fixture("red-blue.heic")
        if (android.os.Build.VERSION.SDK_INT < 28) {
            assertThrows(IllegalArgumentException::class.java) { runBlocking { run(ImageOperation.CONVERT, chart) } }
            return@runBlocking
        }
        assertEquals(Size(64, 32), readDisplayImageSize(context, Uri.fromFile(chart)))
        val png = BitmapFactory.decodeFile(run(ImageOperation.CONVERT, chart).path)
        try {
            assertEquals(64, png.width); assertEquals(32, png.height)
            val left = png.getPixel(7, 7)
            val right = png.getPixel(55, 7)
            assertTrue(Color.red(left) > 200 && Color.blue(left) < 60)
            assertTrue(Color.blue(right) > 200 && Color.red(right) < 60)
        } finally { png.recycle() }
        val collection = fixture("two-stills.heic")
        assertThrows(IllegalArgumentException::class.java) { runBlocking { run(ImageOperation.CONVERT, collection) } }
        Unit
    }

    @Test fun jpegAndWebpExifOrientationAffectsPixelsExactlyOnce() = runBlocking {
        for (format in listOf("jpeg", "png", "webp")) {
            val original = run(ImageOperation.CONVERT, fixture(), format)
            ExifInterface(original).apply { setAttribute(ExifInterface.TAG_ORIENTATION, "6"); saveAttributes() }
            assertEquals(format, Size(32, 64), readDisplayImageSize(context, Uri.fromFile(original)))
            val result = run(ImageOperation.CONVERT, original)
            val bitmap = BitmapFactory.decodeFile(result.path)
            try {
                assertEquals(format, 32, bitmap.width); assertEquals(format, 64, bitmap.height)
                assertTrue(format, Color.red(bitmap.getPixel(8, 4)) > 220 && Color.blue(bitmap.getPixel(8, 4)) < 30)
                val bottom = bitmap.getPixel(8, 60)
                assertTrue(format, if (format == "jpeg") Color.blue(bottom) > 220 else Color.alpha(bottom) == 0)
            } finally { bitmap.recycle() }
            // ExifInterface synthesizes ORIENTATION_UNDEFINED when this fresh PNG has no EXIF block.
            assertTrue(ExifInterface(result).getAttributeInt(ExifInterface.TAG_ORIENTATION, 0) in 0..1)
        }
    }

    @Test fun exifEditsPreservePixelsAndOtherFieldsAcrossAllThreeWritableContainers() = runBlocking {
        for (format in listOf("jpeg", "png", "webp")) {
            val source = run(ImageOperation.CONVERT, fixture(), format)
            ExifInterface(source).apply {
                setAttribute(ExifInterface.TAG_MODEL, "Keep")
                setAttribute(ExifInterface.TAG_COPYRIGHT, "Old")
                saveAttributes()
            }
            val result = run(ImageOperation.EXIF_EDIT, source, format,
                "Artist=Local\nCopyright=\nDateTimeOriginal=2024:02:29 16:03:10")
            val meta = ExifInterface(result)
            assertEquals("Local", meta.getAttribute(ExifInterface.TAG_ARTIST))
            assertEquals("Keep", meta.getAttribute(ExifInterface.TAG_MODEL))
            assertNull(meta.getAttribute(ExifInterface.TAG_COPYRIGHT))
            assertEquals("2024:02:29 16:03:10", meta.getAttribute(ExifInterface.TAG_DATETIME_ORIGINAL))
            assertNull(ExifInterface(source).getAttribute(ExifInterface.TAG_ARTIST))
            val before = BitmapFactory.decodeFile(source.path)
            val after = BitmapFactory.decodeFile(result.path)
            try { assertTrue(format, before.sameAs(after)) } finally { before.recycle(); after.recycle() }
            val report = run(ImageOperation.EXIF_VIEW, result).readText()
            assertTrue(report.contains("Artist\tLocal")); assertTrue(report.contains("Model\tKeep"))
            val stripped = run(ImageOperation.EXIF_STRIP, result)
            assertNull(ExifInterface(stripped).getAttribute(ExifInterface.TAG_ARTIST))
            assertNull(ExifInterface(stripped).getAttribute(ExifInterface.TAG_MODEL))
            BitmapFactory.decodeFile(stripped.path).apply { assertEquals(64, width); recycle() }
        }
    }

    @Test fun animatedGifWebpMultipageTiffAndMpoAreRefused() = runBlocking {
        val base = fixture()
        val gif = run(ImageOperation.CONVERT, base, "gif").readBytes()
        val frameOffset = 13 + 768 + 8
        val twoFrames = gif.copyOfRange(0, gif.size - 1) + gif.copyOfRange(frameOffset, gif.size)
        val tiff = run(ImageOperation.CONVERT, base, "tiff").readBytes()
        val tiffData = ByteBuffer.wrap(tiff).order(ByteOrder.LITTLE_ENDIAN)
        tiffData.putInt(10 + tiffData.getShort(8) * 12, 8)
        val jpeg = run(ImageOperation.CONVERT, base, "jpeg").readBytes()
        val mpo = jpeg.copyOfRange(0, 2) + byteArrayOf(-1, -30, 0, 6, 77, 80, 70, 0) + jpeg.copyOfRange(2, jpeg.size)
        val animWebp = "RIFF".toByteArray() + byteArrayOf(22, 0, 0, 0) + "WEBPVP8X".toByteArray() +
            byteArrayOf(10, 0, 0, 0, 2, 0, 0, 0, 0, 0, 0, 0, 0, 0)
        for (bytes in listOf(twoFrames, tiff, mpo, animWebp)) {
            val file = folder.newFile().apply { writeBytes(bytes) }
            val output = folder.newFile()
            assertThrows(IllegalArgumentException::class.java) {
                runBlocking { engine.process(ImageOptions(ImageOperation.CONVERT), file, output) {} }
            }
            assertFalse(output.exists())
        }
    }

    @Test fun invalidExifAndCancellationPreserveSourceAndPublishNoOutput() = runBlocking {
        val source = fixture()
        val bytes = source.readBytes()
        for (settings in listOf("Artist=x\nArtist=y", "GPSLatitude=0", "DateTimeOriginal=2023:02:29 00:00:00")) {
            val target = folder.newFile()
            assertThrows(IllegalArgumentException::class.java) {
                runBlocking { engine.process(ImageOptions(ImageOperation.EXIF_EDIT, value = settings), source, target) {} }
            }
            assertFalse(target.exists())
        }
        val cancelled = folder.newFile()
        assertThrows(CancellationException::class.java) {
            runBlocking {
                engine.process(ImageOptions(ImageOperation.EXIF_EDIT, value = "Artist=Me"), source, cancelled) {
                    if (it > 50) throw CancellationException("cancelled")
                }
            }
        }
        assertFalse(cancelled.exists())
        assertArrayEquals(bytes, source.readBytes())
    }

    @Test fun tiffSafPreviewIsSampledAndContainsTheExpectedColor() = runBlocking {
        val tiff = run(ImageOperation.CONVERT, fixture(1000, 200), "tiff")
        val preview = decodeToolPreview(context, Uri.fromFile(tiff), 128)
        try {
            assertTrue(preview.width in 1..128); assertTrue(preview.height in 1..128)
            assertEquals(Color.RED, preview.getPixel(0, 0))
        } finally { preview.recycle() }
    }

    @Test fun oversizedWebpExifEditFailsBeforeCopyingImage() = runBlocking {
        val input = run(ImageOperation.CONVERT, fixture(), "webp")
        val mib = 1024 * 1024
        val budgetMiB = Runtime.getRuntime().maxMemory() / 6 / mib
        val bytes = (budgetMiB + 1).coerceAtMost(2047).toInt() * mib
        java.io.RandomAccessFile(input, "rw").use { file ->
            val previous = file.length()
            file.seek(previous)
            file.writeBytes("JUNK")
            file.writeInt(Integer.reverseBytes((bytes - previous - 8).toInt()))
            file.setLength(bytes.toLong())
            file.seek(4)
            file.writeInt(Integer.reverseBytes(bytes - 8))
        }
        val output = folder.newFile()
        val error = assertThrows(IllegalArgumentException::class.java) {
            runBlocking {
                engine.process(ImageOptions(ImageOperation.EXIF_EDIT, format = "webp", value = "Artist=Test"), input, output) {}
            }
        }
        assertTrue(error.message.orEmpty().contains("memory available"))
        assertFalse(output.exists())
        assertEquals(bytes.toLong(), input.length())
    }
}
