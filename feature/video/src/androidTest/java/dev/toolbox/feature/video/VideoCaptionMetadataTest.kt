package dev.toolbox.feature.video

import android.graphics.Color
import android.media.MediaExtractor
import android.media.MediaMetadataRetriever
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import dev.toolbox.core.processing.VideoOperation.*
import dev.toolbox.core.processing.VideoOptions
import java.io.File
import java.nio.ByteBuffer
import java.nio.file.Files
import java.security.MessageDigest
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class VideoCaptionMetadataTest {
    private val device = InstrumentationRegistry.getInstrumentation()
    private val dir = Files.createTempDirectory(device.targetContext.cacheDir.toPath(), "tags-cues-").toFile()
    private val engine = ToolboxVideoProcessor()
    private fun fixture(name: String) = File(dir, name).also { file ->
        device.context.assets.open(name).use { source -> file.outputStream().use(source::copyTo) }
    }
    @After fun clean() { dir.deleteRecursively() }

    private fun samples(file: File): List<List<Pair<Long, List<Byte>>>> {
        val tracks = MediaExtractor()
        try {
            file.inputStream().use { tracks.setDataSource(it.fd) }
            return (0 until tracks.trackCount).map { index ->
                tracks.selectTrack(index)
                tracks.seekTo(0, MediaExtractor.SEEK_TO_PREVIOUS_SYNC)
                val buffer = ByteBuffer.allocate(128 * 1024)
                val result = buildList {
                    while (tracks.sampleTrackIndex == index) {
                        buffer.clear()
                        val n = tracks.readSampleData(buffer, 0)
                        add(tracks.sampleTime to MessageDigest.getInstance("SHA-256").digest(buffer.array().copyOf(n)).toList())
                        tracks.advance()
                    }
                }
                tracks.unselectTrack(index)
                result
            }
        } finally { tracks.release() }
    }

    @Test fun metadataEditAndViewPreserveSamplesAndSupportSettingAndClearing() = runBlocking {
        for (name in listOf("tone-chart.mp4", "edit-chart.mp4")) {
            val input = fixture(name)
            val original = input.readBytes()
            val tagged = File(dir, "tags-$name")
            val cleared = File(dir, "clear-$name")
            val report = File(dir, "report-$name.txt")
            engine.processInputs(VideoOptions(METADATA_EDIT, text="title=東京\nartist=Test"), listOf(input), tagged) {}
            engine.process(METADATA_VIEW, tagged, report) {}
            assertTrue(report.readText().contains("title\t東京"))
            assertTrue(report.readText().contains("artist\tTest"))
            assertTrue(report.readText().contains("Width\t"))
            assertEquals(samples(input), samples(tagged))
            assertArrayEquals(original, input.readBytes())
            engine.processInputs(VideoOptions(METADATA_EDIT, text="title="), listOf(tagged), cleared) {}
            report.delete()
            engine.process(METADATA_VIEW, cleared, report) {}
            assertFalse(report.readText().contains("title\t"))
            assertTrue(report.readText().contains("artist\tTest"))
            assertEquals(samples(input), samples(cleared))
        }
    }

    private fun whitePixels(file: File, ms: Int): Int {
        val reader = MediaMetadataRetriever()
        try {
            file.inputStream().use { reader.setDataSource(it.fd) }
            val image = requireNotNull(reader.getFrameAtTime(ms*1000L, MediaMetadataRetriever.OPTION_CLOSEST))
            try {
                return (image.height/2 until image.height).sumOf { y ->
                    (0 until image.width).count { x ->
                        val color = image.getPixel(x,y)
                        minOf(Color.red(color),Color.green(color),Color.blue(color)) > 170
                    }
                }
            } finally { image.recycle() }
        } finally { reader.release() }
    }

    @Test fun burnSrtAndWebVttPaintsGlyphsOnlyWithinTheCue() = runBlocking {
        val source = fixture("edit-blue.mp4")
        for ((extension, text) in listOf("srt" to "1\n00:00:00,250 --> 00:00:00,750\nHI",
            "vtt" to "WEBVTT\n\n00:00.250 --> 00:00.750\nHI")) {
            val sub = File(dir, "sample.$extension").apply { writeText(text) }
            val movie = File(dir, "$extension.mp4")
            engine.processInputs(VideoOptions(BURN), listOf(source,sub), movie) {}
            assertEquals(0, whitePixels(movie,0))
            assertTrue("Missing cue at 500 ms", whitePixels(movie,500) > 2)
            assertEquals(0, whitePixels(movie,900))
        }
    }

    @Test fun invalidCaptionsAndTagsLeaveSourceAndDestinationIntact() = runBlocking {
        val source = fixture("edit-chart.mp4")
        val original = source.readBytes()
        val output = File(dir,"result.mp4")
        val bad = File(dir,"bad.srt").apply { writeText("1\n00:00:04,000 --> 00:00:08,000\nLate") }
        assertTrue(runCatching { engine.processInputs(VideoOptions(BURN),listOf(source,bad),output) {} }.isFailure)
        assertFalse(output.exists())
        assertTrue(runCatching { engine.processInputs(VideoOptions(METADATA_EDIT,text="title=a\ntitle=b"),listOf(source),output) {} }.isFailure)
        assertFalse(output.exists())
        assertArrayEquals(original, source.readBytes())
    }
}
