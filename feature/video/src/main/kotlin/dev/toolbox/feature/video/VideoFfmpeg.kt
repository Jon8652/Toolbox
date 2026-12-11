package dev.toolbox.feature.video

import android.media.MediaExtractor
import android.media.MediaFormat
import android.media.MediaMetadataRetriever
import java.io.File
import kotlin.math.roundToInt

internal const val MAX_VIDEO_EDIT_MS = 30 * 60 * 1000L
internal const val MAX_EDIT_PIXELS = 2_100_000

/** Encoded dimensions are normalized for the display matrix before applying edits. */
internal data class EditMovie(
    val width: Int,
    val height: Int,
    val durationMs: Long,
    val fps: Int,
    val hasAudio: Boolean,
    val inputArgs: List<String>,
    val bitrateKbps: Int,
    val mp4TrackId: Long?,
    val videoOrdinal: Int,
    val multiplePictures: Boolean,
) {
    val pictureStream: String get() = when {
        mp4TrackId != null -> "0:i:$mp4TrackId"
        multiplePictures -> "0:v:$videoOrdinal"
        else -> "0:V:0"
    }
}

internal const val MEDIA_STREAM_LIMIT = 64
internal val pictureCodecs = setOf("video/avc", "video/hevc", "video/mp4v-es")
private const val AAC = "audio/mp4a-latm"

internal fun inspectEditMovie(file: File, allowUhd: Boolean = false): EditMovie {
    val header = header(file)
    val demuxer = when {
        isIsoMedia(header) -> "mov"
        header.take(4) == listOf(0x1a, 0x45, 0xdf, 0xa3) -> "matroska"
        else -> throw IllegalArgumentException("Select an MP4 or Matroska video.")
    }
    val moviePicture = if (demuxer == "mov") mp4Picture(file) else null
    val tracks = mediaTracks(file, checkAudio = true, pictureId = moviePicture?.id)
    val video = tracks.requirePicture()
    require(tracks.audio == null || tracks.audio.getString(MediaFormat.KEY_MIME) == AAC) {
        "The first soundtrack uses ${tracks.audio?.getString(MediaFormat.KEY_MIME)}. Video edits currently support AAC soundtracks."
    }
    val w = video.getInteger(MediaFormat.KEY_WIDTH)
    val h = video.getInteger(MediaFormat.KEY_HEIGHT)
    val maxSide = if (allowUhd) 4096 else 2048
    val maxPixels = if (allowUhd) 4096 * 2160 else MAX_EDIT_PIXELS
    require(w in 2..maxSide && h in 2..maxSide && w.toLong() * h <= maxPixels) {
        "The picture is ${w}×${h}. This operation supports up to ${maxSide} pixels per side and ${maxPixels / 1_000_000.0} MP."
    }
    val rotation = if (video.containsKey(MediaFormat.KEY_ROTATION)) video.getInteger(MediaFormat.KEY_ROTATION) else 0
    require(rotation in setOf(0, 90, 180, 270)) { "Unsupported video display rotation." }
    val duration = if (video.containsKey(MediaFormat.KEY_DURATION)) video.getLong(MediaFormat.KEY_DURATION) / 1000 else 0
    // The media duration can exclude a legitimate MP4 edit-list start delay.
    val ms = moviePicture?.presentationMs
        ?: duration.takeIf { it > 0 } ?: durationFromFile(file)
    require(ms in 1..MAX_VIDEO_EDIT_MS) { "Select a video with a duration between one millisecond and 30 minutes." }
    val fps = if (video.containsKey(MediaFormat.KEY_FRAME_RATE)) {
        try { video.getInteger(MediaFormat.KEY_FRAME_RATE) } catch (_: ClassCastException) {
            video.getFloat(MediaFormat.KEY_FRAME_RATE).roundToInt()
        }
    } else 30
    val args = pinnedInput(file, demuxer)
    val source = videoSourceProperties(video, tracks.audioBitsPerSecond, file.length())
    return EditMovie(source.width, source.height, ms, fps.coerceIn(1, 60), tracks.audio != null, args, source.encoderKbps,
        moviePicture?.id, tracks.videoOrdinal, moviePicture?.multiple == true || tracks.multiplePictures)
}

internal fun audioEditInput(file: File): List<String> {
    val header = header(file)
    val demuxer = when {
        isIsoMedia(header) -> "mov"
        header[0] == 0xff && (header[1] and 0xf6) == 0xf0 -> "aac"
        else -> throw IllegalArgumentException("Choose an M4A or ADTS AAC soundtrack.")
    }
    val tracks = mediaTracks(file, checkAudio = true)
    require(tracks.count == 1 && tracks.audio?.getString(MediaFormat.KEY_MIME) == AAC) {
        "Choose a file containing one unencrypted AAC soundtrack."
    }
    return pinnedInput(file, demuxer)
}

private fun header(file: File): List<Int> {
    require(file.isFile && file.length() in 12..VIDEO_BYTE_LIMIT) { "Choose a readable, nonempty local media file." }
    return file.inputStream().use { input -> List(12) { input.read() } }
}

private fun isIsoMedia(header: List<Int>) = header.subList(4, 8) == listOf(102, 116, 121, 112)

private fun pinnedInput(file: File, demuxer: String) = buildList {
    addAll(listOf("-threads", "2", "-protocol_whitelist", "file", "-f", demuxer, "-max_streams", MEDIA_STREAM_LIMIT.toString()))
    if (demuxer == "mov") addAll(listOf("-enable_drefs", "0", "-use_absolute_path", "0"))
    addAll(listOf("-i", file.absolutePath))
}

internal data class MediaTracks(val count: Int, val video: MediaFormat?, val audio: MediaFormat?, val audioBitsPerSecond: Long,
    val videoOrdinal: Int, val multiplePictures: Boolean) {
    fun requirePicture(): MediaFormat {
        val result = requireNotNull(video) { "The file has no readable picture track." }
        val mime = result.getString(MediaFormat.KEY_MIME)
        require(mime in pictureCodecs) { "Unsupported video codec $mime. Choose H.264, HEVC or MPEG-4 Part 2." }
        return result
    }
}

internal fun audioBitsPerSecond(formats: List<MediaFormat>) = formats.sumOf {
    if (it.getString(MediaFormat.KEY_MIME).orEmpty().startsWith("audio/"))
        it.number(MediaFormat.KEY_BIT_RATE)?.toLong()?.coerceAtLeast(0) ?: 0L else 0L
}

internal fun mediaTracks(file: File, checkAudio: Boolean, pictureId: Long? = null): MediaTracks {
    val extractor = MediaExtractor()
    try {
        file.inputStream().use { extractor.setDataSource(it.fd) }
        require(extractor.drmInitData == null) { "This file contains DRM-protected media." }
        require(extractor.trackCount in 1..MEDIA_STREAM_LIMIT) { "Choose a media file with 1–$MEDIA_STREAM_LIMIT tracks." }
        val formats = List(extractor.trackCount, extractor::getTrackFormat)
        val picture = extractor.primaryPictureIndex(formats, pictureId)
        val sound = formats.indices.firstOrNull { formats[it].getString(MediaFormat.KEY_MIME).orEmpty().startsWith("audio/") }
        for (index in listOfNotNull(picture, sound.takeIf { checkAudio })) {
            val mime = formats[index].getString(MediaFormat.KEY_MIME)
            extractor.selectTrack(index)
            extractor.seekTo(0, MediaExtractor.SEEK_TO_PREVIOUS_SYNC)
            require(extractor.sampleTrackIndex == index) { "The selected $mime track has no readable samples." }
            require(extractor.sampleFlags and MediaExtractor.SAMPLE_FLAG_ENCRYPTED == 0) { "The selected $mime track is encrypted." }
            extractor.unselectTrack(index)
        }
        val pictures = formats.indices.filter { formats[it].getString(MediaFormat.KEY_MIME).orEmpty().startsWith("video/") }
        return MediaTracks(formats.size, picture?.let(formats::get), sound?.let(formats::get), audioBitsPerSecond(formats),
            picture?.let(pictures::indexOf) ?: -1, pictures.size > 1)
    } finally { extractor.release() }
}

private fun durationFromFile(file: File): Long {
    val info = MediaMetadataRetriever()
    try {
        file.inputStream().use { info.setDataSource(it.fd) }
        return info.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)?.toLongOrNull() ?: 0
    } finally { info.release() }
}
