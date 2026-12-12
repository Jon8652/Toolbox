package dev.toolbox.feature.image

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Color
import android.net.Uri
import androidx.exifinterface.media.ExifInterface
import androidx.test.platform.app.InstrumentationRegistry
import dev.toolbox.core.processing.ImageOperation
import dev.toolbox.core.processing.CollagePlacement
import dev.toolbox.core.processing.ImageOptions
import java.io.File
import java.util.zip.ZipFile
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class ImageCollectionTest {
    @get:Rule
    val files = TemporaryFolder(InstrumentationRegistry.getInstrumentation().targetContext.cacheDir)

    private fun sample(color: Int): File =
        files.newFile().also { file ->
            val bitmap = Bitmap.createBitmap(16, 8, Bitmap.Config.ARGB_8888)
            try {
                bitmap.eraseColor(color)
                file.outputStream().use {
                    assertTrue(bitmap.compress(Bitmap.CompressFormat.PNG, 100, it))
                }
            } finally {
                bitmap.recycle()
            }
        }

    @Test
    fun collageCoversTilesInSelectionOrderAndKeepsEmptyTileBackground() = runBlocking {
        val out = files.newFile()
        val sources = listOf(Color.RED, Color.GREEN, Color.BLUE).map(::sample)
        ImageCompressionEngine().processInputs(
            ImageOptions(
                ImageOperation.COLLAGE,
                width = 32,
                height = 32,
                columns = 2,
                color = "#FFFFFF",
            ),
            sources,
            out,
        ) {}
        val grid = BitmapFactory.decodeFile(out.path)
        try {
            assertEquals(64, grid.width)
            assertEquals(64, grid.height)
            assertEquals(Color.RED, grid.getPixel(1, 1))
            assertEquals(Color.GREEN, grid.getPixel(63, 1))
            assertEquals(Color.BLUE, grid.getPixel(1, 63))
            assertEquals(Color.WHITE, grid.getPixel(63, 63))
        } finally {
            grid.recycle()
        }
    }

    @Test
    fun framingUsesDisplayedOrientationAndTheFullSourceDimensionsForSampledPreviews() = runBlocking {
        val file = files.newFile()
        val source = Bitmap.createBitmap(303, 101, Bitmap.Config.ARGB_8888)
        try {
            val colors = intArrayOf(Color.RED, Color.GREEN, Color.BLUE)
            val pixels = IntArray(303) { colors[it / 101] }
            for (y in 0 until 101) source.setPixels(pixels, 0, 303, 0, y, 303, 1)
            file.outputStream().use { assertTrue(source.compress(Bitmap.CompressFormat.JPEG, 100, it)) }
        } finally { source.recycle() }
        ExifInterface(file).apply {
            setAttribute(ExifInterface.TAG_ORIENTATION, ExifInterface.ORIENTATION_ROTATE_90.toString())
            saveAttributes()
        }
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val preview = decodeToolPreviewWithSize(context, Uri.fromFile(file), 32)
        try {
            assertEquals(101, preview.sourceWidth)
            assertEquals(303, preview.sourceHeight)
            assertTrue(preview.bitmap.height <= 32)
            val px = preview.bitmap.getPixel(preview.bitmap.width / 2, 2)
            assertTrue(Color.red(px) > 220 && Color.blue(px) < 20)
        } finally { preview.bitmap.recycle() }
        val out = files.newFile()
        ImageCompressionEngine().processInputs(
            ImageOptions(ImageOperation.COLLAGE, width = 32, height = 32,
                placements = listOf(CollagePlacement(y = 0f), CollagePlacement(y = 1f, zoom = 2f))),
            listOf(file, file), out,
        ) {}
        val grid = BitmapFactory.decodeFile(out.path)
        try {
            val firstEdge = grid.getPixel(30, 30)
            val secondEdge = grid.getPixel(33, 1)
            assertTrue(Color.red(firstEdge) > 220 && Color.blue(firstEdge) < 20)
            assertTrue(Color.blue(secondEdge) > 220 && Color.red(secondEdge) < 20)
        } finally { grid.recycle() }
    }

    @Test
    fun collageRotatesEachPhotoWithoutGapsOrBleedInRectangularTiles() = runBlocking {
        val photo = files.newFile()
        val source = Bitmap.createBitmap(96, 64, Bitmap.Config.ARGB_8888)
        val colors = listOf(Color.RED, Color.GREEN, Color.BLUE, Color.YELLOW)
        try {
            for (y in 0 until source.height) {
                val row = IntArray(source.width) { x -> colors[(if (y < 32) 0 else 2) + (if (x < 48) 0 else 1)] }
                source.setPixels(row, 0, row.size, 0, y, row.size, 1)
            }
            photo.outputStream().use { assertTrue(source.compress(Bitmap.CompressFormat.PNG, 100, it)) }
        } finally { source.recycle() }
        val output = files.newFile()
        ImageCompressionEngine().processInputs(
            ImageOptions(ImageOperation.COLLAGE, width = 64, height = 32, columns = 2,
                placements = (0..3).map { CollagePlacement(quarterTurns = it) }),
            List(4) { photo }, output,
        ) {}
        val grid = requireNotNull(BitmapFactory.decodeFile(output.path))
        try {
            val orders = listOf(listOf(0, 1, 2, 3), listOf(2, 0, 3, 1), listOf(3, 2, 1, 0), listOf(1, 3, 0, 2))
            for ((index, order) in orders.withIndex()) {
                val x = index % 2 * 64
                val y = index / 2 * 32
                val corners = listOf(grid.getPixel(x, y), grid.getPixel(x + 63, y),
                    grid.getPixel(x, y + 31), grid.getPixel(x + 63, y + 31))
                assertEquals("Corners at ${index * 90}°", order.map { colors[it] }, corners)
            }
        } finally { grid.recycle() }
    }

    @Test
    fun contactSheetFitsWholeImagesAndIncludesVisibleNumberLabels() = runBlocking {
        val out = files.newFile()
        ImageCompressionEngine().processInputs(
            ImageOptions(ImageOperation.CONTACT_SHEET, width = 64, height = 64, color = "#FFFFFF"),
            listOf(sample(Color.RED), sample(Color.BLUE)),
            out,
        ) {}
        val sheet = BitmapFactory.decodeFile(out.path)
        try {
            assertEquals(128, sheet.width)
            assertEquals(Color.WHITE, sheet.getPixel(5, 1))
            assertEquals(Color.RED, sheet.getPixel(8, 22))
            assertEquals(Color.BLUE, sheet.getPixel(72, 22))
            assertNotEquals(Color.WHITE, sheet.getPixel(60, 62))
            assertTrue(
                (50..62).any { y -> (3..15).any { x -> Color.red(sheet.getPixel(x, y)) > 128 } }
            )
        } finally {
            sheet.recycle()
        }
    }

    @Test
    fun eachBatchModeProducesOrderedDecodableEntries() = runBlocking {
        val sources = listOf(sample(Color.RED), sample(Color.BLUE))
        for (mode in listOf("convert", "rotate", "resize", "watermark")) {
            val out = files.newFile()
            val opts =
                ImageOptions(
                    ImageOperation.BATCH,
                    width = 12,
                    height = 10,
                    format = "webp",
                    mode = mode,
                    value = "X",
                    color = "#FFFFFF",
                    amount = 1f,
                )
            ImageCompressionEngine().processInputs(opts, sources, out) {}
            ZipFile(out).use { zip ->
                assertEquals(2, zip.size())
                zip.entries().asSequence().forEachIndexed { index, entry ->
                    assertTrue(entry.name.startsWith((index + 1).toString().padStart(3, '0') + "-"))
                    val img = zip.getInputStream(entry).use { BitmapFactory.decodeStream(it) }
                    try {
                        assertEquals(
                            when (mode) {
                                "resize" -> 12
                                "rotate" -> 8
                                else -> 16
                            },
                            img.width,
                        )
                        assertEquals(
                            when (mode) {
                                "resize" -> 10
                                "rotate" -> 16
                                else -> 8
                            },
                            img.height,
                        )
                        val pixel = img.getPixel(0, 0)
                        assertTrue(
                            if (index == 0) Color.red(pixel) > 180 else Color.blue(pixel) > 180
                        )
                        if (mode == "watermark")
                            assertTrue(
                                (0 until img.height).any { y ->
                                    (0 until img.width).any { x ->
                                        Color.green(img.getPixel(x, y)) > 20
                                    }
                                }
                            )
                    } finally {
                        img.recycle()
                    }
                }
            }
        }
    }

    @Test
    fun cancellationAndADamagedLaterImageLeaveNoPartialBatch() {
        val src = sample(Color.GREEN)
        val bad = files.newFile().apply { writeText("bad") }
        val opts = ImageOptions(ImageOperation.BATCH, mode = "convert")
        val out = files.newFile()
        assertThrows(Exception::class.java) {
            runBlocking { ImageCompressionEngine().processInputs(opts, listOf(src, bad), out) {} }
        }
        assertFalse(out.exists())
        assertThrows(CancellationException::class.java) {
            runBlocking {
                ImageCompressionEngine().processInputs(opts, listOf(src, src), out) {
                    if (it >= 50) throw CancellationException()
                }
            }
        }
        assertFalse(out.exists())
        assertTrue(src.length() > 0)
    }
}
