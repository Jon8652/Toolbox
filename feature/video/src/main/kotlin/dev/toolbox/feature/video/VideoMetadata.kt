package dev.toolbox.feature.video

import android.media.MediaMetadataRetriever
import android.media.MediaExtractor
import android.media.MediaFormat
import dev.toolbox.core.processing.ProcessingLimits
import dev.toolbox.core.processing.VideoOperation
import dev.toolbox.core.processing.VideoOptions
import dev.toolbox.core.processing.parseVideoTags
import java.io.ByteArrayOutputStream
import java.io.DataOutputStream
import java.io.File
import java.io.RandomAccessFile
import java.nio.ByteBuffer
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive

private const val MAX_MOVIE_HEADER = 8 * 1024 * 1024
private val tagTypes = mapOf("title" to "©nam", "artist" to "©ART", "album" to "©alb", "comment" to "©cmt")
private val fourcc = Charsets.ISO_8859_1
private data class MovieHeader(val offset: Long, val size: Long, val payload: ByteArray)

private fun movieHeader(file: RandomAccessFile): MovieHeader {
    val size = file.length()
    require(size in 1..ProcessingLimits.VIDEO_BYTES) { "Choose a readable, nonempty MP4." }
    var result: MovieHeader? = null
    var hasMedia = false
    var count = 0
    while (file.filePointer < size) {
        val start = file.filePointer
        require(++count <= 65_536 && size - start >= 8) { "Invalid MP4 box table." }
        val short = file.readInt().toLong() and 0xffffffffL
        val name = ByteArray(4).also(file::readFully).toString(fourcc)
        val length = when (short) { 1L -> file.readLong(); 0L -> size - start; else -> short }
        val header = file.filePointer - start
        require(length in header..size-start && (start != 0L || name == "ftyp")) { "Choose a complete ISO MP4 file." }
        require(name !in setOf("moof", "sidx", "mfra") && (short != 0L || name == "moov")) { "This MP4 layout cannot be safely retagged." }
        if (name == "mdat") hasMedia = true
        if (name == "moov") {
            require(result == null && length - header <= MAX_MOVIE_HEADER) { "The movie header is unsupported or exceeds 8 MiB." }
            result = MovieHeader(start, length, ByteArray((length - header).toInt()).also(file::readFully))
        }
        file.seek(start + length)
    }
    require(hasMedia) { "The MP4 contains no local media." }
    return requireNotNull(result) { "The MP4 contains no movie header." }
}

private data class MetadataAtom(val name: String, val bytes: ByteArray) {
    val data get() = bytes.copyOfRange(8, bytes.size)
}

private fun children(bytes: ByteArray): List<MetadataAtom> = buildList {
    var pos = 0
    while (pos < bytes.size) {
        require(size < 16_384 && bytes.size - pos >= 8) { "Invalid metadata layout." }
        val size = ByteBuffer.wrap(bytes, pos, 4).int
        require(size in 8..bytes.size-pos) { "Unsupported metadata box size." }
        add(MetadataAtom(String(bytes,pos+4,4,fourcc), bytes.copyOfRange(pos,pos+size)))
        pos += size
    }
}

private fun box(type: String, payload: ByteArray): ByteArray =
    ByteBuffer.allocate(8+payload.size).putInt(8+payload.size).put(type.toByteArray(fourcc)).put(payload).array()

private fun List<MetadataAtom>.one(name: String): MetadataAtom? {
    val matching = filter { it.name == name }
    require(matching.size <= 1) { "Multiple $name metadata boxes are unsupported." }
    return matching.firstOrNull()
}

private fun List<MetadataAtom>.replace(name: String, bytes: ByteArray): ByteArray = ByteArrayOutputStream().use { out ->
    for (atom in this) if (atom.name != name) out.write(atom.bytes)
    out.write(bytes)
    out.toByteArray()
}

private class MovieTags(moov: ByteArray) {
    private val movie = children(moov)
    private val user = children(movie.one("udta")?.data ?: byteArrayOf())
    private val metadata = user.one("meta")?.data?.let {
        require(it.size >= 4 && it.take(4).all { b -> b == 0.toByte() }) { "Unsupported MP4 metadata version." }
        children(it.copyOfRange(4,it.size))
    }.orEmpty()
    private val handler = metadata.one("hdlr")
    private val tags = children(metadata.one("ilst")?.data ?: byteArrayOf())
    private val standard = handler?.data?.let { it.size >= 12 && String(it,8,4,fourcc) == "mdir" } ?: metadata.isEmpty()

    fun values(): Map<String,String> = if (!standard) emptyMap() else buildMap {
        for ((key, type) in tagTypes) {
            val payload = tags.firstOrNull { it.name == type }?.let { children(it.data).firstOrNull { a -> a.name == "data" } }?.data
            if (payload != null && payload.size in 8..65_544 && ByteBuffer.wrap(payload).int == 1)
                put(key, String(payload,8,payload.size-8,Charsets.UTF_8))
        }
    }

    fun rewrite(assignments: Map<String,String>): ByteArray {
        require(standard && movie.one("mvex") == null && movie.one("meta") == null) { "Editing requires a nonfragmented MP4 with standard iTunes-style tags." }
        val types = assignments.keys.map(tagTypes::getValue)
        val items = ByteArrayOutputStream().apply {
            tags.filter { it.name !in types }.forEach { write(it.bytes) }
            for ((key,value) in assignments) if (value.isNotEmpty()) {
                val data = byteArrayOf(0,0,0,1,0,0,0,0) + value.toByteArray(Charsets.UTF_8)
                write(box(tagTypes.getValue(key), box("data",data)))
            }
        }.toByteArray()
        val handlerAtom = handler?.bytes ?: box("hdlr", ByteArray(8) + "mdirappl".toByteArray(fourcc) + ByteArray(9))
        val meta = byteArrayOf(0,0,0,0) + metadata.filter { it.name != "hdlr" }.replace("ilst",box("ilst",items)).let { handlerAtom + it }
        return box("moov",movie.replace("udta",box("udta",user.replace("meta",box("meta",meta)))))
    }
}

internal suspend fun videoMetadata(options: VideoOptions, input: File, output: File, progress: suspend (Int)->Unit) {
    RandomAccessFile(input,"r").use { src ->
        val movie = movieHeader(src)
        val tags = MovieTags(movie.payload)
        progress(10)
        val reader = MediaMetadataRetriever()
        try {
            reader.setDataSource(src.fd)
            require(reader.extractMetadata(MediaMetadataRetriever.METADATA_KEY_HAS_VIDEO) == "yes") { "Choose an MP4 containing video." }
            if (options.operation == VideoOperation.METADATA_VIEW) {
                val geometry = multiPictureTrackId(movie.payload)?.let { id ->
                    val tracks = MediaExtractor()
                    try {
                        tracks.setDataSource(src.fd)
                        require(tracks.trackCount in 1..MEDIA_STREAM_LIMIT) { "Choose a media file with 1–$MEDIA_STREAM_LIMIT tracks." }
                        val formats = List(tracks.trackCount, tracks::getTrackFormat)
                        val picture = formats[requireNotNull(tracks.primaryPictureIndex(formats, id))]
                        mapOf(MediaMetadataRetriever.METADATA_KEY_VIDEO_WIDTH to picture.number(MediaFormat.KEY_WIDTH),
                            MediaMetadataRetriever.METADATA_KEY_VIDEO_HEIGHT to picture.number(MediaFormat.KEY_HEIGHT),
                            MediaMetadataRetriever.METADATA_KEY_VIDEO_ROTATION to (picture.number(MediaFormat.KEY_ROTATION) ?: 0))
                    } finally { tracks.release() }
                }.orEmpty()
                output.bufferedWriter(Charsets.UTF_8).use { writer ->
                    for ((key,field) in listOf("Duration (ms)" to MediaMetadataRetriever.METADATA_KEY_DURATION,
                        "Width" to MediaMetadataRetriever.METADATA_KEY_VIDEO_WIDTH,"Height" to MediaMetadataRetriever.METADATA_KEY_VIDEO_HEIGHT,
                        "Rotation" to MediaMetadataRetriever.METADATA_KEY_VIDEO_ROTATION,"Bitrate (b/s)" to MediaMetadataRetriever.METADATA_KEY_BITRATE,
                        "Audio" to MediaMetadataRetriever.METADATA_KEY_HAS_AUDIO)) {
                        val value = if (field in geometry) geometry[field]?.toString() else reader.extractMetadata(field)
                        writer.appendLine("$key\t${value ?: "—"}")
                    }
                    for ((key,value) in tags.values()) writer.appendLine("$key\t${value.take(4096).replace(Regex("[\\p{Cntrl}]")," ")}")
                }
            }
        } finally { reader.release() }
        if (options.operation == VideoOperation.METADATA_EDIT) {
            val modified = tags.rewrite(parseVideoTags(options.text))
            val last = movie.offset + movie.size == src.length()
            val total = src.length() + modified.size - if (last) movie.size else 0
            require(total <= ProcessingLimits.VIDEO_BYTES) { "The tagged MP4 exceeds the supported file size." }
            val buffer = ByteArray(64*1024)
            DataOutputStream(output.outputStream().buffered()).use { sink ->
                suspend fun copy(start: Long, count: Long) {
                    src.seek(start)
                    var left = count
                    while (left > 0) {
                        currentCoroutineContext().ensureActive()
                        val n = minOf(buffer.size.toLong(),left).toInt()
                        src.readFully(buffer,0,n); sink.write(buffer,0,n); left -= n
                        progress(10 + (85 * src.filePointer / src.length()).toInt())
                    }
                }
                copy(0,movie.offset)
                if (!last) {
                    // Preserve absolute media offsets and remove the superseded metadata bytes.
                    sink.writeInt(movie.size.toInt()); sink.writeBytes("free")
                    buffer.fill(0)
                    var left = movie.size - 8
                    while (left > 0) { currentCoroutineContext().ensureActive(); val n = minOf(left,buffer.size.toLong()).toInt(); sink.write(buffer,0,n); left -= n }
                    copy(movie.offset + movie.size, src.length() - movie.offset - movie.size)
                }
                sink.write(modified)
            }
        }
    }
    progress(100)
}
