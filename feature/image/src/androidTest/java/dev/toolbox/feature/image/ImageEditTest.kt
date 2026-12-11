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
import kotlin.math.abs

class ImageEditTest {
    @get:Rule val folder = TemporaryFolder(InstrumentationRegistry.getInstrumentation().targetContext.cacheDir)
    private val engine = ImageCompressionEngine()

    @Test fun brightnessContrastSaturationAndExposureChangeExpectedChannels() {
        val input = fixture { _, _ -> Color.rgb(80, 100, 120) }
        for ((mode, amount, expected) in listOf(
            Triple("brightness", .2f, listOf(131, 151, 171)), Triple("contrast", 0f, listOf(128, 128, 128)),
            Triple("saturation", 0f, listOf(97, 97, 97)), Triple("exposure", 1f, listOf(160, 200, 240)),
        )) {
            pixels(runTool(ImageOptions(ImageOperation.ADJUST, mode = mode, amount = amount), input)) {
                val p = it.getPixel(8, 6)
                assertTrue("$mode RGB", listOf(Color.red(p), Color.green(p), Color.blue(p)).zip(expected).all { (a,b) -> abs(a-b) <= 2 })
                assertEquals(255, Color.alpha(p))
            }
        }
    }

    @Test fun sharpenerEnhancesAnEdgeAndBlurComputesAnAlphaWeightedBoxAverage() {
        val input = fixture { x, y -> if (x == 20 && y == 10) Color.rgb(170,170,170) else Color.rgb(100,100,100) }
        pixels(runTool(ImageOptions(ImageOperation.ADJUST, mode = "sharpen", amount = 1f), input)) {
            assertEquals(226, Color.red(it.getPixel(20,10)))
            assertEquals(86, Color.red(it.getPixel(21,10)))
            assertEquals(100, Color.red(it.getPixel(1,1)))
        }
        val transparent = fixture { x,y -> if (x == 20 && y == 10) Color.RED else Color.TRANSPARENT }
        pixels(runTool(ImageOptions(ImageOperation.ADJUST, mode = "blur", amount = 1f), transparent)) {
            for (x in 19..21) for (y in 9..11) {
                val p = it.getPixel(x,y)
                assertEquals(28, Color.alpha(p))
                assertEquals(255, Color.red(p))
                assertEquals(0, Color.blue(p))
            }
            assertEquals(Color.TRANSPARENT, it.getPixel(18,10))
        }
    }

    @Test fun boundedPreviewUsesTheSamePixelAdjustmentAsTheExport() = runBlocking {
        val input = fixture { x,y -> Color.rgb(x * 5, y * 10, 80) }
        val source = BitmapFactory.decodeFile(input.path)
        try {
            val preview = previewImageAdjustment(source, "exposure", .75f)
            try {
                pixels(runTool(ImageOptions(ImageOperation.ADJUST, mode = "exposure", amount = .75f), input)) { exported ->
                    for (y in 0 until preview.height) for (x in 0 until preview.width)
                        assertEquals(exported.getPixel(x,y), preview.getPixel(x,y))
                }
            } finally { preview.recycle() }
        } finally { source.recycle() }
    }

    @Test fun lassoModesMaskConcaveSelectionsAndPreserveOppositePixels() {
        val source = fixture { _,_ -> Color.YELLOW }
        val polygon = ".1,.1 .9,.1 .9,.3 .4,.3 .4,.9 .1,.9"
        for (mode in listOf("keep", "remove")) {
            pixels(runTool(ImageOptions(ImageOperation.MASK, mode = mode, points = polygon), source)) {
                assertEquals(if (mode == "keep") Color.YELLOW else Color.TRANSPARENT, it.getPixel(8, 12))
                assertEquals(if (mode == "keep") Color.TRANSPARENT else Color.YELLOW, it.getPixel(28, 13))
                assertEquals(if (mode == "keep") Color.TRANSPARENT else Color.YELLOW, it.getPixel(0, 0))
            }
        }
    }

    @Test fun chromaKeyUsesAnInclusiveChannelThresholdAndPreservesOtherColors() {
        val source = fixture { x,_ -> when {
            x < 10 -> Color.GREEN
            x < 20 -> Color.rgb(25, 230, 25)
            x < 30 -> Color.rgb(27, 255, 0)
            else -> Color.argb(100,255,0,0)
        } }
        pixels(runTool(ImageOptions(ImageOperation.CHROMA_KEY, color = "#00FF00", amount = .1f), source)) {
            assertEquals(Color.TRANSPARENT, it.getPixel(3,3))
            assertEquals(Color.TRANSPARENT, it.getPixel(13,3))
            assertEquals(Color.rgb(27,255,0), it.getPixel(23,3))
            assertEquals(Color.argb(100,255,0,0), it.getPixel(33,3))
        }
    }

    @Test fun drawingHonorsStrokeColorWidthAndPenLifts() {
        val source = fixture { _,_ -> Color.WHITE }
        pixels(runTool(ImageOptions(ImageOperation.DRAW, points = ".1,.5 .35,.5;.65,.5 .9,.5", amount = 3f, color = "#0000FF"), source)) {
            assertEquals(Color.BLUE, it.getPixel(8,10))
            assertEquals(Color.WHITE, it.getPixel(20,10))
            assertEquals(Color.BLUE, it.getPixel(30,10))
            assertEquals(Color.WHITE, it.getPixel(30,2))
        }
    }

    @Test fun textAndWatermarkFitTheRegionAndApplyTheirChosenOpacity() {
        val input = fixture(200,100) { _,_ -> Color.WHITE }
        val region = listOf(.25f,.25f,.75f,.75f)
        for (operation in listOf(ImageOperation.TEXT_OVERLAY, ImageOperation.WATERMARK)) {
            pixels(runTool(ImageOptions(operation, value = "Toolbox", color = "#000000", region = region, amount = .5f), input)) { image ->
                var darkest = 255
                for (y in 0 until image.height) for (x in 0 until image.width) {
                    val p = image.getPixel(x,y)
                    if (x !in 50 until 150 || y !in 25 until 75) assertEquals(Color.WHITE, p)
                    else darkest = minOf(darkest, Color.red(p))
                }
                if (operation == ImageOperation.WATERMARK) assertTrue(darkest in 126..129) else assertEquals(0, darkest)
            }
        }
    }

    @Test fun perspectiveMapsTheFourSelectedCornersAndScanMakesOpaqueGrayscale() {
        val source = fixture(200,100) { x,y -> Color.rgb(x, y * 2, 85) }
        val points = ".2,.1 .8,.2 .95,.9 .05,.8"
        pixels(runTool(ImageOptions(ImageOperation.PERSPECTIVE, points = points), source)) { image ->
            assertEquals(180, image.width)
            assertEquals(76, image.height)
            val samples = listOf(Triple(2 to 2, 40, 20), Triple(177 to 2, 160, 40),
                Triple(177 to 73, 190, 180), Triple(2 to 73, 10, 160))
            for ((xy,r,g) in samples) {
                val p = image.getPixel(xy.first, xy.second)
                assertTrue("corner $xy", abs(Color.red(p) - r) < 8 && abs(Color.green(p) - g) < 10)
            }
        }
        val transparent = fixture { x,_ -> if (x == 0) Color.TRANSPARENT else Color.RED }
        pixels(runTool(ImageOptions(ImageOperation.SCAN, points = "0,0 1,0 1,1 0,1"), transparent)) {
            assertEquals(Color.WHITE, it.getPixel(0,4))
            val p = it.getPixel(20,8)
            assertEquals(255, Color.alpha(p))
            assertEquals(Color.red(p), Color.green(p))
            assertEquals(Color.red(p), Color.blue(p))
            assertTrue(Color.red(p) in 50..60)
        }
    }

    @Test fun pickerHistogramAndInfoReportActualDisplayedPixels() {
        val input = fixture(2,2) { x,y -> when (x + 2*y) { 0 -> Color.RED; 1 -> Color.GREEN; 2 -> Color.BLUE; else -> Color.TRANSPARENT } }
        val edge = runTool(ImageOptions(ImageOperation.COLOR_PICKER, points = "1,1"), input).readText()
        assertTrue(edge.contains("Pixel (x,y)\t1,1"))
        assertTrue(edge.contains("#00000000"))
        val sample = runTool(ImageOptions(ImageOperation.COLOR_PICKER, points = ".8,0"), input).readText()
        assertTrue(sample.contains("#00FF00FF"))
        val lines = runTool(ImageOptions(ImageOperation.HISTOGRAM), input).readLines()
        assertEquals(257, lines.size)
        assertEquals("Level\tRed\tGreen\tBlue\tAlpha", lines.first())
        assertEquals("0\t3\t3\t3\t1", lines[1])
        assertEquals("255\t1\t1\t1\t3", lines.last())
        for (level in 1..254) assertEquals("$level\t0\t0\t0\t0", lines[level+1])
        val info = runTool(ImageOptions(ImageOperation.INFO), input).readLines()
        assertTrue(info.containsAll(listOf("Source format\tPNG", "Width (display pixels)\t2", "Height (display pixels)\t2", "Pixels\t4",
            "Source bytes\t${input.length()}", "Decoded color space\tsRGB", "Decoded alpha channel\tYes")))
    }

    @Test fun inputOrientationAppliesToPreviewCoordinatesAndReports() {
        val input = fixture(40,20, jpeg = true) { x,_ -> if (x < 20) Color.RED else Color.BLUE }
        ExifInterface(input).apply { setAttribute(ExifInterface.TAG_ORIENTATION, "6"); saveAttributes() }
        val info = runTool(ImageOptions(ImageOperation.INFO), input).readText()
        assertTrue(info.contains("Width (display pixels)\t20"))
        assertTrue(info.contains("Height (display pixels)\t40"))
        val values = runTool(ImageOptions(ImageOperation.COLOR_PICKER, points = ".5,.85"), input).readLines().last()
            .substringAfter('\t').split(',').map(String::toInt)
        assertTrue(values[0] < 5 && values[2] > 250)
    }

    @Test fun rejectsSelfIntersectionsAndInvalidPointsAndCleansUpWhenCancelled() {
        val input = fixture { _,_ -> Color.MAGENTA }
        for (option in listOf(ImageOptions(ImageOperation.MASK, mode="keep", points="0,0 1,1 1,0 0,1"),
            ImageOptions(ImageOperation.PERSPECTIVE, points="0,0 0,1 1,1 1,0"), ImageOptions(ImageOperation.COLOR_PICKER, points="2,2"),
            ImageOptions(ImageOperation.DRAW, points="0,0 1,1;.3,.3"))) {
            val out = folder.newFile()
            assertThrows(IllegalArgumentException::class.java) { runBlocking { engine.process(option, input, out) {} } }
            assertFalse(out.exists() && out.length() > 0)
        }
        val result = folder.newFile()
        assertThrows(CancellationException::class.java) {
            runBlocking { engine.process(ImageOptions(ImageOperation.ADJUST, mode = "blur", amount = 2f), input, result) {
                if (it >= 30) throw CancellationException()
            } }
        }
        assertFalse(result.exists() && result.length() > 0)
    }

    private fun runTool(options: ImageOptions, input: File): File = folder.newFile().also { out ->
        runBlocking {
            val values = mutableListOf<Int>()
            engine.process(options, input, out) { values.add(it) }
            assertEquals(values.sorted(), values)
            assertEquals(100, values.last())
        }
    }

    private fun fixture(width: Int = 40, height: Int = 20, jpeg: Boolean = false, color: (Int, Int) -> Int): File {
        val file = folder.newFile()
        val bitmap = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
        try {
            for (y in 0 until height) for (x in 0 until width) bitmap.setPixel(x,y,color(x,y))
            file.outputStream().use { assertTrue(bitmap.compress(if (jpeg) Bitmap.CompressFormat.JPEG else Bitmap.CompressFormat.PNG, 100, it)) }
        } finally { bitmap.recycle() }
        return file
    }

    private fun pixels(file: File, check: (Bitmap) -> Unit) {
        val image = requireNotNull(BitmapFactory.decodeFile(file.path))
        try { check(image) } finally { image.recycle() }
    }
}
