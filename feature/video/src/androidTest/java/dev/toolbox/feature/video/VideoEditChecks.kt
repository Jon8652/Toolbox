package dev.toolbox.feature.video

import android.media.MediaCodec
import android.media.MediaExtractor
import android.media.MediaFormat
import java.io.File
import java.nio.ByteOrder
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.sin

/** Read delays from GIF blocks, skipping compressed image data and unrelated extension blocks. */
internal fun gifDelays(file: File): List<Int> = file.inputStream().buffered().use { input ->
    fun byte() = input.read().also { check(it >= 0) }
    fun skip(count: Int) { repeat(count) { byte() } }
    fun blocks() { while (true) { val size = byte(); if (size == 0) break; skip(size) } }
    fun palette(flags: Int) { if (flags and 128 != 0) skip(3 shl ((flags and 7) + 1)) }
    check(String(ByteArray(6) { byte().toByte() }).startsWith("GIF8"))
    skip(4)
    val flags = byte()
    skip(2)
    palette(flags)
    val delays = mutableListOf<Int>()
    var delay = 0
    while (true) {
        when (byte()) {
            0x3b -> break
            0x21 -> if (byte() == 0xf9) {
                check(byte() == 4)
                byte()
                delay = byte() + (byte() shl 8)
                skip(2)
            } else blocks()
            0x2c -> {
                skip(8)
                palette(byte())
                byte()
                blocks()
                delays += delay
                delay = 0
            }
            else -> error("Malformed GIF block.")
        }
    }
    delays
}

/** Decode with Android's AAC codec and measure the 440- and 880-Hz test tones in linear PCM. */
internal fun toneAmplitudes(file: File, startMs: Int = 45): Pair<Double, Double> {
    val extractor = MediaExtractor()
    var decoder: MediaCodec? = null
    try {
        file.inputStream().use { extractor.setDataSource(it.fd) }
        val track = (0 until extractor.trackCount).first {
            extractor.getTrackFormat(it).getString(MediaFormat.KEY_MIME) == "audio/mp4a-latm"
        }
        extractor.selectTrack(track)
        val format = extractor.getTrackFormat(track)
        val codec = MediaCodec.createDecoderByType("audio/mp4a-latm")
        decoder = codec
        codec.configure(format, null, null, 0)
        codec.start()
        var rate = format.getInteger(MediaFormat.KEY_SAMPLE_RATE)
        var channels = format.getInteger(MediaFormat.KEY_CHANNEL_COUNT)
        val samples = ArrayList<Double>()
        val info = MediaCodec.BufferInfo()
        var eos = false
        val end = android.os.SystemClock.elapsedRealtime() + 10_000
        while (samples.size < rate * (startMs + 250) / 1000 && android.os.SystemClock.elapsedRealtime() < end) {
            if (!eos) {
                val index = codec.dequeueInputBuffer(1000)
                if (index >= 0) {
                    val buffer = checkNotNull(codec.getInputBuffer(index))
                    val count = extractor.readSampleData(buffer, 0)
                    if (count < 0) {
                        codec.queueInputBuffer(index, 0, 0, 0, MediaCodec.BUFFER_FLAG_END_OF_STREAM)
                        eos = true
                    } else {
                        codec.queueInputBuffer(index, 0, count, extractor.sampleTime, 0)
                        extractor.advance()
                    }
                }
            }
            val index = codec.dequeueOutputBuffer(info, 1000)
            if (index == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED) {
                rate = codec.outputFormat.getInteger(MediaFormat.KEY_SAMPLE_RATE)
                channels = codec.outputFormat.getInteger(MediaFormat.KEY_CHANNEL_COUNT)
            } else if (index >= 0) {
                val buffer = checkNotNull(codec.getOutputBuffer(index)).order(ByteOrder.LITTLE_ENDIAN)
                var i = info.offset
                while (i + channels * 2 <= info.offset + info.size) {
                    samples.add(buffer.getShort(i) / 32768.0)
                    i += channels * 2
                }
                codec.releaseOutputBuffer(index, false)
                if (info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM != 0) break
            }
        }
        val start = rate * startMs / 1000
        val count = rate / 4
        check(samples.size >= start + count)
        fun amplitude(hz: Int): Double {
            var real = 0.0
            var imag = 0.0
            for (i in 0 until count) {
                val angle = 2 * PI * hz * i / rate
                real += samples[start + i] * cos(angle)
                imag += samples[start + i] * sin(angle)
            }
            return 2 * hypot(real, imag) / count
        }
        return amplitude(440) to amplitude(880)
    } finally {
        decoder?.release()
        extractor.release()
    }
}
