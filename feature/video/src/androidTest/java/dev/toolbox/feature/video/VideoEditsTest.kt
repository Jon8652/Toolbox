package dev.toolbox.feature.video

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Color
import android.media.MediaExtractor
import android.media.MediaFormat
import android.media.MediaMetadataRetriever
import android.net.Uri
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import dev.toolbox.core.processing.VideoOperation.*
import dev.toolbox.core.processing.VideoOptions
import java.io.File
import java.util.UUID
import java.util.zip.ZipFile
import kotlin.math.abs
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.*
import org.junit.Assume.assumeTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class VideoEditsTest {
    private val instrumentation = InstrumentationRegistry.getInstrumentation()
    private val dir = File(instrumentation.targetContext.cacheDir, UUID.randomUUID().toString())
    private val chart get() = fixture("edit-chart.mp4")
    private val blue get() = fixture("edit-blue.mp4")
    private val motion get() = fixture("edit-motion.mp4")
    private val tone get() = fixture("edit-tone.m4a")

    @Before fun setUp() {
        assumeTrue(videoUnavailableReason() == null)
        check(dir.mkdir())
    }

    @After fun clean() { dir.deleteRecursively() }

    private fun fixture(name: String) = File(dir, name).also { file ->
        if (!file.exists()) instrumentation.context.assets.open(name).use { source ->
            file.outputStream().use { source.copyTo(it) }
        }
    }

    private suspend fun edit(options: VideoOptions, vararg inputs: File): File {
        val result = File(dir, UUID.randomUUID().toString() + "-" + options.outputName)
        val history = mutableListOf<Int>()
        processVideoEdit(options, inputs.toList(), result) { history += it }
        assertEquals(0, history.first())
        assertEquals(100, history.last())
        assertEquals(history.sorted(), history)
        assertTrue(result.length() > 0)
        return result
    }

    private data class Picture(val w: Int, val h: Int, val times: List<Long>, val audio: Boolean)

    private fun picture(file: File): Picture {
        val ex = MediaExtractor()
        try {
            file.inputStream().use { ex.setDataSource(it.fd) }
            val tracks = (0 until ex.trackCount).map { ex.getTrackFormat(it) }
            val index = tracks.indexOfFirst { it.getString(MediaFormat.KEY_MIME) == "video/mp4v-es" }
            assertTrue("Missing MPEG-4 Part 2 track in ${file.name}: $tracks", index >= 0)
            val track = tracks[index]
            ex.selectTrack(index)
            val times = buildList {
                while (ex.sampleTime >= 0) {
                    add(ex.sampleTime)
                    ex.advance()
                }
            }
            assertTrue(times.isNotEmpty())
            return Picture(track.getInteger(MediaFormat.KEY_WIDTH), track.getInteger(MediaFormat.KEY_HEIGHT),
                times, tracks.any { it.getString(MediaFormat.KEY_MIME) == "audio/mp4a-latm" })
        } finally { ex.release() }
    }

    private fun color(file: File, ms: Long, x: Double = 0.25, y: Double = 0.25): Int {
        val info = MediaMetadataRetriever()
        try {
            file.inputStream().use { info.setDataSource(it.fd) }
            val img = checkNotNull(info.getFrameAtTime(ms * 1000, MediaMetadataRetriever.OPTION_CLOSEST))
            try { return img.getPixel((img.width * x).toInt(), (img.height * y).toInt()) } finally { img.recycle() }
        } finally { info.release() }
    }

    private fun assertColor(expected: Int, actual: Int) {
        val error = maxOf(abs(Color.red(expected) - Color.red(actual)), abs(Color.green(expected) - Color.green(actual)),
            abs(Color.blue(expected) - Color.blue(actual)))
        assertTrue("Expected ${Integer.toHexString(expected)}, decoded ${Integer.toHexString(actual)}", error < 70)
    }

    private fun sizes(image: Picture, w: Int, h: Int) { assertEquals(w, image.w); assertEquals(h, image.h) }

    @Test fun pickedRotatedTrackAndStagedEncoderAgreeOnSourceSettings() = runBlocking {
        val file = fixture("tone-chart.mp4")
        val info = checkNotNull(readVideoSourceProperties(instrumentation.targetContext, Uri.fromFile(file)))
        val staged = inspectEditMovie(file)
        assertEquals(48 to 64, info.width to info.height)
        assertEquals(info.width to info.height, staged.width to staged.height)
        assertEquals(info.encoderKbps, staged.bitrateKbps)
        assertTrue(info.compressionKbps in 64..info.encoderKbps)
        assertNull(readVideoSourceProperties(instrumentation.targetContext, Uri.fromFile(File(dir, "missing.mp4"))))
    }

    private fun unzip(file: File): List<File> = ZipFile(file).use { zip ->
        zip.entries().asSequence().map { entry ->
            check(!entry.isDirectory && entry.name.matches(Regex("[a-z]+-[0-9]+\\.[a-z0-9]+")))
            val dst = File(dir, entry.name)
            zip.getInputStream(entry).use { input -> dst.outputStream().use { input.copyTo(it) } }
            dst
        }.toList()
    }

    @Test fun compressesUhdHevcWithExtraSoundtrackAndSubtitlesUsingTheFirstAudio() = runBlocking {
        val output = edit(VideoOptions(COMPRESS, bitrateKbps = 640), fixture("phone-hevc.mp4"))
        val result = picture(output)
        sizes(result, 1920, 1080)
        assertEquals(4, result.times.size)
        assertTrue(result.audio)
        val tracks = mediaTracks(output, checkAudio = true)
        assertEquals(2, tracks.count)
        val (first, second) = toneAmplitudes(output)
        assertTrue("Expected 440 Hz first soundtrack: $first, $second", first > second * 8)
        assertColor(Color.RED, color(output, 500))
    }

    @Test fun compressionUsesTheSameMovingTrackForSettingsAndPictures() = runBlocking {
        val source = fixture("cover-two-angles.mp4")
        val selected = requireNotNull(readVideoSourceProperties(instrumentation.targetContext, Uri.fromFile(source)))
        assertEquals(64, selected.width)
        assertEquals(96, selected.height)
        val output = edit(VideoOptions(COMPRESS, bitrateKbps = 192), source)
        val result = picture(output)
        sizes(result, 64, 96)
        assertTrue(result.audio)
        assertEquals(2, mediaTracks(output, checkAudio = true).count)
        assertColor(Color.BLUE, color(output, 500))
    }

    @Test fun storyboardAndMetadataUseTheMovingPictureBehindACover() = runBlocking {
        val source = fixture("cover-two-angles.mp4")
        val processor = ToolboxVideoProcessor()
        val report = File(dir, "properties.txt")
        processor.process(METADATA_VIEW, source, report) {}
        assertTrue(report.readLines().containsAll(listOf("Width\t64", "Height\t96", "Audio\tyes")))
        val board = File(dir, "angles.png")
        processor.processInputs(VideoOptions(STORYBOARD, frameCount = 2, columns = 2), listOf(source), board) {}
        val sheet = requireNotNull(BitmapFactory.decodeFile(board.path))
        try {
            assertEquals(426, sheet.width)
            assertEquals(348, sheet.height)
            for (x in listOf(106, 319)) assertColor(Color.BLUE, sheet.getPixel(x, 160))
        } finally { sheet.recycle() }
        assertTrue(dir.listFiles().orEmpty().none { it.name.startsWith("storyboard-picture-") })
    }

    @Test fun trimSelectsTheRequestedIntervalAndSound() = runBlocking {
        val output = edit(VideoOptions(TRIM, startMs = 1100, endMs = 1700), chart)
        val result = picture(output)
        assertEquals(6, result.times.size)
        assertEquals(0L, result.times.first())
        assertTrue(result.audio)
        assertColor(Color.MAGENTA, color(output, 100))
    }

    @Test fun splitWritesOrderedPlayableClipsAtTheRequestedBoundaries() = runBlocking {
        val parts = unzip(edit(VideoOptions(SPLIT, splitMs = 600), chart))
        assertEquals(listOf("clip-0001.mp4","clip-0002.mp4","clip-0003.mp4","clip-0004.mp4"), parts.map { it.name })
        assertEquals(listOf(6,6,6,2), parts.map { picture(it).times.size })
        assertTrue(parts.all { picture(it).audio })
        assertColor(Color.RED, color(parts.first(), 100))
        assertColor(Color.MAGENTA, color(parts.last(), 100))
    }

    @Test fun mergePreservesOrderAndNormalizesDifferentDimensionsAndAudioLayouts() = runBlocking {
        val output = edit(VideoOptions(MERGE), chart, blue)
        val result = picture(output)
        sizes(result, 96, 64)
        assertEquals(35, result.times.size)
        assertTrue(result.audio)
        assertColor(Color.RED, color(output, 200))
        assertColor(Color.BLUE, color(output, 2400, 0.5, 0.5))
        assertColor(Color.BLACK, color(output, 2400, 0.03, 0.5))
    }

    @Test fun cropUsesTheRequestedSourceCoordinates() = runBlocking {
        val output = edit(VideoOptions(CROP, x = 48, y = 0, width = 48, height = 32), chart)
        sizes(picture(output), 48, 32)
        assertColor(Color.BLUE, color(output, 200))
    }

    @Test fun everyRotationAndFlipMovesTheCorrectPixels() = runBlocking {
        val targets = mapOf("clockwise" to Color.GREEN, "counterclockwise" to Color.BLUE, "180" to Color.YELLOW,
            "horizontal" to Color.BLUE, "vertical" to Color.GREEN)
        for ((mode, expected) in targets) {
            val output = edit(VideoOptions(ROTATE_FLIP, mode = mode), chart)
            if (mode.endsWith("clockwise")) sizes(picture(output), 64, 96) else sizes(picture(output), 96, 64)
            assertColor(expected, color(output, 200))
        }
    }

    @Test fun compressionProducesASmallerDecodableMotionClip() = runBlocking {
        val output = edit(VideoOptions(COMPRESS, bitrateKbps = 64), motion)
        assertTrue("Compressed ${output.length()}, source ${motion.length()}", output.length() < motion.length())
        sizes(picture(output), 320, 180)
        assertEquals(60, picture(output).times.size)
    }

    @Test fun twoTimesUpscaleDoublesFramesAndPreservesContentTimingAndAudio() = runBlocking {
        val result = edit(VideoOptions(UPSCALE), chart)
        val output = picture(result)
        sizes(output, 192, 128)
        assertEquals((0 until 20).map { it * 100_000L }, output.times)
        assertTrue(output.audio)
        assertColor(Color.RED, color(result, 200))
        assertColor(Color.MAGENTA, color(result, 1500))
        val silent = picture(edit(VideoOptions(UPSCALE), blue))
        assertFalse(silent.audio)
    }

    @Test fun upscaleMotionClipToFullHdKeepsAllFrames() = runBlocking<Unit> {
        val input = edit(VideoOptions(RESOLUTION, width = 960, height = 540), motion)
        val start = android.os.SystemClock.elapsedRealtime()
        val output = edit(VideoOptions(UPSCALE), input)
        val elapsed = android.os.SystemClock.elapsedRealtime() - start
        val result = picture(output)
        sizes(result, 1920, 1080)
        assertEquals(picture(input).times, result.times)
        android.util.Log.i("ToolboxUpscale", "960x540 to 1920x1080: ${result.times.size} frames in ${elapsed} ms")
    }

    @Test fun bitrateChangesTheSizeOfTheSameMotionSequence() = runBlocking {
        val low = edit(VideoOptions(BITRATE, bitrateKbps = 64), motion)
        val high = edit(VideoOptions(BITRATE, bitrateKbps = 1200), motion)
        assertTrue("Low ${low.length()}, high ${high.length()}", low.length() < high.length())
        assertEquals(picture(low), picture(high))
    }

    @Test fun conversionSupportsBothContainersAndReadingItsOwnOutput() = runBlocking {
        val mkv = edit(VideoOptions(CONVERT, mode = "mkv"), chart)
        assertEquals(listOf(0x1a,0x45,0xdf,0xa3), mkv.inputStream().use { s -> List(4) { s.read() } })
        val mp4 = edit(VideoOptions(CONVERT, mode = "mp4"), mkv)
        assertEquals("ftyp", mp4.inputStream().use { s -> s.skip(4); String(ByteArray(4).also { s.read(it) }) })
        val restored = picture(mp4)
        sizes(restored, 96, 64)
        assertTrue(restored.audio)
        assertColor(Color.RED, color(mp4, 200))
        assertColor(Color.MAGENTA, color(mp4, 1500))
    }

    @Test fun resolutionWritesExactEvenDimensions() = runBlocking {
        val output = edit(VideoOptions(RESOLUTION, width = 80, height = 80), chart)
        sizes(picture(output), 80, 80)
        assertColor(Color.RED, color(output, 200))
    }

    @Test fun frameRateResamplesPresentationTimes() = runBlocking {
        for (fps in listOf(5, 20)) {
            val output = edit(VideoOptions(FRAME_RATE, fps = fps), chart)
            val expected = List(fps * 2) { it * 1_000_000L / fps }
            assertEquals(expected, picture(output).times)
        }
    }

    @Test fun gifHasTheRequestedCanvasFrameCountAndDelays() = runBlocking {
        val output = edit(VideoOptions(GIF, width = 48, fps = 4), chart)
        val img = checkNotNull(BitmapFactory.decodeFile(output.path))
        try { assertEquals(48, img.width); assertEquals(32, img.height) } finally { img.recycle() }
        assertEquals(List(8) { 25 }, gifDelays(output))
    }

    @Test fun audioReplacementMixAndAddHaveTheRequestedTones() = runBlocking {
        val replace = edit(VideoOptions(AUDIO_TRACK, mode = "replace"), chart, tone)
        val mix = edit(VideoOptions(AUDIO_TRACK, mode = "mix"), chart, tone)
        val add = edit(VideoOptions(AUDIO_TRACK, mode = "replace"), blue, fixture("edit-tone.aac"))
        for (output in listOf(replace, add)) {
            val (original, supplied) = toneAmplitudes(output)
            assertTrue("440 Hz $original, 880 Hz $supplied", supplied > 0.01 && supplied > 5 * original)
        }
        val (original, supplied) = toneAmplitudes(mix)
        assertTrue("440 Hz $original, 880 Hz $supplied", original > 0.01 && supplied > 0.01 && original / supplied in 0.2..5.0)
        assertEquals(12, picture(add).times.size)
        assertColor(Color.BLUE, color(add, 200))
    }

    @Test fun speedMovesTheSceneTransitionAndChangesTheDurationWithAudio() = runBlocking {
        for (factor in listOf(0.5, 2.0)) {
            val output = edit(VideoOptions(SPEED, speed = factor), chart)
            val pic = picture(output)
            assertTrue(pic.audio)
            assertTrue("Frames ${pic.times.size}", abs(pic.times.size - 20 / factor) <= 1)
            assertColor(Color.RED, color(output, (250 / factor).toLong()))
            assertColor(Color.MAGENTA, color(output, (1500 / factor).toLong()))
        }
    }

    @Test fun editsKeepAnIntentionallyDelayedSoundtrackOnThePictureClock() = runBlocking {
        val delayed = fixture("edit-delay.mp4")
        val outputs = listOf(edit(VideoOptions(CONVERT), delayed),
            edit(VideoOptions(TRIM, startMs = 100, endMs = 1700), delayed),
            edit(VideoOptions(MERGE), delayed, blue))
        for (out in outputs) {
            val before = toneAmplitudes(out, startMs = 15).second
            val after = toneAmplitudes(out, startMs = 650).second
            assertTrue("${out.name}: early $before, late $after", before < 0.002 && after > 0.01)
        }
    }

    @Test fun frameArchiveContainsOrderedPngPictures() = runBlocking {
        val frames = unzip(edit(VideoOptions(FRAMES, width = 48, fps = 2), chart))
        assertEquals(listOf("frame-0001.png","frame-0002.png","frame-0003.png","frame-0004.png"), frames.map { it.name })
        frames.forEachIndexed { index, frame ->
            val img = checkNotNull(BitmapFactory.decodeFile(frame.path))
            try {
                assertEquals(48, img.width); assertEquals(32, img.height)
                assertColor(if (index < 2) Color.RED else Color.MAGENTA, img.getPixel(8, 8))
            } finally { img.recycle() }
        }
    }

    @Test fun watermarkChangesOnlyItsSelectedRectangle() = runBlocking {
        val png = File(dir, "mark.png")
        val mark = Bitmap.createBitmap(12, 12, Bitmap.Config.ARGB_8888)
        try {
            mark.eraseColor(Color.WHITE)
            png.outputStream().use { check(mark.compress(Bitmap.CompressFormat.PNG, 100, it)) }
        } finally { mark.recycle() }
        val output = edit(VideoOptions(WATERMARK, x = 8, y = 8), chart, png)
        assertTrue(picture(output).audio)
        assertColor(Color.WHITE, color(output, 200, 0.15, 0.22))
        assertColor(Color.RED, color(output, 200, 0.35, 0.36))
        assertColor(Color.WHITE, color(output, 1500, 0.15, 0.22))
    }

    @Test fun batchConversionPreservesInputOrderAndOptionalAudio() = runBlocking {
        val files = unzip(edit(VideoOptions(BATCH, mode = "mp4"), blue, chart))
        assertEquals(listOf("video-001.mp4","video-002.mp4"), files.map { it.name })
        sizes(picture(files[0]), 64, 96)
        assertFalse(picture(files[0]).audio)
        assertTrue(picture(files[1]).audio)
        assertColor(Color.BLUE, color(files[0], 250))
        assertColor(Color.RED, color(files[1], 250))
    }

    @Test fun montageUsesOnlyTheRequestedBeginningOfEachClip() = runBlocking {
        val output = edit(VideoOptions(MONTAGE, endMs = 500), chart, blue)
        assertEquals(10, picture(output).times.size)
        assertColor(Color.RED, color(output, 200))
        assertColor(Color.BLUE, color(output, 750, 0.5, 0.5))
    }

    @Test fun storyboardSamplesAcrossTheMovieInReadingOrderAndLabelsEveryCell() = runBlocking {
        val output = File(dir, "storyboard.png")
        val progress = mutableListOf<Int>()
        ToolboxVideoProcessor().processInputs(VideoOptions(STORYBOARD, frameCount = 4, columns = 3),
            listOf(chart), output) { progress += it }
        assertEquals(0, progress.first())
        assertEquals(100, progress.last())
        assertEquals(progress.sorted(), progress)
        val sheet = requireNotNull(BitmapFactory.decodeFile(output.path))
        try {
            assertEquals(960, sheet.width)
            assertEquals(482, sheet.height)
            val footers = mutableListOf<List<Int>>()
            for (index in 0 until 4) {
                val x = index % 3 * 320
                val y = index / 3 * 241
                assertColor(if (index < 2) Color.RED else Color.MAGENTA, sheet.getPixel(x + 75, y + 45))
                assertColor(if (index < 2) Color.RED else Color.MAGENTA, sheet.getPixel(x + 3, y + 45))
                val label = IntArray(150 * 28)
                sheet.getPixels(label, 0, 150, x, y + 213, 150, 28)
                assertTrue(label.count { Color.red(it) > 200 } > 20)
                footers += label.toList()
            }
            assertEquals(4, footers.distinct().size)
            assertEquals(Color.BLACK, sheet.getPixel(500, 300))
        } finally { sheet.recycle() }
    }

    private fun photo(name: String, width: Int, height: Int, color: Int, jpeg: Boolean = false) = File(dir, name).also { file ->
        val bitmap = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
        try {
            bitmap.eraseColor(color)
            file.outputStream().use {
                check(bitmap.compress(if (jpeg) Bitmap.CompressFormat.JPEG else Bitmap.CompressFormat.PNG, 95, it))
            }
        } finally { bitmap.recycle() }
    }

    @Test fun slideshowPreservesPhotoOrderOrientationAndEverySlidesFullDuration() = runBlocking {
        val red = photo("red.jpg", 64, 32, Color.RED, jpeg = true)
        android.media.ExifInterface(red.path).apply {
            setAttribute(android.media.ExifInterface.TAG_ORIENTATION, "6")
            saveAttributes()
        }
        val blue = photo("blue.png", 96, 48, Color.BLUE)
        val green = photo("green.png", 64, 64, Color.GREEN)
        val output = File(dir, "slideshow.mp4")
        val progress = mutableListOf<Int>()
        ToolboxVideoProcessor().processInputs(VideoOptions(SLIDESHOW, width = 96, height = 64, slideSeconds = 1),
            listOf(blue, red, green), output) { progress += it }
        assertEquals(0, progress.first())
        assertEquals(100, progress.last())
        assertEquals(progress.sorted(), progress)
        val pic = picture(output)
        sizes(pic, 96, 64)
        assertFalse(pic.audio)
        assertEquals(36, pic.times.size)
        pic.times.forEachIndexed { n, pts -> assertTrue(abs(pts - n * 1_000_000L / 12) <= 1) }
        assertEquals(3000L, inspectEditMovie(output).durationMs)
        for (ms in listOf(0L, 917L)) assertColor(Color.BLUE, color(output, ms, 0.5, 0.5))
        for (ms in listOf(1000L, 1917L)) assertColor(Color.RED, color(output, ms, 0.5, 0.5))
        for (ms in listOf(2000L, 2917L)) assertColor(Color.GREEN, color(output, ms, 0.5, 0.5))
        assertColor(Color.BLACK, color(output, 500, 0.5, 0.03))
        assertColor(Color.BLACK, color(output, 1500, 0.15, 0.5))
        assertColor(Color.RED, color(output, 1500, 0.5, 0.05))
    }

    @Test fun cancellingStoryboardsAndSlideshowsRemovesTheirPartialOutputsAndStagingFiles() = runBlocking {
        val photos = listOf(photo("one.png", 32, 32, Color.RED), photo("two.png", 48, 32, Color.BLUE))
        for ((op, sources) in listOf(STORYBOARD to listOf(chart), SLIDESHOW to photos)) {
            val before = requireNotNull(dir.list()).toSet()
            val output = File(dir, op.fileName)
            var cancelled = false
            try {
                ToolboxVideoProcessor().processInputs(VideoOptions(op, width = 96, height = 64), sources, output) {
                    if (it > 0) throw CancellationException("Cancel test export.")
                }
            } catch (_: CancellationException) { cancelled = true }
            assertTrue(cancelled)
            assertEquals(before, requireNotNull(dir.list()).toSet())
        }
    }

    @Test fun slideshowRejectsAnUnreadablePhotoWithoutPublishingOrLeavingPreparedSlides() = runBlocking {
        val valid = photo("first.png", 64, 32, Color.RED)
        val invalid = File(dir, "broken.png").apply { writeText("No image data") }
        val before = requireNotNull(dir.list()).toSet()
        val outcome = runCatching {
            ToolboxVideoProcessor().processInputs(VideoOptions(SLIDESHOW, width = 96, height = 64),
                listOf(valid, invalid), File(dir, "slide.mp4")) {}
        }
        assertTrue(outcome.isFailure)
        assertEquals(before, requireNotNull(dir.list()).toSet())
    }

    @Test fun cancellationAndInvalidCropLeaveNoPartialOutputOrStagingDirectory() = runBlocking {
        val result = File(dir, "out")
        val canceled = runCatching { processVideoEdit(VideoOptions(BATCH), listOf(chart, blue), result) {
            if (it >= 40) throw CancellationException("Stop")
        } }.exceptionOrNull()
        assertTrue(canceled is CancellationException)
        assertFalse(result.exists())
        val badCrop = runCatching { processVideoEdit(VideoOptions(CROP, x = 96, width = 4, height = 4), listOf(chart), result) {} }
        assertTrue(badCrop.isFailure)
        assertFalse(result.exists())
        assertFalse(dir.listFiles().orEmpty().any { it.isDirectory })
    }
}
