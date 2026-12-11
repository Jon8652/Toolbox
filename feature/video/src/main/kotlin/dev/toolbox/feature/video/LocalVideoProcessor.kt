package dev.toolbox.feature.video


import android.media.MediaFormat
import com.arthenica.ffmpegkit.FFmpegKit
import com.arthenica.ffmpegkit.FFmpegKitConfig
import com.arthenica.ffmpegkit.FFmpegSession
import com.arthenica.ffmpegkit.LogRedirectionStrategy
import com.arthenica.ffmpegkit.ReturnCode
import dev.toolbox.core.processing.ProcessingLimits
import dev.toolbox.core.processing.VideoOperation
import dev.toolbox.core.processing.VideoProcessor
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import java.io.File
import java.io.IOException
import java.io.RandomAccessFile
import java.util.concurrent.atomic.AtomicLong
import kotlin.math.roundToLong

internal const val VIDEO_BYTE_LIMIT = ProcessingLimits.VIDEO_BYTES

private const val AAC = "audio/mp4a-latm"

class LocalVideoProcessor : VideoProcessor {
    override suspend fun process(
        operation: VideoOperation,
        input: File,
        output: File,
        progress: suspend (Int) -> Unit,
    ) = withContext(Dispatchers.IO) {
        require(operation == VideoOperation.MUTE || operation == VideoOperation.EXTRACT_AUDIO) {
            "Choose a track-copy operation."
        }
        videoUnavailableReason()?.let { throw IOException(it) }
        require(input.isFile && input.length() in 1..VIDEO_BYTE_LIMIT) { "Select a readable, nonempty MP4." }
        require(input.canonicalFile != output.canonicalFile && (!output.exists() || output.length() == 0L)) {
            "Choose an empty output separate from the source."
        }
        val mute = operation == VideoOperation.MUTE
        currentCoroutineContext().ensureActive()
        progress(0)
        checkMp4Boxes(input)
        val timeline = if (mute) Mp4VideoTimeline.read(input) else null
        currentCoroutineContext().ensureActive()
        var completed = false
        try {
            progress(5)
            try {
                if (timeline?.hasDescriptionChanges == true) {
                    timeline.copyPictureChunks(input, output, progress)
                    require(Mp4VideoTimeline.read(output).presentationMs == timeline.presentationMs) { "Invalid exported video duration." }
                } else {
                    val tracks = mediaTracks(input, checkAudio = !mute, pictureId = timeline?.pictureId)
                    val picture = tracks.requirePicture()
                    val track = if (mute) picture else requireNotNull(tracks.audio) { "The video has no audio track." }
                    val mime = track.getString(MediaFormat.KEY_MIME)
                    require(mute || mime == AAC) { "The first soundtrack is $mime. M4A extraction requires AAC." }
                    val duration = if (track.containsKey(MediaFormat.KEY_DURATION)) track.getLong(MediaFormat.KEY_DURATION) / 1000 else 0L
                    copyTrack(input, output, timeline?.presentationMs ?: duration, timeline, progress)
                    timeline?.restore(output)
                    val result = mediaTracks(output, checkAudio = !mute)
                    val exported = if (mute) result.video else result.audio
                    require(result.count == 1 && exported?.getString(MediaFormat.KEY_MIME) == mime) {
                        "The exported media track could not be verified."
                    }
                }
            } catch (link: LinkageError) {
                throw IOException("The FFmpeg libraries could not be loaded on this device.", link)
            }
            currentCoroutineContext().ensureActive()
            require(output.length() in 1..VIDEO_BYTE_LIMIT) { "The export exceeds the supported file size or is empty." }

            progress(100)
            completed = true
        } finally {
            if (!completed) output.delete()
        }
    }
}

private val mp4Brands = setOf("isom", "mp41", "mp42", "avc1", "hvc1", "hev1", "M4V ") + (2..9).map { "iso$it" }

/** Bound top-level box traversal and reject incomplete files before invoking either media parser. */
private suspend fun checkMp4Boxes(source: File) {
    RandomAccessFile(source, "r").use { file ->
        val fourCC = ByteArray(4)
        fun fourChars(): String {
            file.readFully(fourCC)
            return String(fourCC, Charsets.US_ASCII)
        }
        var count = 0
        var movie = false
        var data = false
        while (file.filePointer < file.length()) {
            currentCoroutineContext().ensureActive()
            val start = file.filePointer
            val remaining = file.length() - start
            require(++count <= 65_536 && remaining >= 8) { "The MP4 structure is incomplete or too complex." }
            val size32 = file.readInt().toLong() and 0xffffffffL
            val type = fourChars()
            val size = when (size32) {
                0L -> remaining
                1L -> {
                    require(remaining >= 16) { "Incomplete MP4 box." }
                    file.readLong()
                }
                else -> size32
            }
            val header = file.filePointer - start
            require(size in header..remaining) { "Invalid or truncated MP4 box." }
            if (count == 1) {
                require(type == "ftyp" && size - header in 8..4096 && (size - header) % 4 == 0L) { "Choose an ISO MP4 video." }
                var compatible = fourChars() in mp4Brands
                file.readInt() // minor version
                while (!compatible && file.filePointer < start + size) compatible = fourChars() in mp4Brands
                require(compatible) { "Choose an MP4 with a compatible ISO media brand." }
            }
            if (type == "moov") movie = true
            if (type == "mdat" && size > header) data = true
            file.seek(start + size)
        }
        require(movie && data) { "The MP4 must contain both movie metadata and local media data." }
    }
}

private suspend fun copyTrack(
    input: File,
    output: File,
    durationMs: Long,
    timeline: Mp4VideoTimeline?,
    progress: suspend (Int) -> Unit,
) {
    val video = timeline != null
    val arguments = listOf(
        "-nostdin", "-hide_banner", "-loglevel", "error", "-nostats", "-xerror", "-y",
        "-max_alloc", "33554432", "-protocol_whitelist", "file", "-f", "mov",
        "-enable_drefs", "0", "-use_absolute_path", "0", "-max_streams", MEDIA_STREAM_LIMIT.toString(),
        "-ignore_editlist", if (video) "1" else "0", "-i", input.absolutePath,
        "-map", timeline?.let { "0:i:${it.pictureId}" } ?: "0:a:0",
        "-map_metadata", "-1", "-map_chapters", "-1", "-c", "copy",
    ) + (timeline?.let { listOf("-tag:v", it.sampleFormat) } ?: emptyList()) + listOf(
        "-fs", (VIDEO_BYTE_LIMIT + 1).toString(), "-f", if (video) "mp4" else "ipod", output.absolutePath,
    )
    val timestamp = AtomicLong(0)
    val finished = CompletableDeferred<Boolean>()
    val session = FFmpegSession.create(
        arguments.toTypedArray(),
        { finished.complete(ReturnCode.isSuccess(it.returnCode)) },
        null,
        { timestamp.set(it.time.roundToLong()) },
        LogRedirectionStrategy.NEVER_PRINT_LOGS,
    )
    FFmpegKitConfig.asyncFFmpegExecute(session)
    try {
        var reported = 5
        while (!finished.isCompleted) {
            currentCoroutineContext().ensureActive()
            if (durationMs > 0) {
                val percent = 5 + (timestamp.get().toDouble() / durationMs * 90).toInt().coerceIn(0, 90)
                if (percent > reported) {
                    progress(percent)
                    reported = percent
                }
            }
            withTimeoutOrNull(150L) { finished.await() }
        }
        if (!finished.await()) throw IOException("FFmpeg could not copy the selected track from this MP4.")
    } finally {
        if (!finished.isCompleted) withContext(NonCancellable) {
            // The session can be queued when cancellation arrives. Retain scratch ownership until JNI has stopped.
            while (!finished.isCompleted) {
                FFmpegKit.cancel(session.sessionId)
                withTimeoutOrNull(100L) { finished.await() }
            }
        }
    }
}
