package dev.toolbox.feature.video

import java.io.File
import java.io.RandomAccessFile
import java.math.BigInteger
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.security.MessageDigest
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive

private const val MAX_SAMPLES = 500_000
private const val UINT32_MAX = 0xffff_ffffL
private val maxMovieBytes get() = minOf(8L * 1024 * 1024, Runtime.getRuntime().maxMemory() / 24)

private fun valid(accepted: Boolean, reason: String) = require(accepted) { "Cannot preserve the MP4 timeline. $reason" }

private interface Piece {
    val size: Int
    fun write(out: RandomAccessFile)
}

/** Views refer to one bounded moov buffer. mdat is never read into memory. */
private class Atom(val data: ByteArray, val start: Int, val payload: Int, val end: Int, val type: String) : Piece {
    override val size get() = end - start
    val length get() = end - payload
    fun byte(at: Int): Int {
        valid(at in 0 until length, "Incomplete $type box.")
        return data[payload + at].toInt() and 255
    }
    fun bytes(at: Int, count: Int): ByteBuffer {
        valid(at >= 0 && count >= 0 && at <= length - count, "Incomplete $type box.")
        return ByteBuffer.wrap(data, payload + at, count).slice().order(ByteOrder.BIG_ENDIAN)
    }
    fun uint(at: Int) = bytes(at, 4).int.toLong() and UINT32_MAX
    fun long(at: Int) = bytes(at, 8).long
    fun fourCC(at: Int) = bytes(at, 4).let { String(data, it.arrayOffset(), 4, Charsets.US_ASCII) }
    override fun write(out: RandomAccessFile) = out.write(data, start, size)
    fun children() = children(data, payload, end)
    fun only(type: String) = requireNotNull(optional(type)) { "Missing $type in ${this.type}." }
    fun optional(type: String): Atom? {
        val matches = children().filter { it.type == type }
        valid(matches.size <= 1, "Duplicate $type box.")
        return matches.firstOrNull()
    }
    /** Keep other boxes in order. Callers supply new boxes in their required relative order. */
    fun replacing(replacements: Map<String, Piece?>): Piece {
        val result = mutableListOf<Piece>()
        val remaining = replacements.keys.toMutableSet()
        for (child in children()) {
            if (child.type !in replacements) result += child
            else {
                valid(remaining.remove(child.type), "Duplicate ${child.type} box.")
                replacements[child.type]?.let(result::add)
            }
        }
        remaining.forEach { replacements[it]?.let(result::add) }
        return Group(type, result)
    }
}

private class Group(private val type: String, private val parts: List<Piece>) : Piece {
    override val size = 8 + parts.sumOf { it.size }
    override fun write(out: RandomAccessFile) {
        out.writeInt(size)
        out.writeBytes(type)
        parts.forEach { it.write(out) }
    }
}

private fun children(data: ByteArray, start: Int, end: Int): List<Atom> = buildList {
    var position = start
    while (position < end) {
        val left = end - position
        valid(left >= 8 && size < 4096, "Truncated or excessively nested box list.")
        val header = ByteBuffer.wrap(data, position, left)
        val size32 = header.int.toLong() and UINT32_MAX
        val name = String(data, position + 4, 4, Charsets.US_ASCII)
        header.position(position + 8)
        val length = when (size32) {
            0L -> left.toLong()
            1L -> {
                valid(left >= 16, "Truncated extended header.")
                header.long
            }
            else -> size32
        }
        val content = header.position()
        valid(length in (content - position).toLong()..left.toLong(), "Invalid $name length.")
        add(Atom(data, position, content, position + length.toInt(), name))
        position += length.toInt()
    }
}

private data class Movie(val offset: Long, val root: Atom, val mediaRanges: List<LongRange>)

private fun readMovie(file: RandomAccessFile): Movie {
    file.seek(0)
    var movie: Movie? = null
    val mediaRanges = mutableListOf<LongRange>()
    var count = 0
    val nameBytes = ByteArray(4)
    while (file.filePointer < file.length()) {
        val start = file.filePointer
        val left = file.length() - start
        valid(++count <= 65_536 && left >= 8, "Invalid top-level boxes.")
        val size32 = file.readInt().toLong() and UINT32_MAX
        file.readFully(nameBytes)
        val name = String(nameBytes, Charsets.US_ASCII)
        val length = when (size32) {
            0L -> left
            1L -> file.readLong()
            else -> size32
        }
        val header = file.filePointer - start
        valid(length in header..left, "Invalid $name length.")
        valid(name != "moof", "Fragmented movies are unsupported.")
        if (name == "moov") {
            valid(movie == null && length <= maxMovieBytes, "Multiple or oversized movie tables.")
            val data = ByteArray(length.toInt())
            file.seek(start)
            file.readFully(data)
            val root = children(data, 0, data.size).single()
            valid(root.optional("mvex") == null, "Fragmented movies are unsupported.")
            movie = Movie(start, root, mediaRanges)
        }
        if (name == "mdat") mediaRanges += (start + header) until (start + length)
        file.seek(start + length)
    }
    return requireNotNull(movie) { "Missing MP4 movie header." }
}

private data class Clock(val scale: Long, val duration: Long)

private fun Atom.clock(): Clock {
    val version = byte(0)
    valid(version in 0..1 && uint(0) == (version.toLong() shl 24), "Unsupported $type header version or flags.")
    val at = if (version == 1) 20 else 12
    val scale = uint(at)
    val duration = if (version == 1) long(at + 4) else uint(at + 4)
    valid(scale in 1..Int.MAX_VALUE && duration > 0 && (version != 0 || duration != UINT32_MAX), "Unknown clock or duration.")
    return Clock(scale, duration)
}

private fun Atom.trackDuration(): Long {
    val version = byte(0)
    valid(version in 0..1, "Unsupported track header version.")
    val duration = if (version == 1) long(28) else uint(20)
    valid(duration > 0 && (version != 0 || duration != UINT32_MAX), "Unknown video track duration.")
    return duration
}

private fun presentationMilliseconds(ticks: Long, scale: Long): Long {
    val ms = BigInteger.valueOf(ticks) * BigInteger.valueOf(1000) / BigInteger.valueOf(scale)
    return ms.min(BigInteger.valueOf(Long.MAX_VALUE)).toLong()
}

private val supportedDescriptions = setOf("avc1", "avc3", "hvc1", "hev1", "mp4v")

/** Cover art can be a separate still track. Prefer the first supported track with multiple samples. */
private fun Atom.pictures() = children().filter { it.type == "trak" && it.only("mdia").only("hdlr").fourCC(8) == "vide" }

private fun primaryPicture(pictures: List<Atom>): Atom? {
    if (pictures.size < 2) return pictures.firstOrNull()
    val supported = pictures.mapNotNull { track ->
        val table = track.only("mdia").only("minf").only("stbl")
        val descriptions = table.only("stsd")
        val format = children(descriptions.data, descriptions.payload + 8, descriptions.end).firstOrNull()?.type
        if (format !in supportedDescriptions) null else track to (table.optional("stsz") ?: table.optional("stz2"))?.uint(8)
    }
    return supported.firstOrNull { (it.second ?: 0) > 1 }?.first ?: supported.firstOrNull()?.first ?: pictures.first()
}

private fun Atom.trackId(): Long = uint(if (byte(0) == 1) 20 else 12)

internal data class Mp4Picture(val id: Long, val presentationMs: Long, val multiple: Boolean)

private fun Atom.pictureInfo(): Mp4Picture? {
    val pictures = pictures()
    val track = primaryPicture(pictures)?.only("tkhd") ?: return null
    return Mp4Picture(track.trackId(), presentationMilliseconds(track.trackDuration(), only("mvhd").clock().scale), pictures.size > 1)
}

internal fun multiPictureTrackId(moviePayload: ByteArray): Long? {
    val pictures = Atom(moviePayload, 0, 0, moviePayload.size, "moov").pictures()
    return if (pictures.size > 1) primaryPicture(pictures)?.only("tkhd")?.trackId() else null
}

/** The picture track's movie-clock duration includes its leading empty edits and trims. */
internal fun mp4Picture(file: File): Mp4Picture? {
    if (file.length() !in 1..VIDEO_BYTE_LIMIT) return null
    try {
        return RandomAccessFile(file, "r").use { fd ->
            readMovie(fd).root.pictureInfo()
        }
    } catch (_: IllegalArgumentException) {
        return null
    } catch (_: java.io.IOException) {
        return null
    }
}

/** Use the output's neutral creation times/metadata. Promote to version 1 for long durations. */
private fun Atom.withClock(scale: Long?, duration: Long): Piece {
    val old64 = byte(0) == 1
    val wide = old64 || duration >= UINT32_MAX
    val timeBytes = if (old64) 8 else 4
    val durationAt = 4 + 2 * timeBytes + if (type == "tkhd") 8 else 4
    val target = ByteBuffer.allocate(length + if (wide && !old64) 12 else 0)
    target.putInt((uint(0).toInt() and 0x00ff_ffff) or (if (wide) 1 shl 24 else 0))
    for (index in 0..1) {
        val at = 4 + timeBytes * index
        val time = if (old64) long(at) else uint(at)
        if (wide) target.putLong(time) else target.putInt(time.toInt())
    }
    if (scale == null) target.put(bytes(durationAt - 8, 8)) else target.putInt(scale.toInt())
    if (wide) target.putLong(duration) else target.putInt(duration.toInt())
    target.put(bytes(durationAt + timeBytes, length - durationAt - timeBytes))
    val raw = target.array()
    return Group(type, listOf(Atom(raw, 0, 0, raw.size, "payload")))
}

private class MovieTrack(val movie: Movie) {
    val mvhd = movie.root.only("mvhd")
    val movieClock = mvhd.clock()
    val trak = requireNotNull(primaryPicture(movie.root.pictures())) { "The MP4 has no picture track." }
    val tkhd = trak.only("tkhd")
    val duration = tkhd.trackDuration()
    val mdia = trak.only("mdia")
    val mdhd = mdia.only("mdhd")
    val mediaClock = mdhd.clock()
    val minf = mdia.only("minf")
    val stbl = minf.only("stbl")
    val sizes = stbl.only("stsz")
    val sampleCount = sizes.uint(8)
    val stts = stbl.only("stts")
    val ctts = stbl.optional("ctts")
    val editList = trak.optional("edts")?.only("elst")
    val stsd = stbl.only("stsd")
    val descriptions = children(stsd.data, stsd.payload + 8, stsd.end)

    init {
        valid(trak.optional("tref") == null && stbl.optional("cslg") == null && stbl.optional("stz2") == null,
            "Track references, composition-shift boxes and compact sample sizes are unsupported.")
        valid(sampleCount in 1..MAX_SAMPLES && sizes.uint(0) == 0L, "Unsupported sample count or sizes.")
        val entries = if (sizes.uint(4) == 0L) sampleCount else 0
        valid(sizes.length.toLong() == 12L + entries * 4, "Truncated sample size table.")
        valid(stsd.uint(0) == 0L && descriptions.isNotEmpty() && descriptions.size.toLong() == stsd.uint(4),
            "Invalid video sample descriptions.")
        for (entry in descriptions) {
            valid(entry.type in supportedDescriptions,
                "Unsupported video sample format ${entry.type}. Choose H.264, HEVC or MPEG-4 Part 2.")
            valid(entry.length >= 78 && entry.bytes(6, 2).short.toInt() == 1, "External video data is unsupported.")
            valid(children(entry.data, entry.payload + 78, entry.end).none { it.type == "sinf" }, "Encrypted video is unsupported.")
        }
    }

    fun sizeSignature(): ByteArray {
        val digest = MessageDigest.getInstance("SHA-256")
        val constant = sizes.uint(4)
        val bytes = sizes.bytes(4, 4)
        if (constant == 0L) digest.update(sizes.bytes(12, (sampleCount * 4).toInt()))
        else repeat(sampleCount.toInt()) { bytes.rewind(); digest.update(bytes) }
        return digest.digest()
    }
}

private fun MovieTrack.validateTiming() {
    fun runs(atom: Atom, isDuration: Boolean): Long {
        val version = atom.uint(0)
        valid(version == 0L || (!isDuration && version == 0x01000000L), "Unsupported ${atom.type} version or flags.")
        val entries = atom.uint(4)
        valid(entries in 1..sampleCount && atom.length.toLong() == 8L + entries * 8, "Invalid ${atom.type} length.")
        val data = atom.bytes(8, (entries * 8).toInt())
        var samples = 0L
        var duration = 0L
        repeat(entries.toInt()) {
            val count = data.int.toLong() and UINT32_MAX
            val value = data.int.toLong() and UINT32_MAX
            valid(count in 1..sampleCount - samples, "Invalid timing sample count.")
            samples += count
            if (isDuration) {
                // A VFR track may explicitly assign zero decode delta to its last stored sample.
                valid(value > 0 || samples == sampleCount && count == 1L, "Unexpected zero decode delta.")
                duration += count * value
            }
        }
        valid(samples == sampleCount, "Timing tables disagree with the sample count.")
        return duration
    }
    val decodeDuration = runs(stts, true)
    valid(decodeDuration > 0, "The sample table has no media duration.")
    ctts?.let { runs(it, false) }
    // Some muxers declare a rounded duration or a final-frame hold in mdhd. Preserve that
    // declaration separately from stts, which defines each stored sample's decode time.
    editList?.let { elst ->
        // A decode-order tail need not be the last displayed picture. Walk both run-length
        // tables together to bound trims against the actual presentation end (including CTTS).
        val times = stts.bytes(8, stts.length - 8)
        val offsets = ctts?.bytes(8, ctts.length - 8)
        var timesLeft = 0L
        var offsetsLeft = if (offsets == null) sampleCount else 0L
        var delta = 0L
        var offset = 0L
        var decodeTime = 0L
        var mediaEnd = 0L
        while (timesLeft > 0 || times.hasRemaining()) {
            if (timesLeft == 0L) {
                timesLeft = times.int.toLong() and UINT32_MAX
                delta = times.int.toLong() and UINT32_MAX
            }
            if (offsetsLeft == 0L && offsets != null) {
                offsetsLeft = offsets.int.toLong() and UINT32_MAX
                val raw = offsets.int.toLong()
                offset = if (ctts?.byte(0) == 1) raw else raw and UINT32_MAX
            }
            val count = minOf(timesLeft, offsetsLeft)
            decodeTime += count * delta
            mediaEnd = maxOf(mediaEnd, decodeTime + offset)
            timesLeft -= count
            offsetsLeft -= count
        }
        val version = elst.uint(0)
        valid(version == 0L || version == 0x01000000L, "Unsupported edit-list version or flags.")
        val entries = elst.uint(4)
        val width = if (version == 0L) 12 else 20
        valid(entries in 1..1024 && elst.length.toLong() == 8L + entries * width, "Invalid edit list.")
        val data = elst.bytes(8, (entries * width).toInt())
        var total = 0L
        var hasMedia = false
        repeat(entries.toInt()) {
            val segment = if (version == 0L) data.int.toLong() and UINT32_MAX else data.long
            val mediaStart = if (version == 0L) data.int.toLong() else data.long
            valid(segment > 0 && segment <= duration - total && mediaStart >= -1 && data.int == 0x10000,
                "Only finite, unit-rate edits are supported.")
            if (mediaStart >= 0) {
                // Movie durations are commonly rounded up to the next movie tick.
                val requested = BigInteger.valueOf(segment - 1) * BigInteger.valueOf(mediaClock.scale)
                val presentationEnd = maxOf(mediaEnd, mediaClock.duration)
                val available = BigInteger.valueOf(presentationEnd - mediaStart) * BigInteger.valueOf(movieClock.scale)
                valid(mediaStart < mediaEnd && requested <= available, "An edit extends beyond the video samples.")
                hasMedia = true
            }
            total += segment
        }
        valid(hasMedia && total == duration, "The track duration disagrees with its edit list.")
    }
}

/** The stream-copy command retains all stored samples. Restore their exact media and movie timelines. */
internal class Mp4VideoTimeline private constructor(private val source: MovieTrack) {
    val presentationMs: Long get() = presentationMilliseconds(source.duration, source.movieClock.scale)
    val pictureId: Long get() = source.tkhd.trackId()

    val hasDescriptionChanges: Boolean get() = source.descriptions.size > 1
    val sampleFormat: String get() = source.descriptions.first().type

    /** FFmpeg's MP4 writer can collapse description switches. Copy only this track's chunks and
     * rebuild their offsets so the original decoder configurations remain associated with each sample. */
    suspend fun copyPictureChunks(input: File, output: File, progress: suspend (Int) -> Unit) {
        val track = source
        val table = track.stbl
        val kept = setOf("stsd", "stts", "ctts", "stsc", "stsz", "stss", "stps", "sdtp", "stdp",
            "sgpd", "sbgp", "subs", "padb")
        valid(table.children().all { it.type in kept || it.type == "stco" || it.type == "co64" },
            "The changing-format track uses an unsupported sample table.")
        val dref = track.minf.only("dinf").only("dref")
        for (group in table.children().filter { it.type == "sgpd" || it.type == "sbgp" }) {
            valid(group.fourCC(4) != "seig", "Encrypted sample groups are unsupported.")
        }
        val refs = children(dref.data, dref.payload + 8, dref.end)
        valid(dref.uint(4) == 1L && refs.singleOrNull()?.let { it.type == "url " && it.uint(0) == 1L } == true,
            "The video must use self-contained media data.")
        val offsets = table.children().singleOrNull { it.type == "stco" || it.type == "co64" }
        requireNotNull(offsets) { "Missing or ambiguous MP4 chunk offsets." }
        val wide = offsets.type == "co64"
        val chunks = offsets.uint(4)
        valid(chunks in 1..track.sampleCount && offsets.length.toLong() == 8L + chunks * (if (wide) 8 else 4),
            "Invalid MP4 chunk offsets.")
        val mapping = table.only("stsc")
        val runs = mapping.uint(4)
        valid(runs in 1..chunks && mapping.length.toLong() == 8L + runs * 12 && mapping.uint(8) == 1L, "Invalid MP4 chunk map.")
        val rewritten = ByteBuffer.allocate(8 + chunks.toInt() * 8).putInt(0).putInt(chunks.toInt())
        val task = currentCoroutineContext()
        RandomAccessFile(input, "r").use { src -> RandomAccessFile(output, "rw").use { dst ->
            dst.writeInt(24)
            dst.writeBytes("ftypisom")
            dst.writeInt(512)
            dst.writeBytes("isommp42")
            val mdat = dst.filePointer
            dst.writeInt(1)
            dst.writeBytes("mdat")
            dst.writeLong(0)
            val buffer = ByteArray(128 * 1024)
            var sample = 0
            var run = 0
            var range = 0
            var priorEnd = 0L
            var reported = -1
            for (index in 0 until chunks.toInt()) {
                task.ensureActive()
                if (run + 1 < runs && mapping.uint(8 + (run + 1) * 12) == index + 1L) run++
                val start = if (wide) offsets.long(8 + index * 8) else offsets.uint(8 + index * 4)
                val count = mapping.uint(12 + run * 12)
                valid(count in 1..(track.sampleCount - sample) && mapping.uint(16 + run * 12) in 1..track.descriptions.size.toLong(),
                    "Invalid MP4 sample count or description index.")
                val fixed = track.sizes.uint(4)
                var bytes = count * fixed
                if (fixed == 0L) repeat(count.toInt()) { bytes += track.sizes.uint(12 + (sample + it) * 4) }
                while (range < track.movie.mediaRanges.size && start > track.movie.mediaRanges[range].last) range++
                val media = track.movie.mediaRanges.getOrNull(range)
                valid(media != null && start in media && start >= priorEnd && bytes <= media.last - start + 1,
                    "A video chunk falls outside local media data.")
                priorEnd = start + bytes
                rewritten.putLong(dst.filePointer)
                src.seek(start)
                while (bytes > 0) {
                    task.ensureActive()
                    val n = minOf(bytes, buffer.size.toLong()).toInt()
                    src.readFully(buffer, 0, n)
                    dst.write(buffer, 0, n)
                    bytes -= n
                }
                sample += count.toInt()
                val percent = 5 + (sample * 90L / track.sampleCount).toInt()
                if (percent > reported) { progress(percent); reported = percent }
            }
            valid(sample.toLong() == track.sampleCount && run + 1L == runs, "The MP4 chunk map is incomplete.")
            val end = dst.filePointer
            dst.seek(mdat + 8)
            dst.writeLong(end - mdat)
            dst.seek(end)
            val data = rewritten.array()
            val chunkBox = Group("co64", listOf(Atom(data, 0, 0, data.size, "payload")))
            val samples = Group("stbl", table.children().filter { it.type in kept } + chunkBox)
            val minf = Group("minf", listOf(track.minf.only("vmhd"), track.minf.only("dinf"), samples))
            val media = Group("mdia", listOf(track.mdhd, track.mdia.only("hdlr"), minf))
            val video = Group("trak", listOfNotNull(track.tkhd, track.editList?.let { Group("edts", listOf(it)) }, media))
            val movie = Group("moov", listOf(track.mvhd.withClock(track.movieClock.scale, track.duration), video))
            valid(movie.size <= maxMovieBytes && end <= VIDEO_BYTE_LIMIT - movie.size, "The video exceeds the output limit.")
            movie.write(dst)
        } }
    }

    suspend fun restore(output: File) {
        currentCoroutineContext().ensureActive()
        RandomAccessFile(output, "rw").use { file ->
            val dst = MovieTrack(readMovie(file))
            valid(dst.movie.offset + dst.movie.root.size == file.length(), "Expected the remuxed movie box after media data.")
            valid(dst.sampleCount == source.sampleCount && dst.sizeSignature().contentEquals(source.sizeSignature()),
                "The remux changed the video sample boundaries.")
            val table = dst.stbl.replacing(mapOf("stts" to source.stts, "ctts" to source.ctts))
            val minf = dst.minf.replacing(mapOf("stbl" to table))
            val media = dst.mdia.replacing(mapOf(
                "mdhd" to dst.mdhd.withClock(source.mediaClock.scale, source.mediaClock.duration), "minf" to minf))
            val edit = source.editList?.let { Group("edts", listOf(it)) }
            val track = Group("trak", listOfNotNull(dst.tkhd.withClock(null, source.duration), edit, media) +
                dst.trak.children().filter { it.type !in setOf("tkhd", "edts", "mdia") })
            val movie = dst.movie.root.replacing(mapOf(
                "mvhd" to dst.mvhd.withClock(source.movieClock.scale, source.duration), "trak" to track))
            valid(movie.size <= maxMovieBytes && dst.movie.offset + movie.size <= VIDEO_BYTE_LIMIT, "The restored movie exceeds the output limit.")
            currentCoroutineContext().ensureActive()
            file.seek(dst.movie.offset)
            movie.write(file)
            file.setLength(file.filePointer)
        }
        currentCoroutineContext().ensureActive()
    }

    companion object {
        fun read(input: File): Mp4VideoTimeline = RandomAccessFile(input, "r").use {
            val source = MovieTrack(readMovie(it))
            source.validateTiming()
            Mp4VideoTimeline(source)
        }
    }
}
