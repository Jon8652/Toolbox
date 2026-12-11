package dev.toolbox.feature.audio

import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import dev.toolbox.core.media.nativeMediaUnavailableReason
import dev.toolbox.core.processing.ConvertOperation.*
import dev.toolbox.core.processing.ConvertOptions
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.file.Files
import kotlin.math.abs
import kotlin.math.pow
import kotlin.math.roundToInt
import dev.toolbox.core.processing.AudioSettings
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.*
import org.junit.Assume.assumeTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class AudioFileProcessorTest {
    private val device = InstrumentationRegistry.getInstrumentation()
    private val dir = Files.createTempDirectory(device.targetContext.cacheDir.toPath(), "audio-suite-").toFile()
    private val processor = AudioFileProcessor()
    private fun fixture(ext: String) = File(dir, "source.$ext").also { file ->
        device.context.assets.open("levels.$ext").use { input -> file.outputStream().use(input::copyTo) }
    }
    @Before fun available() { assumeTrue(nativeMediaUnavailableReason() == null) }
    @After fun clear() { dir.deleteRecursively() }

    private data class Pcm(val rate: Int, val channels: Int, val samples: ShortArray) {
        val frames get() = samples.size / channels
        fun peak(first: Int, end: Int) = (first until end).maxOf { abs(samples[it*channels].toInt()) }
        fun positiveCrossings(from: Double, to: Double): Int = ((from*rate).toInt()+1 until (to*rate).toInt()).count {
            samples[(it-1)*channels] < 0 && samples[it*channels] >= 0
        }
    }

    private fun readWav(file: File): Pcm {
        val bytes = file.readBytes()
        val header = ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN)
        assertEquals("RIFF", String(bytes,0,4,Charsets.US_ASCII))
        assertEquals("WAVE", String(bytes,8,4,Charsets.US_ASCII))
        var pos = 12
        var rate = 0
        var channels = 0
        while (pos+8 <= bytes.size) {
            val length = header.getInt(pos+4)
            val start = pos+8
            require(length in 0..bytes.size-start)
            when (String(bytes, pos, 4, Charsets.US_ASCII)) {
                "fmt " -> {
                    channels = header.getShort(start+2).toInt()
                    rate = header.getInt(start+4)
                    assertEquals(16,header.getShort(start+14).toInt())
                }
                "data" -> {
                    assertTrue(rate > 0 && channels > 0)
                    return Pcm(rate,channels,ShortArray(length/2) { header.getShort(start+2*it) })
                }
            }
            pos = start+length+(length and 1)
        }
        error("Missing PCM samples.")
    }

    private fun checkTones(pcm: Pcm) {
        assertTrue("unexpected duration ${pcm.frames} frames at ${pcm.rate} Hz", pcm.frames.toDouble()/pcm.rate in 0.97..1.12)
        assertTrue("missing 440 Hz section",pcm.positiveCrossings(.2,.4) in 84..92)
        assertTrue("missing 880 Hz section",pcm.positiveCrossings(.70,.90) in 172..180)
        assertTrue(pcm.peak((.2*pcm.rate).toInt(),(.4*pcm.rate).toInt()) in 1400..5300)
        assertTrue(pcm.peak((.7*pcm.rate).toInt(),(.9*pcm.rate).toInt()) in 4500..12500)
    }

    private fun checkInput(ext: String) = runBlocking {
        val input = fixture(ext)
        val before = input.readBytes()
        val out = File(dir, "out.wav")
        val progress = mutableListOf<Int>()
        processor.process(ConvertOptions(AUDIO_FORMAT),input,out) { progress += it }
        assertEquals(100,progress.last())
        assertTrue(progress.zipWithNext().all { (a,b) -> a <= b })
        val pcm = readWav(out)
        assertEquals(32000,pcm.rate)
        assertEquals(1,pcm.channels)
        checkTones(pcm)
        assertArrayEquals(before,input.readBytes())
    }

    @Test fun mp3ToPcm() = checkInput("mp3")
    @Test fun flacToPcm() = checkInput("flac")
    @Test fun adtsAacToPcm() = checkInput("aac")
    @Test fun m4aToPcm() = checkInput("m4a")
    @Test fun vorbisToPcm() = checkInput("ogg")
    @Test fun pcmToPcm() = checkInput("wav")

    private fun checkOutput(format: String, rate: Int, channels: Int) = runBlocking {
        val out = File(dir, "out.$format")
        processor.process(ConvertOptions(AUDIO_FORMAT, audioFormat = format),fixture("wav"),out) {}
        val result = out.readBytes()
        when (format) {
            "flac" -> assertEquals("fLaC",String(result,0,4,Charsets.US_ASCII))
            "m4a" -> assertEquals("ftypM4A ",String(result,4,8,Charsets.US_ASCII))
            "ogg" -> assertEquals("OggS",String(result,0,4,Charsets.US_ASCII))
        }
        val decoded = File(dir,"decoded.wav")
        processor.process(ConvertOptions(AUDIO_FORMAT),out,decoded) {}
        val pcm = readWav(decoded)
        assertEquals(rate,pcm.rate)
        assertEquals(channels,pcm.channels)
        checkTones(pcm)
        if (format == "flac") assertArrayEquals(readWav(fixture("wav")).samples,pcm.samples)
    }

    @Test fun encodeFlacLosslessFor16BitPcm() = checkOutput("flac",32000,1)
    @Test fun encodeAacInAnM4aContainer() = checkOutput("m4a",48000,1)
    @Test fun encodeStereoOggVorbis() = checkOutput("ogg",48000,2)

    @Test fun trimExportsTheExactSelectedSamples() = runBlocking {
        val input = fixture("wav")
        val out = File(dir,"trim.wav")
        processor.process(ConvertOptions(AUDIO_TRIM,startMs=600,endMs=850),input,out) {}
        val source = readWav(input)
        val clip = readWav(out)
        assertEquals(8000,clip.frames)
        assertArrayEquals(source.samples.copyOfRange(19200,27200),clip.samples)
    }

    @Test fun normalizeUsesOneGainForTheEntireTrackAndPreservesSilence() = runBlocking {
        val input = fixture("wav")
        val out = File(dir,"normal.wav")
        processor.process(ConvertOptions(AUDIO_NORMALIZE),input,out) {}
        val pcm = readWav(out)
        assertEquals(32000,pcm.frames)
        assertTrue(pcm.peak(0,16000) in 9732..9738)
        assertTrue(pcm.peak(16000,32000) in 29201..29208)
        val silent = File(dir, "silence.wav").apply {
            val bytes = input.readBytes()
            bytes.fill(0,44,bytes.size) // Python wave's canonical 44-byte header.
            writeBytes(bytes)
        }
        val silenceOut = File(dir,"silence-normal.wav")
        processor.process(ConvertOptions(AUDIO_NORMALIZE),silent,silenceOut) {}
        assertTrue(readWav(silenceOut).samples.all { it == 0.toShort() })
    }

    @Test fun rejectsWrongInputsInvalidRangesAndExistingDestinations() = runBlocking {
        val source = fixture("wav")
        val out = File(dir, "out.wav")
        val tooLong = ConvertOptions(AUDIO_TRIM, startMs=500,endMs=1001)
        assertTrue(runCatching { processor.process(tooLong,source,out) {} }.isFailure)
        assertFalse(out.exists())
        val playlist = File(dir,"input").apply { writeText("#EXTM3U\nfile:///nowhere") }
        assertTrue(runCatching { processor.process(ConvertOptions(AUDIO_FORMAT),playlist,out) {} }.isFailure)
        assertFalse(out.exists())
        val video = File(dir,"chart.mp4").apply {
            device.context.assets.open("chart.mp4").use { input -> outputStream().use(input::copyTo) }
        }
        assertTrue(runCatching { processor.process(ConvertOptions(AUDIO_FORMAT),video,out) {} }.isFailure)
        out.writeText("keep me")
        assertTrue(runCatching { processor.process(ConvertOptions(AUDIO_FORMAT),source,out) {} }.isFailure)
        assertEquals("keep me",out.readText())
        assertTrue(runCatching { processor.process(ConvertOptions(AUDIO_FORMAT),source,source) {} }.isFailure)
    }

    @Test fun cancellationRemovesPrivatePcmAndPartialExport() = runBlocking {
        val input = fixture("wav")
        for (at in listOf(50,100)) {
            val out = File(dir,"cancel-$at.wav")
            val failure = runCatching { processor.process(ConvertOptions(AUDIO_NORMALIZE),input,out) {
                if (it >= at) throw CancellationException("cancel")
            } }.exceptionOrNull()
            assertTrue(failure is CancellationException)
            assertArrayEquals(arrayOf(input.name),dir.list())
        }
    }
    private fun toneData(name: String, rate: Int = 32_000, channels: Int = 1, frames: Int, value: (Int, Int) -> Int): File {
        val data = ByteBuffer.allocate(44 + frames * channels * 2).order(ByteOrder.LITTLE_ENDIAN)
        fun ascii(s: String) { data.put(s.toByteArray(Charsets.US_ASCII)) }
        ascii("RIFF")
        data.putInt(data.capacity() - 8)
        ascii("WAVEfmt ")
        data.putInt(16)
        data.putShort(1)
        data.putShort(channels.toShort())
        data.putInt(rate)
        data.putInt(rate * channels * 2)
        data.putShort((channels * 2).toShort())
        data.putShort(16)
        ascii("data")
        data.putInt(frames * channels * 2)
        repeat(frames) { frame -> repeat(channels) { channel -> data.putShort(value(frame, channel).toShort()) } }
        return File(dir, "$name.wav").also { it.writeBytes(data.array()) }
    }

    private suspend fun transform(options: ConvertOptions, vararg inputs: File): File {
        val out = File(dir, "${options.operation.kind}-${System.nanoTime()}.${options.outputExtension}")
        val before = inputs.map { it.readBytes() }
        val steps = mutableListOf<Int>()
        processor.processInputs(options, inputs.toList(), out) { steps += it }
        assertEquals(100, steps.last())
        assertTrue(steps.zipWithNext().all { (a, b) -> a <= b })
        inputs.forEachIndexed { index, input -> assertArrayEquals(before[index], input.readBytes()) }
        return out
    }

    @Test fun splitZipReconstructsInputIncludingLastShortSegment() = runBlocking {
        val input = fixture("wav")
        val out = transform(ConvertOptions(AUDIO_SPLIT, audioSettings = AudioSettings(splitMs = 300)), input)
        val original = readWav(input)
        java.util.zip.ZipFile(out).use { zip ->
            val names = zip.entries().asSequence().map { it.name }.toList()
            assertEquals(listOf("part-001.wav", "part-002.wav", "part-003.wav", "part-004.wav"), names)
            names.forEachIndexed { index, name ->
                val file = File(dir, name)
                zip.getInputStream(zip.getEntry(name)).use { source -> file.outputStream().use(source::copyTo) }
                val clip = readWav(file)
                assertEquals(original.rate, clip.rate)
                assertArrayEquals(original.samples.copyOfRange(index * 9600, minOf(original.frames, (index + 1) * 9600)), clip.samples)
            }
        }
    }

    @Test fun mergeUsesSelectionOrderAndNormalizesDifferentSampleRates() = runBlocking {
        val first = toneData("low", rate = 16000, frames = 4000) { _, _ -> 4000 }
        val second = toneData("high", rate = 32000, frames = 8000) { _, _ -> -2000 }
        val both = readWav(transform(ConvertOptions(AUDIO_MERGE), first, second))
        assertEquals(16000, both.rate)
        assertEquals(8000, both.frames)
        assertEquals(4000, both.samples[100].toInt())
        assertEquals(-2000, both.samples[4100].toInt())
    }

    @Test fun mixUsesEqualGainFromStartThroughLongestTail() = runBlocking {
        val long = toneData("long", frames = 32000) { _, _ -> 8000 }
        val short = toneData("short", frames = 16000) { _, _ -> 4000 }
        val mix = readWav(transform(ConvertOptions(AUDIO_MIX), long, short))
        assertEquals(32000, mix.frames)
        assertEquals(6000, mix.samples[2000].toInt())
        assertEquals(4000, mix.samples[30000].toInt())
    }

    @Test fun compressionUsesRequestedAacBitrateAndFlacCompressionLevel() = runBlocking {
        val random = java.util.Random(900L)
        val input = toneData("noise", frames = 64000) { _, _ -> random.nextInt(24000) - 12000 }
        suspend fun compress(format: String, kbps: Int = 96, quality: Int = 5) =
            transform(ConvertOptions(AUDIO_COMPRESS, audioFormat = format, audioSettings = AudioSettings(bitrateKbps = kbps, quality = quality)), input)
        val low = compress("m4a", 48)
        val high = compress("m4a", 192)
        assertTrue("AAC sizes ${low.length()} vs ${high.length()}", low.length() * 2 < high.length())
        assertEquals("mov", inspect(low).demuxer)
        assertTrue(runCatching { compress("ogg", 96) }.exceptionOrNull() is IllegalArgumentException)
        val flac = compress("flac", quality = 9)
        assertArrayEquals(readWav(input).samples, readWav(transform(ConvertOptions(AUDIO_FORMAT), flac)).samples)
    }

    @Test fun fadeRampsAtBothEdgesOnly() = runBlocking {
        val input = toneData("constant", frames = 32000) { _, _ -> 10000 }
        val pcm = readWav(transform(ConvertOptions(AUDIO_FADE, audioSettings = AudioSettings(fadeInMs = 250, fadeOutMs = 125)), input))
        assertEquals(32000, pcm.frames)
        assertEquals(0, pcm.samples[0].toInt())
        assertTrue(pcm.samples[4000].toInt() in 4999..5001)
        assertEquals(10000, pcm.samples[16000].toInt())
        assertTrue(pcm.samples[30000].toInt() in 4999..5001)
        assertTrue(pcm.samples.last().toInt() in 0..3)
    }

    @Test fun spectralDenoiseReducesStationaryNoiseAndRetainsTone() = runBlocking {
        val random = java.util.Random(42L)
        val input = toneData("noisy", frames = 64000) { frame, _ ->
            random.nextInt(1600) - 800 + if (frame < 32000) 0 else sine(frame, 1000, 8000)
        }
        val original = readWav(input)
        val pcm = readWav(transform(ConvertOptions(AUDIO_DENOISE, audioSettings = AudioSettings(noiseDb = -35)), input))
        assertEquals(original.frames, pcm.frames)
        fun energy(data: Pcm) = (16000 until 30000).sumOf { data.samples[it].toDouble().pow(2) }
        assertTrue("noise energy ratio ${energy(pcm) / energy(original)}", energy(pcm) < energy(original) * 0.75)
        assertTrue(pcm.positiveCrossings(1.4, 1.6) in 194..206)
        assertTrue(pcm.peak(45000, 50000) > 4000)
    }

    private fun sine(frame: Int, hz: Int, amplitude: Int) =
        (amplitude * kotlin.math.sin(2 * Math.PI * frame * hz / 32000.0)).roundToInt()

    @Test fun equalizerBoostsAndCutsTheSelectedBands() = runBlocking {
        val freqs = listOf(200, 1000, 3000)
        val input = toneData("bands", frames = 48000) { frame, _ -> sine(frame, freqs[frame / 16000], 4000) }
        val pcm = readWav(transform(ConvertOptions(AUDIO_EQ, audioSettings = AudioSettings(bassDb = 6, midDb = -6, trebleDb = 6)), input))
        assertTrue(pcm.peak(8000, 12000) in 7350..8300)
        assertTrue(pcm.peak(24000, 28000) in 1800..2350)
        assertTrue(pcm.peak(40000, 44000) in 7300..8300)
    }

    @Test fun pitchRaisesAnOctaveAtTheOriginalDuration() = runBlocking {
        val out = readWav(transform(ConvertOptions(AUDIO_PITCH, audioSettings = AudioSettings(semitones = 12.0)), fixture("wav")))
        assertEquals(32000, out.frames)
        assertTrue("first tone ${out.positiveCrossings(.2,.4)}", out.positiveCrossings(.2,.4) in 172..180)
        assertTrue("second tone ${out.positiveCrossings(.6,.8)}", out.positiveCrossings(.6,.8) in 345..359)
    }

    @Test fun speedChangesDurationPreservingPitch() = runBlocking {
        val input = fixture("wav")
        for (factor in listOf(0.25, 0.5, 2.0, 4.0)) {
            val out = readWav(transform(ConvertOptions(AUDIO_SPEED, audioSettings = AudioSettings(speed = factor)), input))
            assertEquals((32000 / factor).toInt(), out.frames)
            val crossings = out.positiveCrossings(.04 / factor, .32 / factor)
            assertTrue("speed $factor yielded $crossings zero crossings", abs(crossings - 440 * .28 / factor) < 4)
        }
    }

    @Test fun resamplingChangesSampleRateAndDuplicatesMonoToStereo() = runBlocking {
        val settings = AudioSettings(sampleRate = 48000, channels = 2)
        val out = readWav(transform(ConvertOptions(AUDIO_RESAMPLE, audioSettings = settings), fixture("wav")))
        assertEquals(48000, out.frames)
        assertEquals(48000, out.rate)
        assertEquals(2, out.channels)
        assertTrue((0 until out.frames).all { out.samples[2 * it] == out.samples[2 * it + 1] })
        checkTones(out)
    }

    @Test fun silenceRemovesQualifyingRunsAtEndsAndMiddlePreservingShortGapsAndEitherChannel() = runBlocking {
        val input = toneData("quiet", channels = 2, frames = 72000) { f, c ->
            when (f) {
                in 8000 until 16000, in 20000 until 28000, in 56000 until 64000 -> if (c == 1) 8000 else 0
                else -> 4
            }
        }
        val pcm = readWav(transform(ConvertOptions(AUDIO_SILENCE, audioSettings = AudioSettings(silenceDb = -60, silenceMs = 200)), input))
        val src = readWav(input).samples
        val expected = src.copyOfRange(16000, 56000) + src.copyOfRange(112000, 128000)
        assertArrayEquals(expected, pcm.samples)
    }

    @Test fun ringtoneExportsOnlyTheSpecifiedAudio() = runBlocking {
        val input = fixture("wav")
        val out = readWav(transform(ConvertOptions(AUDIO_RINGTONE, startMs = 125, endMs = 875), input))
        assertEquals(24000, out.frames)
        assertArrayEquals(readWav(input).samples.copyOfRange(4000, 28000), out.samples)
    }

    @Test fun invalidJobsAndCancelledSplitLeaveNoPrivateFiles() = runBlocking {
        val input = fixture("wav")
        val out = File(dir, "discard")
        for (options in listOf(
            ConvertOptions(AUDIO_MIX),
            ConvertOptions(AUDIO_MERGE),
            ConvertOptions(AUDIO_RINGTONE, startMs = 0, endMs = 30001),
            ConvertOptions(AUDIO_FADE, audioSettings = AudioSettings(fadeInMs = 800, fadeOutMs = 800)),
            ConvertOptions(AUDIO_RESAMPLE, audioFormat = "ogg", audioSettings = AudioSettings(sampleRate = 48000, channels = 1))
        )) {
            assertTrue(options.toString(), runCatching { processor.process(options, input, out) {} }.isFailure)
            assertFalse(out.exists())
        }
        val noSound = toneData("empty", frames = 32000) { _, _ -> 0 }
        assertTrue(runCatching { processor.process(ConvertOptions(AUDIO_SILENCE), noSound, out) {} }.isFailure)
        assertFalse(out.exists())
        val split = ConvertOptions(AUDIO_SPLIT, audioSettings = AudioSettings(splitMs = 200))
        val failure = runCatching { processor.process(split, input, out) { if (it > 50) throw CancellationException("stop") } }.exceptionOrNull()
        assertTrue(failure is CancellationException)
        assertEquals(setOf(input.name, noSound.name), dir.list()!!.toSet())
    }

}
