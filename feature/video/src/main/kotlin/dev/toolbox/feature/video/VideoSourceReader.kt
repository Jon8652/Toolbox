package dev.toolbox.feature.video

import android.content.Context
import android.media.MediaExtractor
import android.media.MediaFormat
import android.net.Uri
import dev.toolbox.core.processing.VideoSourceProperties
import dev.toolbox.core.processing.estimatePictureKbps
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

internal fun MediaFormat.number(key: String): Number? {
    if (!containsKey(key)) return null
    return try { getInteger(key) } catch (_: ClassCastException) {
        try { getLong(key) } catch (_: ClassCastException) {
            try { getFloat(key) } catch (_: ClassCastException) { null }
        }
    }
}

internal fun videoSourceProperties(video: MediaFormat, audioBps: Long, bytes: Long): VideoSourceProperties {
    val width = video.number(MediaFormat.KEY_WIDTH)?.toInt() ?: 0
    val height = video.number(MediaFormat.KEY_HEIGHT)?.toInt() ?: 0
    require(width > 0 && height > 0)
    val rotated = video.number(MediaFormat.KEY_ROTATION)?.toInt() in setOf(90, 270)
    val rate = estimatePictureKbps(width, height, video.number(MediaFormat.KEY_FRAME_RATE)?.toInt() ?: 30,
        video.number(MediaFormat.KEY_BIT_RATE)?.toLong() ?: 0, bytes,
        (video.number(MediaFormat.KEY_DURATION)?.toLong() ?: 0) / 1000, audioBps)
    return if (rotated) VideoSourceProperties(height, width, rate) else VideoSourceProperties(width, height, rate)
}

/** Match the chosen MP4 track ID where available. Some extractors also expose covers or an
 * alternate decoder view of one track. Probe only the first two samples to distinguish stills. */
internal fun MediaExtractor.primaryPictureIndex(formats: List<MediaFormat>, trackId: Long? = null): Int? {
    val pictures = formats.indices.filter { formats[it].getString(MediaFormat.KEY_MIME).orEmpty().startsWith("video/") }
    val supported = pictures.filter { formats[it].getString(MediaFormat.KEY_MIME) in pictureCodecs }
    if (trackId != null) supported.firstOrNull {
        formats[it].number(MediaFormat.KEY_TRACK_ID)?.toLong()?.and(0xffff_ffffL) == trackId
    }?.let { return it }
    if (supported.size < 2) return supported.firstOrNull() ?: pictures.firstOrNull()
    return supported.firstOrNull { index ->
        selectTrack(index)
        try {
            seekTo(0, MediaExtractor.SEEK_TO_PREVIOUS_SYNC)
            sampleTrackIndex == index && advance() && sampleTrackIndex == index
        } finally { unselectTrack(index) }
    } ?: supported.first()
}

/** Read headers through the picker grant, including providers serving a bounded slice of a file. */
suspend fun readVideoSourceProperties(context: Context, uri: Uri): VideoSourceProperties? = withContext(Dispatchers.IO) {
    try {
        context.contentResolver.openAssetFileDescriptor(uri, "r")?.use { source ->
            val extractor = MediaExtractor()
            try {
                extractor.setDataSource(source)
                if (extractor.trackCount !in 1..MEDIA_STREAM_LIMIT) return@use null
                val formats = List(extractor.trackCount, extractor::getTrackFormat)
                val picture = extractor.primaryPictureIndex(formats) ?: return@use null
                videoSourceProperties(formats[picture], audioBitsPerSecond(formats), source.length)
            } finally { extractor.release() }
        }
    } catch (cancelled: CancellationException) {
        throw cancelled
    } catch (_: Exception) {
        // Unseekable providers and unrecognized media can still use the editable fallback settings.
        null
    }
}
