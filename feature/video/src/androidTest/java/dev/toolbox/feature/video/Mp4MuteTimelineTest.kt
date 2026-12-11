package dev.toolbox.feature.video

import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import dev.toolbox.core.processing.VideoOperation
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
class Mp4MuteTimelineTest {
    private val instrumentation = InstrumentationRegistry.getInstrumentation()
    private val dir = File(instrumentation.targetContext.cacheDir, UUID.randomUUID().toString())

    @Before fun prepare() { assumeTrue(videoUnavailableReason() == null); check(dir.mkdirs()) }
    @After fun cleanup() { dir.deleteRecursively() }

    private fun fixture(name: String = "tone-chart.mp4") = File(dir, name).also { out ->
        instrumentation.context.assets.open(name).use { input -> out.outputStream().use { input.copyTo(it) } }
    }

    // Independent small-fixture reader. Resolve actual sample offsets from stsc/stco/stsz and
    // expand timing runs per sample to compare presentation in both time domains.
    private class Box(val bytes: ByteArray, val p: Int, val end: Int) {
        fun int(n: Int) = ByteBuffer.wrap(bytes, p + n, 4).int
        fun long(n: Int) = ByteBuffer.wrap(bytes, p + n, 8).long
        fun put(n: Int, value: Int) { ByteBuffer.wrap(bytes, p + n, 4).putInt(value) }
        fun four(n: Int) = String(bytes, p + n, 4, Charsets.US_ASCII)
        fun all(type: String): List<Box> = buildList {
            var i = p
            while (i < end) {
                val size = ByteBuffer.wrap(bytes, i, 4).int
                val header = if (size == 1) 16 else 8
                val len = if (size == 1) ByteBuffer.wrap(bytes, i + 8, 8).long.toInt() else size
                check(len >= header && len <= end - i)
                if (String(bytes, i + 4, 4, Charsets.US_ASCII) == type) add(Box(bytes, i + header, i + len))
                i += len
            }
        }
        fun one(type: String) = all(type).single()
        fun runs(): List<Int> = buildList {
            repeat(int(4)) { index ->
                val count = int(8 + index * 8)
                check(count in 1..1000)
                repeat(count) { add(int(12 + index * 8)) }
            }
        }
    }

    private class Video(val data: ByteArray, trackId: Int? = null) {
        val moov = Box(data, 0, data.size).one("moov")
        val trak = moov.all("trak").single {
            it.one("mdia").one("hdlr").four(8) == "vide" &&
                (trackId == null || it.one("tkhd").int(12) == trackId)
        }
        val mdia = trak.one("mdia")
        val table = mdia.one("minf").one("stbl")
        val edits = trak.all("edts").singleOrNull()?.one("elst")
        private fun Box.wide() = (int(0) ushr 24) == 1
        fun duration() = trak.one("tkhd").let { if (it.wide()) it.long(28) else it.int(20).toLong() }
        private fun Box.scale() = int(if (wide()) 20 else 12)
        private fun Box.ticks() = if (wide()) long(24) else int(16).toLong()
        private fun digests(): List<List<Byte>> {
            val wide = table.all("co64").singleOrNull()
            val chunks = wide ?: table.one("stco")
            val stsc = table.one("stsc")
            val stsz = table.one("stsz")
            return buildList {
                var run = 0
                repeat(chunks.int(4)) { chunk ->
                    if (run + 1 < stsc.int(4) && stsc.int(8 + 12 * (run + 1)) == chunk + 1) run++
                    var offset = wide?.long(8 + chunk * 8)?.toInt() ?: chunks.int(8 + chunk * 4)
                    repeat(stsc.int(12 + run * 12)) {
                        val length = stsz.int(4).takeUnless { it == 0 } ?: stsz.int(12 + size * 4)
                        val hash = MessageDigest.getInstance("SHA-256")
                        hash.update(data, offset, length)
                        add(hash.digest().toList())
                        offset += length
                    }
                }
                check(size == stsz.int(8))
            }
        }
        fun assertSamePresentation(export: Video) {
            val srcClock = mdia.one("mdhd")
            val dstClock = export.mdia.one("mdhd")
            assertEquals(moov.one("mvhd").scale(), export.moov.one("mvhd").scale())
            assertEquals(duration(), export.duration())
            assertEquals(duration(), export.moov.one("mvhd").ticks())
            assertEquals(srcClock.scale(), dstClock.scale())
            assertEquals(srcClock.ticks(), dstClock.ticks())
            fun editBytes(box: Box?) = box?.let { it.bytes.copyOfRange(it.p, it.end).toList() }
            assertEquals(editBytes(edits), editBytes(export.edits))
            val times = table.one("stts").runs()
            assertEquals(times, export.table.one("stts").runs())
            assertEquals(table.all("ctts").singleOrNull()?.runs(), export.table.all("ctts").singleOrNull()?.runs())
            assertEquals(digests(), export.digests())
            assertEquals(1, export.moov.all("trak").size)
        }
    }

    private suspend fun verify(input: File, trackId: Int? = null): Video {
        val output = File(dir, "result-${UUID.randomUUID()}.mp4")
        LocalVideoProcessor().process(VideoOperation.MUTE, input, output) {}
        val result = Video(output.readBytes())
        Video(input.readBytes(), trackId).assertSamePresentation(result)
        return result
    }

    @Test fun keepsDeclaredDurationAndSampleDeltasWhenHeadersDiffer() = runBlocking {
        val input = fixture()
        val original = Video(input.readBytes())
        assertNull(original.table.all("ctts").singleOrNull())
        for (ticks in listOf(9584, 10240)) {
            original.mdia.one("mdhd").put(16, ticks)
            input.writeBytes(original.data)
            assertEquals(ticks, verify(input).mdia.one("mdhd").int(16))
        }
    }

    @Test fun muteKeepsTheMovingTrackAfterACoverAndDropsTheOtherAngle() = runBlocking {
        verify(fixture("cover-two-angles.mp4"), trackId = 2)
        Unit
    }

    @Test fun preservesLeadingEmptyEditAndLastSampleInBothClocks() = runBlocking {
        val result = verify(fixture())
        assertEquals(1000L, result.duration())
        assertEquals(63, result.edits!!.int(8))
        assertEquals(-1, result.edits.int(12))
        assertEquals(937, result.edits.int(20))
        assertEquals(0, result.edits.int(24))
        assertEquals(9585, result.mdia.one("mdhd").int(16))
        assertEquals(1393, result.table.one("stts").runs().last())
    }

    @Test fun muteCopiesHevcWithTwoSoundtracksAndSubtitlesAndMpeg4VisualExactly() = runBlocking {
        val movie = verify(fixture("phone-hevc.mp4"))
        assertEquals("hvc1", movie.table.one("stsd").four(12))
        assertEquals(1000, movie.duration())
        assertEquals("mp4v", verify(fixture("mpeg4-visual.mp4")).table.one("stsd").four(12))
    }

    @Test fun mutePreservesDecoderDescriptionSwitchesAndTheirChunkMapping() = runBlocking {
        val input = fixture("phone-switch.mp4")
        val source = Video(input.readBytes())
        val result = verify(input)
        for (name in listOf("stsd", "stsc")) {
            val before = source.table.one(name)
            val after = result.table.one(name)
            assertArrayEquals(before.bytes.copyOfRange(before.p, before.end), after.bytes.copyOfRange(after.p, after.end))
        }
        assertEquals(2, result.table.one("stsd").int(4))
        assertEquals(2, result.table.one("stsc").int(28)) // final run actually uses description 2
    }

    @Test fun changingDescriptionTracksRejectInvalidChunkOffsetsAndLeaveNoOutput() = runBlocking {
        val input = fixture("phone-switch.mp4")
        val data = Video(input.readBytes())
        data.table.one("stco").put(8, 8) // ftyp, outside any mdat payload
        input.writeBytes(data.data)
        val output = File(dir, "bad.mp4")
        assertTrue(runCatching { LocalVideoProcessor().process(VideoOperation.MUTE, input, output) {} }.isFailure)
        assertFalse(output.exists())
    }

    @Test fun preservesInteriorTrimAndKeepsAllStoredVideoSamples() = runBlocking {
        val source = fixture()
        val modified = Video(source.readBytes())
        modified.trak.one("tkhd").put(20, 800)
        modified.edits!!.put(20, 737) // 63 ms of empty presentation + 737 ms of video
        modified.edits.put(24, 1024) // start 100 ms into the stored video track
        source.writeBytes(modified.data)
        val result = verify(source)
        assertEquals(800L, result.duration())
        assertEquals(1024, result.edits!!.int(24))
    }

    @Test fun preservesVariableDurationsAndSignedCompositionOffsetsWithoutEdits() = runBlocking {
        val result = verify(fixture("reordered-vfr.mp4"))
        assertNull(result.edits)
        assertTrue(result.table.one("stts").runs().distinct().size > 1)
        val composition = result.table.one("ctts")
        assertEquals(1, composition.int(0) ushr 24)
        assertTrue(composition.runs().any { it < 0 })
        assertEquals(90_000, result.mdia.one("mdhd").int(12))
        assertEquals(60_000, result.moov.one("mvhd").int(12))
    }

    @Test fun preservesVersionOneEditsAndPromotesTheExportClockBeyondFourBillionTicks() = runBlocking {
        val source = fixture("wide-clock.mp4")
        assertEquals(5936L, mp4Picture(source)?.presentationMs)
        val result = verify(source)
        assertEquals(5_936_035_156L, result.duration())
        assertEquals(1, result.moov.one("mvhd").int(0) ushr 24)
        assertEquals(1_000_000_000, result.moov.one("mvhd").int(20))
        assertEquals(5_000_000_000L, result.edits!!.long(8))
        assertEquals(-1L, result.edits.long(16))
    }

    @Test fun invalidOrUnsupportedTimelinesLeaveNoResult() = runBlocking {
        val source = fixture()
        val original = source.readBytes()
        val corruptions: List<(Video) -> Unit> = listOf(
            { it.edits!!.put(16, 0x20000) },  // accelerated playback
            { it.edits!!.put(8, 64) },        // edit sum disagrees with track duration
            { it.edits!!.put(24, Int.MAX_VALUE) }, // trim begins outside the media
            { it.table.one("stts").put(8, 55) },  // more timing entries than samples
            { it.table.one("stsz").put(8, Int.MAX_VALUE) }, // oversized sample table
            { it.mdia.one("mdhd").put(12, 0) },
        )
        val out = File(dir, "result.mp4")
        for (corrupt in corruptions) {
            val video = Video(original.clone())
            corrupt(video)
            source.writeBytes(video.data)
            val failure = runCatching { LocalVideoProcessor().process(VideoOperation.MUTE, source, out) {} }
            assertTrue(failure.isFailure)
            assertFalse(out.exists())
            assertArrayEquals(video.data, source.readBytes())
        }
        source.writeBytes(original + byteArrayOf(0, 0, 0, 8) + "moof".toByteArray())
        assertTrue(runCatching { LocalVideoProcessor().process(VideoOperation.MUTE, source, out) {} }.isFailure)
        assertFalse(out.exists())
    }
}
