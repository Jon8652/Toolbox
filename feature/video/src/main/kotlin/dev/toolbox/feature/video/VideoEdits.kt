package dev.toolbox.feature.video

import dev.toolbox.core.media.runLocalMediaCommand

import android.graphics.BitmapFactory
import dev.toolbox.core.processing.VideoOperation
import dev.toolbox.core.processing.VideoOptions
import dev.toolbox.core.processing.compressionSize
import dev.toolbox.core.processing.upscaledVideoSize
import java.io.File
import java.io.IOException
import java.nio.file.Files
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import kotlin.math.ceil
import kotlin.math.abs

internal fun seconds(ms: Long) = java.math.BigDecimal.valueOf(ms, 3).toPlainString()

internal suspend fun processVideoEdit(
    options: VideoOptions,
    inputs: List<File>,
    output: File,
    progress: suspend (Int) -> Unit,
) = withContext(Dispatchers.IO) {
    options.validate()
    videoUnavailableReason()?.let { throw IOException(it) }
    val operation = options.operation
    val attached = operation == VideoOperation.AUDIO_TRACK || operation == VideoOperation.WATERMARK
    val sources = if (attached) inputs.dropLast(1) else inputs
    require(sources.size in operation.minSources..operation.maxSources &&
        (!attached || inputs.size == 2)) { "Choose the required video and attachment files." }
    require(inputs.all { it.isFile && it.length() in 1..VIDEO_BYTE_LIMIT } &&
        inputs.sumOf { it.length() } <= VIDEO_BYTE_LIMIT) { "Combined video inputs must fit within the filesystem size limit." }
    require(inputs.none { it.canonicalFile == output.canonicalFile } && (!output.exists() || output.isFile && output.length() == 0L)) {
        "Choose a new destination separate from all selected sources."
    }
    currentCoroutineContext().ensureActive()
    val clips = sources.map { inspectEditMovie(it, allowUhd = operation == VideoOperation.COMPRESS) }
    val parent = requireNotNull(output.absoluteFile.parentFile)
    val stage = Files.createTempDirectory(parent.toPath(), "video-edit-").toFile()
    var completed = false
    try {
        progress(0)
        val step: suspend (Int) -> Unit = { progress(2 + it * 96 / 100) }
        when (operation) {
            VideoOperation.SPLIT, VideoOperation.FRAMES -> exportClipArchive(options, clips.single(), stage, output, step)
            VideoOperation.BATCH -> exportBatchVideos(options, clips, stage, output, step)
            VideoOperation.MERGE, VideoOperation.MONTAGE -> joinVideos(options, clips, stage, output, step)
            else -> {
                writeEditedMovie(options, clips.single(), inputs.lastOrNull().takeIf { attached }, output, step)
            }
        }
        require(output.length() in 1..VIDEO_BYTE_LIMIT) { "The result is empty or exceeds the supported file size." }
        currentCoroutineContext().ensureActive()
        progress(100)
        completed = true
    } finally {
        stage.deleteRecursively()
        if (!completed) output.delete()
    }
}

internal val aacEncoder = listOf("-c:a", "aac", "-b:a", "128k", "-ar", "48000", "-ac", "2")
// Both streams use the movie clock. Delayed audio acquires leading silence and a
// delayed picture holds its first frame until its original presentation time.
internal const val audioClock = "aresample=48000:async=1:first_pts=0"
internal fun pictureClock(fps: Int) = "fps=$fps:start_time=0"

internal fun pictureEncoder(rate: Int): List<String> {
    require(rate in 64..20_000)
    return listOf("-c:v", "mpeg4", "-threads:v", "2", "-pix_fmt", "yuv420p", "-bf", "0", "-b:v", "${rate}k")
}

internal fun movieTail(format: String, output: File) = listOf("-map_metadata", "-1", "-map_chapters", "-1",
    "-fs", (VIDEO_BYTE_LIMIT + 1).toString(), "-f", format, output.absolutePath)

internal suspend fun writeEditedMovie(
    options: VideoOptions,
    clip: EditMovie,
    extra: File?,
    output: File,
    progress: suspend (Int) -> Unit,
) {
    val op = options.operation
    val args = (listOf("-copyts") + clip.inputArgs).toMutableList()
    var duration = clip.durationMs
    var fps = clip.fps
    // Keep the encoder within the tested HD memory budget even for UHD camera inputs.
    val fitted = when (op) {
        VideoOperation.COMPRESS -> compressionSize(clip.width, clip.height)
        VideoOperation.UPSCALE -> upscaledVideoSize(clip.width, clip.height)
        else -> null
    }
    val vf = mutableListOf<String>()
    if (fitted != null) {
        val filter = if (op == VideoOperation.UPSCALE) "lanczos" else "bicubic"
        vf += "scale=${fitted.first}:${fitted.second}:flags=$filter"
    }
    val af = mutableListOf(audioClock)
    if (op == VideoOperation.GIF) {
        require(duration <= 30_000 && ceil(duration * options.fps / 1000.0) <= 900) { "GIFs support up to 30 seconds and 900 frames. Trim the video first." }
        val size = sampledVideoSize(clip, options.width)
        args += listOf("-map", clip.pictureStream, "-an", "-vf", "${pictureClock(options.fps)},scale=$size:flags=lanczos,format=rgb8",
            "-threads:v", "2", "-c:v", "gif", "-loop", "0")
        args += movieTail("gif", output)
        runLocalMediaCommand(args, duration, { require(output.length() <= VIDEO_BYTE_LIMIT) { "GIF exceeds the supported file size." } }, progress)
        require(output.length() >= 13) { "The input produced no GIF frames." }
        return
    }
    when (op) {
        VideoOperation.TRIM -> {
            require(options.endMs <= duration) { "The end time exceeds the video duration." }
            val range = "start=${seconds(options.startMs)}:end=${seconds(options.endMs)}"
            vf += pictureClock(clip.fps)
            vf += "trim=$range"
            vf += "setpts=PTS-${seconds(options.startMs)}/TB"
            af += "atrim=$range"
            af += "asetpts=PTS-${seconds(options.startMs)}/TB"
            duration = options.endMs - options.startMs
        }
        VideoOperation.CROP -> {
            require(options.x.toLong() + options.width <= clip.width && options.y.toLong() + options.height <= clip.height) {
                "Choose a crop rectangle inside the displayed picture."
            }
            vf += "crop=w=${options.width}:h=${options.height}:x=${options.x}:y=${options.y}:exact=1"
        }
        VideoOperation.ROTATE_FLIP -> vf += when (options.mode) {
            "clockwise" -> "transpose=clock"
            "counterclockwise" -> "transpose=cclock"
            "180" -> "hflip,vflip"
            "horizontal" -> "hflip"
            "vertical" -> "vflip"
            else -> error("Unknown rotation.")
        }
        VideoOperation.RESOLUTION -> vf += "scale=${options.width}:${options.height}:flags=lanczos"
        VideoOperation.FRAME_RATE -> fps = options.fps
        VideoOperation.SPEED -> {
            vf += pictureClock(clip.fps)
            vf += "setpts=PTS/${options.speed}"
            // Split the ratio so each stage stays in atempo's quality-preserving 0.5–2 range.
            val stage = kotlin.math.sqrt(options.speed)
            af += "atempo=$stage,atempo=$stage"
            duration = (duration / options.speed).toLong()
            require(duration in 1..MAX_VIDEO_EDIT_MS) { "The output would exceed 30 minutes." }
        }
        VideoOperation.WATERMARK, VideoOperation.AUDIO_TRACK, VideoOperation.COMPRESS,
        VideoOperation.BITRATE, VideoOperation.CONVERT, VideoOperation.UPSCALE -> Unit
        else -> error("Unknown video edit.")
    }
    vf += pictureClock(fps)
    if (op == VideoOperation.SPEED) vf += "tpad=stop_mode=clone:stop_duration=${1.0 / (clip.fps * options.speed)}"
    vf += "pad=ceil(iw/2)*2:ceil(ih/2)*2"
    vf += "setsar=1"
    if (op == VideoOperation.WATERMARK) {
        val mark = requireNotNull(extra)
        validateWatermark(mark, options, clip)
        args += listOf("-threads", "1", "-protocol_whitelist", "file", "-f", "png_pipe", "-i", mark.absolutePath)
        args += listOf("-filter_complex", "[${clip.pictureStream}]${vf.joinToString(",")}[base];[base][1:v:0]overlay=x=${options.x}:y=${options.y}:eof_action=repeat[v]",
            "-map", "[v]")
    } else {
        if (op == VideoOperation.AUDIO_TRACK) args += audioEditInput(requireNotNull(extra))
        args += listOf("-map", clip.pictureStream, "-vf", vf.joinToString(","))
    }
    if (op == VideoOperation.AUDIO_TRACK) {
        val mixed = options.mode == "mix" && clip.hasAudio
        val filter = if (mixed) "[0:a:0]$audioClock[a0];[1:a:0]asetpts=PTS-STARTPTS[a1];[a0][a1]amix=inputs=2:duration=longest,apad[outa]"
        else "[1:a:0]asetpts=PTS-STARTPTS,apad[outa]"
        args += listOf("-filter_complex", filter, "-map", "[outa]")
        args += aacEncoder
    } else if (clip.hasAudio) {
        args += listOf("-map", "0:a:0", "-af", af.joinToString(","))
        args += aacEncoder
    } else args += "-an"
    val format = if (op == VideoOperation.CONVERT && options.mode == "mkv") "matroska" else "mp4"
    val rate = when (op) {
        VideoOperation.COMPRESS, VideoOperation.BITRATE -> options.bitrateKbps
        VideoOperation.UPSCALE -> (clip.bitrateKbps * 4).coerceIn(64, 20_000)
        else -> clip.bitrateKbps
    }
    args += pictureEncoder(rate)
    args += listOf("-t", seconds(duration)) + movieTail(format, output)
    runLocalMediaCommand(args, duration, { require(output.length() <= VIDEO_BYTE_LIMIT) { "Output exceeds the supported file size." } }, progress)
    val rotated = op == VideoOperation.ROTATE_FLIP && options.mode in listOf("clockwise", "counterclockwise")
    val sized = op == VideoOperation.CROP || op == VideoOperation.RESOLUTION
    val width = fitted?.first ?: if (sized) options.width else if (rotated) clip.height else clip.width
    val height = fitted?.second ?: if (sized) options.height else if (rotated) clip.width else clip.height
    verifyEditResult(output, (width + 1) and -2, (height + 1) and -2, duration, fps, clip.hasAudio || op == VideoOperation.AUDIO_TRACK)
}

internal fun verifyEditResult(file: File, width: Int, height: Int, duration: Long, fps: Int, audio: Boolean) {
    val result = inspectEditMovie(file)
    require(result.width == width && result.height == height && result.hasAudio == audio &&
        abs(result.durationMs - duration) <= 2 + 1000 / fps + 24) {
        "The exported video did not match the requested picture, soundtrack or duration."
    }
}

internal fun sampledVideoSize(clip: EditMovie, width: Int): String {
    val height = (clip.height.toLong() * width / clip.width).coerceAtLeast(1)
    require(height <= 2048 && height * width <= MAX_EDIT_PIXELS) { "Use a smaller output width for this aspect ratio." }
    return "$width:$height"
}

private fun validateWatermark(file: File, options: VideoOptions, clip: EditMovie) {
    require(file.length() <= 16 * 1024 * 1024) { "Select a PNG watermark up to 16 MiB." }
    val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
    BitmapFactory.decodeFile(file.absolutePath, bounds)
    require(bounds.outMimeType == "image/png" && bounds.outWidth > 0 && bounds.outHeight > 0 &&
        options.x.toLong() + bounds.outWidth <= clip.width && options.y.toLong() + bounds.outHeight <= clip.height) {
        "Choose a PNG that fits inside the displayed video at the selected offset."
    }
}
