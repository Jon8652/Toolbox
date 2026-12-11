package dev.toolbox.feature.audio

import android.media.MediaExtractor
import android.media.MediaFormat
import dev.toolbox.core.media.nativeMediaUnavailableReason
import dev.toolbox.core.media.runLocalMediaCommand
import dev.toolbox.core.processing.ProcessingLimits
import dev.toolbox.core.processing.ConvertOperation
import dev.toolbox.core.processing.ConvertOptions
import java.io.File
import java.io.InputStream
import java.io.OutputStream
import java.io.RandomAccessFile
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.file.Files
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream
import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.pow
import kotlin.math.roundToInt
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext

private const val AUDIO_LIMIT = ProcessingLimits.AUDIO_BYTES
private const val MAX_DURATION_MS = 30 * 60 * 1000L

internal data class AudioStream(val demuxer: String, val rate: Int, val channels: Int, val durationMs: Long)

class AudioFileProcessor {
    suspend fun process(options: ConvertOptions, input: File, output: File, progress: suspend (Int) -> Unit) =
        processInputs(options, listOf(input), output, progress)

    suspend fun processInputs(options: ConvertOptions, inputs: List<File>, output: File, progress: suspend (Int) -> Unit) {
        withContext(Dispatchers.IO) {
            options.validate()
            val op = options.operation
            val multi = op == ConvertOperation.AUDIO_MERGE || op == ConvertOperation.AUDIO_MIX
            require(if (multi) inputs.size in 2..8 else inputs.size == 1) { "Choose the required number of audio tracks." }
            nativeMediaUnavailableReason()?.let { throw IllegalArgumentException(it) }
            require(inputs.all { it.isFile && it.length() in 12..AUDIO_LIMIT } && inputs.sumOf { it.length() } <= AUDIO_LIMIT) {
                "Choose local audio files totalling less than 4 GiB."
            }
            require(inputs.none { it.canonicalFile == output.canonicalFile } && (!output.exists() || output.isFile && output.length() == 0L)) {
                "Choose a new output separate from the inputs."
            }
            currentCoroutineContext().ensureActive()
            val streams = inputs.map(::inspect)
            val rate = when {
                op == ConvertOperation.AUDIO_RESAMPLE -> options.audioSettings.sampleRate
                options.audioFormat in setOf("wav", "flac") -> streams.first().rate
                else -> 48_000
            }
            val channels = when {
                op == ConvertOperation.AUDIO_RESAMPLE -> options.audioSettings.channels
                options.audioFormat == "ogg" -> 2
                else -> streams.first().channels
            }
            val layout = PcmLayout(rate, channels)
            val dir = Files.createTempDirectory(output.absoluteFile.parentFile!!.toPath(), "audio-").toFile()
            var complete = false
            try {
                var remaining = AUDIO_LIMIT
                val tracks = inputs.mapIndexed { index, input ->
                    val pcm = File(dir, "track-$index.pcm")
                    decode(input, streams[index], pcm, layout, remaining) { progress((index * 100 + it) * 40 / (100 * inputs.size)) }
                    remaining -= pcm.length()
                    pcm
                }
                val frames = tracks.map(layout::frames)
                when (op) {
                    ConvertOperation.AUDIO_SPLIT -> split(tracks.single(), output, dir, layout, options, progress)
                    ConvertOperation.AUDIO_MERGE, ConvertOperation.AUDIO_MIX -> {
                        val merging = op == ConvertOperation.AUDIO_MERGE
                        val count = if (merging) frames.sum() else frames.max()
                        val labels = tracks.indices.joinToString("") { "[$it:a:0]" }
                        val filter = if (merging) "concat=n=${tracks.size}:v=0:a=1"
                            else "amix=inputs=${tracks.size}:duration=longest:normalize=0,volume=${1.0 / tracks.size}"
                        encode(tracks, layout, count, options, output, listOf("-filter_complex", "$labels${filter}[out]", "-map", "[out]")) {
                            progress(40 + it * 59 / 100)
                        }
                    }
                    else -> {
                        val single = tracks.single()
                        var count = frames.single()
                        var source = single
                        val filters = mutableListOf<String>()
                        val settings = options.audioSettings
                        when (op) {
                            ConvertOperation.AUDIO_TRIM, ConvertOperation.AUDIO_RINGTONE -> {
                                require(options.endMs <= layout.duration(count)) { "The interval extends beyond the decoded audio." }
                                val first = layout.sample(options.startMs)
                                val end = minOf(count, layout.sample(options.endMs))
                                require(end > first) { "Select an interval containing audio samples." }
                                filters += "atrim=start_sample=$first:end_sample=$end,asetpts=PTS-STARTPTS"
                                count = end - first
                            }
                            ConvertOperation.AUDIO_NORMALIZE -> {
                                val peak = measurePeak(single) { progress(40 + it / 5) }
                                if (peak > 0) filters += "volume=${32768.0 * 10.0.pow(-1.0 / 20) / peak}:precision=double"
                            }
                            ConvertOperation.AUDIO_FADE -> {
                                val fadeIn = layout.sample(settings.fadeInMs)
                                val fadeOut = layout.sample(settings.fadeOutMs)
                                require(fadeIn + fadeOut <= count) { "The fades exceed the track length." }
                                if (fadeIn > 0) filters += "afade=t=in:ss=0:ns=$fadeIn"
                                if (fadeOut > 0) filters += "afade=t=out:ss=${count - fadeOut}:ns=$fadeOut"
                            }
                            ConvertOperation.AUDIO_DENOISE -> filters += "afftdn=nf=${settings.noiseDb}:nr=18"
                            ConvertOperation.AUDIO_EQ -> {
                                for ((hz, gain) in listOf(200 to settings.bassDb, 1000 to settings.midDb, 3000 to settings.trebleDb)) {
                                    if (gain != 0) filters += "equalizer=f=$hz:t=o:w=1:g=$gain"
                                }
                            }
                            ConvertOperation.AUDIO_PITCH, ConvertOperation.AUDIO_SPEED -> {
                                val factor = if (op == ConvertOperation.AUDIO_PITCH) {
                                    val changedRate = (rate * 2.0.pow(settings.semitones / 12.0)).roundToInt()
                                    filters += "asetrate=$changedRate,aresample=$rate"
                                    rate.toDouble() / changedRate
                                } else {
                                    count = ceil(count / settings.speed).toLong()
                                    settings.speed
                                }
                                filters += tempoFilters(factor)
                                filters += "apad=whole_len=$count,atrim=end_sample=$count"
                            }
                            ConvertOperation.AUDIO_SILENCE -> {
                                source = File(dir, "voiced.pcm")
                                removeQuietRuns(single, source, layout, settings.silenceDb, settings.silenceMs) { progress(40 + it / 5) }
                                count = layout.frames(source)
                                require(count > 0) { "Silence removal would leave an empty track." }
                            }
                            ConvertOperation.AUDIO_COMPRESS, ConvertOperation.AUDIO_RESAMPLE, ConvertOperation.AUDIO_FORMAT -> Unit
                            else -> throw IllegalArgumentException("Choose an audio file operation.")
                        }
                        val args = mutableListOf("-map", "0:a:0")
                        if (filters.isNotEmpty()) args += listOf("-af", filters.joinToString(","))
                        val start = if (op in setOf(ConvertOperation.AUDIO_NORMALIZE, ConvertOperation.AUDIO_SILENCE)) 60 else 40
                        encode(listOf(source), layout, count, options, output, args) { progress(start + (99 - start) * it / 100) }
                    }
                }
                currentCoroutineContext().ensureActive()
                progress(100)
                complete = true
            } finally {
                dir.deleteRecursively()
                if (!complete) output.delete()
            }
        }
    }

    private suspend fun encode(
        tracks: List<File>, layout: PcmLayout, frames: Long, options: ConvertOptions, output: File,
        filter: List<String>, progress: suspend (Int) -> Unit
    ) {
        require(frames > 0 && frames <= layout.sample(MAX_DURATION_MS) && frames * layout.frameBytes <= AUDIO_LIMIT) {
            "The result exceeds the 30-minute or 4 GiB PCM limit."
        }
        val args = mutableListOf<String>()
        for (pcm in tracks) args += listOf("-threads", "1", "-protocol_whitelist", "file", "-f", "s16le", "-ar", layout.rate.toString(),
            "-ac", layout.channels.toString(), "-i", pcm.absolutePath)
        args += filter
        args += listOf("-map_metadata", "-1", "-map_chapters", "-1")
        val controlled = options.operation == ConvertOperation.AUDIO_COMPRESS
        val bitrate = if (controlled) options.audioSettings.bitrateKbps else if (layout.channels == 1) 96 else 160
        args += when (options.audioFormat) {
            "wav" -> listOf("-c:a", "pcm_s16le")
            "flac" -> listOf("-c:a", "flac", "-compression_level", if (controlled) options.audioSettings.quality.toString() else "5")
            "m4a" -> listOf("-c:a", "aac", "-profile:a", "aac_low", "-b:a", "${bitrate}k")
            "ogg" -> listOf("-c:a", "vorbis", "-strict", "experimental")
            else -> throw IllegalArgumentException("Unsupported audio output format.")
        }
        val muxer = if (options.audioFormat == "m4a") "ipod" else options.audioFormat
        args += listOf("-ar", layout.rate.toString(), "-ac", layout.channels.toString(), "-threads:a", "1",
            "-fs", (AUDIO_LIMIT + 1).toString(), "-f", muxer, output.absolutePath)
        runLocalMediaCommand(args, layout.duration(frames), { require(output.length() <= AUDIO_LIMIT) { "Audio output exceeds 4 GiB." } }, progress)
        require(output.length() in 12..AUDIO_LIMIT) { "The audio output is empty or exceeds 4 GiB." }
        val result = inspect(output)
        val demuxer = if (muxer == "ipod") "mov" else muxer
        require(result.demuxer == demuxer && result.rate == layout.rate && result.channels == layout.channels) {
            "The encoded track could not be verified."
        }
    }

    private suspend fun split(input: File, output: File, dir: File, layout: PcmLayout, options: ConvertOptions, progress: suspend (Int) -> Unit) {
        val segment = layout.sample(options.audioSettings.splitMs)
        val total = layout.frames(input)
        val parts = (total + segment - 1) / segment
        require(parts in 1..128) { "Select a split interval producing at most 128 parts." }
        val pcm = File(dir, "segment.pcm")
        val audio = File(dir, "encoded.${options.audioFormat}")
        val buffer = ByteArray(64 * 1024)
        input.inputStream().use { source ->
            ZipOutputStream(output.outputStream().buffered()).use { zip ->
                zip.setLevel(0)
                repeat(parts.toInt()) { index ->
                    val frames = minOf(segment, total - index * segment)
                    pcm.outputStream().use { slice -> copyBytes(source, slice, frames * layout.frameBytes, buffer) }
                    encode(listOf(pcm), layout, frames, options, audio, listOf("-map", "0:a:0")) {
                        progress(40 + ((index * 100 + it) * 58 / (parts * 100)).toInt())
                    }
                    require(output.length() + audio.length() <= AUDIO_LIMIT) { "Split output exceeds 4 GiB." }
                    val name = "part-${(index + 1).toString().padStart(3, '0')}.${options.audioFormat}"
                    zip.putNextEntry(ZipEntry(name))
                    audio.inputStream().use { copyBytes(it, zip, audio.length(), buffer) }
                    zip.closeEntry()
                }
            }
        }
        require(output.length() <= AUDIO_LIMIT) { "Split output exceeds 4 GiB." }
    }
}

internal suspend fun decodePcmFile(
    input: File, source: AudioStream, rate: Int, channels: Int, pcm: File, progress: suspend (Int) -> Unit
) = decode(input, source, pcm, PcmLayout(rate, channels), AUDIO_LIMIT, progress)

private suspend fun decode(input: File, stream: AudioStream, pcm: File, layout: PcmLayout, remaining: Long, progress: suspend (Int) -> Unit) {
    val limit = minOf(remaining, layout.sample(MAX_DURATION_MS) * layout.frameBytes)
    require(limit >= layout.frameBytes) { "Decoded audio exceeds 4 GiB." }
    val args = mutableListOf("-threads", "1", "-protocol_whitelist", "file", "-f", stream.demuxer, "-max_streams", "1")
    if (stream.demuxer == "mov") args += listOf("-enable_drefs", "0", "-use_absolute_path", "0")
    args += listOf("-i", input.absolutePath, "-map", "0:a:0", "-vn", "-sn", "-dn", "-map_metadata", "-1",
        "-af", "aresample=${layout.rate}:async=1:first_pts=0", "-ar", layout.rate.toString(), "-ac", layout.channels.toString(),
        "-c:a", "pcm_s16le", "-threads:a", "1", "-fs", (limit + 1).toString(), "-f", "s16le", pcm.absolutePath)
    val check = { require(pcm.length() <= limit) { "Decoded audio exceeds the 30-minute or 4 GiB limit." } }
    runLocalMediaCommand(args, stream.durationMs, check, progress)
    check()
    require(layout.frames(pcm) > 0 && pcm.length() % layout.frameBytes == 0L) { "The decoder returned incomplete audio." }
}

private data class PcmLayout(val rate: Int, val channels: Int) {
    val frameBytes = channels * 2
    fun sample(ms: Long) = ms * rate / 1000
    fun frames(file: File) = file.length() / frameBytes
    fun duration(frames: Long) = (frames * 1000 + rate - 1) / rate
}

private fun tempoFilters(speed: Double): List<String> {
    val filters = mutableListOf<String>()
    var remaining = speed
    while (remaining < 0.5) {
        filters += "atempo=0.5"
        remaining /= 0.5
    }
    while (remaining > 2.0) {
        filters += "atempo=2"
        remaining /= 2.0
    }
    if (remaining != 1.0) filters += "atempo=$remaining"
    return filters
}

private suspend fun copyBytes(input: InputStream, output: OutputStream, bytes: Long, buffer: ByteArray) {
    var remaining = bytes
    while (remaining > 0) {
        currentCoroutineContext().ensureActive()
        val count = input.read(buffer, 0, minOf(remaining, buffer.size.toLong()).toInt())
        check(count > 0) { "Unexpected end of PCM data." }
        output.write(buffer, 0, count)
        remaining -= count
    }
}

private suspend fun measurePeak(pcm: File, progress: suspend (Int) -> Unit): Int {
    var peak = 0
    val buffer = ByteBuffer.allocate(64 * 1024).order(ByteOrder.LITTLE_ENDIAN)
    RandomAccessFile(pcm, "r").use { file ->
        var remaining = file.length()
        while (remaining > 0) {
            currentCoroutineContext().ensureActive()
            val count = minOf(remaining, buffer.capacity().toLong()).toInt()
            file.readFully(buffer.array(), 0, count)
            buffer.clear().limit(count)
            while (buffer.hasRemaining()) peak = maxOf(peak, abs(buffer.short.toInt()))
            remaining -= count
            progress((100L * file.filePointer / file.length()).toInt())
        }
    }
    return peak
}

private suspend fun removeQuietRuns(pcm: File, result: File, layout: PcmLayout, db: Int, ms: Long, progress: suspend (Int) -> Unit) {
    val threshold = 32768 * 10.0.pow(db / 20.0)
    val minFrames = (ms * layout.rate + 999) / 1000
    val scan = ByteBuffer.allocate(64 * 1024).order(ByteOrder.LITTLE_ENDIAN)
    val copyBuffer = ByteArray(64 * 1024)
    pcm.inputStream().use { copy ->
        result.outputStream().buffered().use { output ->
            var keepFrom = 0L
            var frame = 0L
            var quiet = 0L
            suspend fun skipRun() {
                if (quiet < minFrames) return
                copy.channel.position(keepFrom * layout.frameBytes)
                copyBytes(copy, output, (frame - quiet - keepFrom) * layout.frameBytes, copyBuffer)
                keepFrom = frame
            }
            RandomAccessFile(pcm, "r").use { source ->
                while (source.filePointer < source.length()) {
                    currentCoroutineContext().ensureActive()
                    val count = minOf(source.length() - source.filePointer, scan.capacity().toLong()).toInt()
                    source.readFully(scan.array(), 0, count)
                    scan.clear().limit(count)
                    while (scan.hasRemaining()) {
                        var loud = false
                        repeat(layout.channels) { if (abs(scan.short.toInt()) > threshold) loud = true }
                        if (loud) {
                            if (quiet > 0) skipRun()
                            quiet = 0
                        } else quiet++
                        frame++
                    }
                    progress((source.filePointer * 100 / source.length()).toInt())
                }
            }
            skipRun()
            copy.channel.position(keepFrom * layout.frameBytes)
            copyBytes(copy, output, (frame - keepFrom) * layout.frameBytes, copyBuffer)
        }
    }
}

internal fun inspect(file: File): AudioStream {
    val signature = ByteArray(12)
    RandomAccessFile(file, "r").use { it.readFully(signature) }
    val first = String(signature, 0, 4, Charsets.ISO_8859_1)
    val extractor = MediaExtractor()
    try {
        file.inputStream().use { extractor.setDataSource(it.fd) }
        require(extractor.trackCount == 1 && extractor.drmInitData == null) { "Select one unencrypted audio track." }
        val track = extractor.getTrackFormat(0)
        val mime = track.getString(MediaFormat.KEY_MIME)
        val demuxer = when {
            first == "RIFF" && String(signature, 8, 4, Charsets.US_ASCII) == "WAVE" && mime == "audio/raw" -> {
                requirePcmWav(file)
                "wav"
            }
            // AOSP's FLAC extractor reports its decoded track as audio/raw.
            first == "fLaC" && (mime == "audio/flac" || mime == "audio/raw") &&
                signature[4].toInt() and 127 == 0 && signature[5] == 0.toByte() &&
                signature[6] == 0.toByte() && signature[7] == 34.toByte() -> "flac"
            first == "OggS" && mime == "audio/vorbis" -> "ogg"
            String(signature, 4, 4, Charsets.US_ASCII) == "ftyp" && mime == "audio/mp4a-latm" -> "mov"
            signature[0] == 0xff.toByte() && (signature[1].toInt() and 0xf6) == 0xf0 && mime == "audio/mp4a-latm" -> "aac"
            (first.startsWith("ID3") || signature[0] == 0xff.toByte() && (signature[1].toInt() and 0xe0) == 0xe0) && mime == "audio/mpeg" -> "mp3"
            else -> throw IllegalArgumentException("Choose PCM WAV, native FLAC, Ogg Vorbis, MP3 or AAC in M4A/ADTS.")
        }
        val rate = track.getInteger(MediaFormat.KEY_SAMPLE_RATE)
        val channels = track.getInteger(MediaFormat.KEY_CHANNEL_COUNT)
        require(rate in 8_000..96_000 && channels in 1..2) { "Choose mono or stereo audio at 8–96 kHz." }
        val duration = if (track.containsKey(MediaFormat.KEY_DURATION)) track.getLong(MediaFormat.KEY_DURATION) / 1000 else 0
        require(duration <= MAX_DURATION_MS + 100) { "Audio processing supports up to 30 minutes." }
        extractor.selectTrack(0)
        require(extractor.sampleTrackIndex == 0 && extractor.sampleFlags and MediaExtractor.SAMPLE_FLAG_ENCRYPTED == 0) {
            "Choose an unencrypted, nonempty audio track."
        }
        return AudioStream(demuxer, rate, channels, duration.takeIf { it > 0 } ?: MAX_DURATION_MS)
    } finally { extractor.release() }
}

private fun requirePcmWav(file: File) {
    RandomAccessFile(file, "r").use { data ->
        data.seek(12)
        val header = ByteBuffer.allocate(8).order(ByteOrder.LITTLE_ENDIAN)
        var chunks = 0
        while (data.filePointer + 8 <= data.length()) {
            require(++chunks <= 65_536) { "WAV has too many chunks." }
            data.readFully(header.array())
            val size = header.getInt(4).toLong() and 0xffff_ffffL
            val end = data.filePointer + size
            require(end <= data.length()) { "WAV chunk extends beyond the file." }
            if (String(header.array(), 0, 4, Charsets.US_ASCII) == "fmt ") {
                require(size >= 16) { "Invalid WAV format chunk." }
                val fmt = ByteBuffer.allocate(minOf(size, 40).toInt()).order(ByteOrder.LITTLE_ENDIAN)
                data.readFully(fmt.array())
                val tag = fmt.getShort(0).toInt() and 0xffff
                val pcmGuid = byteArrayOf(1,0,0,0,0,0,16,0,0x80.toByte(),0,0,0xaa.toByte(),0,0x38,0x9b.toByte(),0x71)
                val pcm = tag == 1 || tag == 0xfffe && fmt.capacity() >= 40 && fmt.getShort(16) >= 22 &&
                    fmt.array().copyOfRange(24, 40).contentEquals(pcmGuid)
                require(pcm && fmt.getShort(14).toInt() in setOf(8,16,24,32)) { "Choose 8-, 16-, 24- or 32-bit integer PCM WAV." }
                return
            }
            data.seek(end + size % 2)
        }
        throw IllegalArgumentException("WAV is missing its format chunk.")
    }
}
