package dev.toolbox.feature.video

import android.media.MediaExtractor
import android.media.MediaFormat
import android.media.MediaMetadataRetriever
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.arthenica.ffmpegkit.FFmpegKitConfig
import com.arthenica.ffmpegkit.FFmpegSession
import com.arthenica.ffmpegkit.LogRedirectionStrategy
import com.arthenica.ffmpegkit.ReturnCode
import dev.toolbox.core.processing.VideoOperation
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.*
import org.junit.Assume.assumeTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File
import java.nio.ByteBuffer
import java.security.MessageDigest
import java.util.UUID

@RunWith(AndroidJUnit4::class)
class LocalVideoProcessorTest {
    private val instrumentation = InstrumentationRegistry.getInstrumentation()
    private val dir = File(instrumentation.targetContext.cacheDir, UUID.randomUUID().toString())
    private val processor = LocalVideoProcessor()

    @Before fun setUp() {
        assumeTrue(videoUnavailableReason() == null)
        check(dir.mkdirs())
    }

    @After fun tearDown() {
        dir.deleteRecursively()
    }

    private fun fixture(name: String = "tone-chart.mp4") = File(dir, name).also { file ->
        instrumentation.context.assets.open(name).use { src -> file.outputStream().use { src.copyTo(it) } }
    }

    // The platform extractor independently checks the bytes and timing written by FFmpeg.
    private data class Packet(val relativeTime: Long, val flags: Int, val hash: List<Byte>)
    private fun packets(file: File): Map<String, List<Packet>> {
        val extractor = MediaExtractor()
        val buffer = ByteBuffer.allocate(64 * 1024)
        val digest = MessageDigest.getInstance("SHA-256")
        try {
            file.inputStream().use { extractor.setDataSource(it.fd) }
            return (0 until extractor.trackCount).associate { track ->
                val mime = checkNotNull(extractor.getTrackFormat(track).getString(MediaFormat.KEY_MIME))
                extractor.selectTrack(track)
                extractor.seekTo(0, MediaExtractor.SEEK_TO_PREVIOUS_SYNC)
                val first = extractor.sampleTime
                val samples = buildList {
                    while (extractor.sampleTrackIndex != -1) {
                        buffer.clear()
                        val size = extractor.readSampleData(buffer, 0)
                        check(size in 1..buffer.capacity())
                        buffer.position(0)
                        buffer.limit(size)
                        digest.update(buffer)
                        add(Packet(extractor.sampleTime - first, extractor.sampleFlags, digest.digest().toList()))
                        extractor.advance()
                    }
                }
                extractor.unselectTrack(track)
                mime to samples
            }
        } finally {
            extractor.release()
        }
    }

    private fun rotation(file: File): String? {
        val meta = MediaMetadataRetriever()
        try {
            file.inputStream().use { meta.setDataSource(it.fd) }
            return meta.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_ROTATION)
        } finally {
            meta.release()
        }
    }

    @Test fun mutePreservesEveryVideoPacketTimingAndDisplayRotation() = runBlocking {
        val source = fixture()
        val output = File(dir, "output with spaces")
        val before = packets(source)
        assertEquals(listOf("audio/mp4a-latm", "video/avc"), before.keys.toList())
        assertTrue(before.getValue("video/avc").size >= 5)
        val progress = mutableListOf<Int>()
        processor.process(VideoOperation.MUTE, source, output) { progress.add(it) }
        assertEquals(mapOf("video/avc" to before.getValue("video/avc")), packets(output))
        assertNotEquals("0", rotation(source))
        assertNotNull(rotation(source))
        assertEquals(rotation(source), rotation(output))
        assertEquals(0, progress.first())
        assertEquals(100, progress.last())
        assertEquals(progress.distinct().sorted(), progress)
    }

    @Test fun extractsOnlyTheOriginalAacPacketsAndTimingToM4a() = runBlocking {
        val source = fixture()
        val expected = packets(source).getValue("audio/mp4a-latm")
        assertTrue(expected.size > 8)
        val output = File(dir, "result.m4a")
        processor.process(VideoOperation.EXTRACT_AUDIO, source, output) {}
        assertEquals(mapOf("audio/mp4a-latm" to expected), packets(output))
        assertEquals("M4A ", output.inputStream().use { it.readNBytesCompat(12) }.copyOfRange(8, 12).toString(Charsets.US_ASCII))
    }

    @Test fun rejectsMissingAudioTruncationAndUnsupportedVideoBeforePublication() = runBlocking {
        val src = fixture()
        val muted = File(dir, "muted.mp4")
        processor.process(VideoOperation.MUTE, src, muted) {}
        val broken = File(dir, "broken").apply { writeBytes(src.readBytes().copyOf(src.length().toInt() - 4)) }
        val badHeader = File(dir, "not-mp4").apply { writeText("plain text, not a video") }
        val result = File(dir, "result")
        for (input in listOf(muted, broken, badHeader, fixture("mpeg4-visual.mp4"))) {
            val failure = runCatching { processor.process(VideoOperation.EXTRACT_AUDIO, input, result) {} }.exceptionOrNull()
            assertNotNull(input.name, failure)
            assertFalse(result.exists())
        }
    }

    @Test fun enforcesSizeAndProtectsSourceAndExistingOutput() = runBlocking {
        val source = fixture()
        val original = source.readBytes()
        val protected = File(dir, "protected").apply { writeText("keep") }
        for (result in listOf(source, protected)) {
            assertTrue(runCatching { processor.process(VideoOperation.MUTE, source, result) {} }.isFailure)
        }
        assertArrayEquals(original, source.readBytes())
        assertEquals("keep", protected.readText())
        val large = File(dir, "large")
        // A large file still needs valid MP4 content.
        java.io.RandomAccessFile(large, "rw").use { it.setLength(300L * 1024 * 1024) }
        val result = File(dir, "result")
        assertTrue(runCatching { processor.process(VideoOperation.MUTE, large, result) {} }.isFailure)
        assertFalse(result.exists())
    }

    @Test fun mutesAnMp4WithAnExtendedSizeBoxAboveFourGiB() = runBlocking {
        val source = fixture()
        java.io.RandomAccessFile(source, "rw").use { file ->
            val padding = (1L shl 32) + 128
            val start = file.length()
            file.seek(start)
            file.writeInt(1)
            file.writeBytes("free")
            file.writeLong(padding)
            file.setLength(start + padding)
        }
        val output = File(dir, "large-source-muted.mp4")
        processor.process(VideoOperation.MUTE, source, output) {}
        assertTrue(output.length() in 1..1024L * 1024)
        val inspector = MediaExtractor()
        try {
            inspector.setDataSource(output.path)
            assertEquals(1, inspector.trackCount)
            assertEquals("video/avc", inspector.getTrackFormat(0).getString(MediaFormat.KEY_MIME))
        } finally { inspector.release() }
    }

    @Test fun cancellationAtFinalProgressDiscardsTheStagedMedia() = runBlocking {
        val source = fixture()
        val original = source.readBytes()
        val result = File(dir, "result")
        val failure = runCatching {
            processor.process(VideoOperation.MUTE, source, result) { if (it == 100) throw CancellationException() }
        }.exceptionOrNull()
        assertTrue(failure is CancellationException)
        assertFalse(result.exists())
        assertArrayEquals(original, source.readBytes())
    }

    @Test fun bundledFfmpegAdvertisesTheRequiredContainersAndCopies() {
        fun list(option: String): String {
            val listing = FFmpegSession.create(arrayOf("-hide_banner", option), null, null, null,
                LogRedirectionStrategy.NEVER_PRINT_LOGS)
            FFmpegKitConfig.ffmpegExecute(listing)
            assertTrue(option, ReturnCode.isSuccess(listing.returnCode))
            return listing.getAllLogsAsString(3000)
        }
        val lists = listOf("-decoders", "-encoders", "-demuxers", "-muxers").associateWith(::list)
        assertTrue(lists.getValue("-decoders").contains("h264"))
        assertTrue(lists.getValue("-decoders").contains("aac"))
        assertTrue(lists.getValue("-demuxers").contains("mov,mp4"))
        assertTrue(lists.getValue("-muxers").contains("ipod"))
        assertTrue(lists.getValue("-muxers").contains("mp4"))
        val version = FFmpegKitConfig.getFFmpegVersion()
        assertTrue("FFmpeg $version", version.contains("8.1.3"))
        File(instrumentation.targetContext.filesDir, "ffmpeg-capabilities.txt").bufferedWriter().use { out ->
            out.appendLine("FFmpeg $version")
            for ((name, listing) in lists) {
                out.appendLine(name)
                out.appendLine(listing.trim())
            }
        }
    }

    private fun java.io.InputStream.readNBytesCompat(count: Int): ByteArray =
        ByteArray(count).also { java.io.DataInputStream(this).readFully(it) }
}
