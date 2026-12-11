package dev.toolbox.feature.video

import dev.toolbox.core.media.runLocalMediaCommand

import dev.toolbox.core.processing.VideoOperation
import dev.toolbox.core.processing.VideoOptions
import java.io.File
import java.util.Locale
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlin.math.ceil

private fun guardStage(dir: File, expectedFiles: Int) {
    val files = requireNotNull(dir.listFiles())
    require(files.size <= expectedFiles && files.sumOf { it.length() } <= VIDEO_BYTE_LIMIT) {
        "The generated clips or frames exceed the export limit."
    }
}

internal suspend fun exportClipArchive(
    options: VideoOptions, clip: EditMovie, dir: File, output: File, progress: suspend (Int) -> Unit,
) {
    val frames = options.operation == VideoOperation.FRAMES
    val args = (listOf("-copyts") + clip.inputArgs).toMutableList()
    val maxFiles = if (frames) 240 else 128
    val suffix = if (frames) "png" else "mp4"
    if (frames) {
        require(ceil(clip.durationMs * options.fps / 1000.0) <= maxFiles) { "Choose a lower frame rate or trim to 240 frames." }
        val size = sampledVideoSize(clip, options.width)
        args += listOf("-an", "-map", clip.pictureStream, "-vf", "${pictureClock(options.fps)},scale=$size:flags=lanczos",
            "-frames:v", (maxFiles + 1).toString(), "-threads:v", "1", "-c:v", "png", "-f", "image2",
            "-start_number", "1", File(dir, "frame-%04d.png").absolutePath)
    } else {
        require(options.splitMs * clip.fps >= 1000 && ceil(clip.durationMs.toDouble() / options.splitMs) <= maxFiles) {
            "Use at least one frame per clip and at most 128 clips."
        }
        val step = seconds(options.splitMs)
        args += listOf("-map", clip.pictureStream, "-vf", "${pictureClock(clip.fps)},pad=ceil(iw/2)*2:ceil(ih/2)*2,setsar=1")
        if (clip.hasAudio) args += listOf("-map", "0:a:0", "-af", audioClock) + aacEncoder
        args += pictureEncoder(clip.bitrateKbps)
        args += listOf("-t", seconds(clip.durationMs), "-force_key_frames", "expr:gte(t,n_forced*$step)", "-map_metadata", "-1", "-map_chapters", "-1",
            "-f", "segment", "-segment_format", "mp4", "-segment_time", step,
            "-segment_time_delta", (0.5 / clip.fps).toString(), "-reset_timestamps", "1",
            "-segment_start_number", "1", File(dir, "clip-%04d.mp4").absolutePath)
    }
    runLocalMediaCommand(args, clip.durationMs, { guardStage(dir, maxFiles) }) { progress(it * 85 / 100) }
    val files = requireNotNull(dir.listFiles()).sortedBy { it.name }
    require(files.size in 1..maxFiles && files.all { it.isFile && it.extension == suffix && it.length() > 0 }) {
        "The source produced no usable frames or clips."
    }
    if (!frames) files.forEach { inspectEditMovie(it) }
    zipMedia(files, output) { progress(85 + it * 15 / 100) }
}

internal suspend fun exportBatchVideos(
    options: VideoOptions, clips: List<EditMovie>, dir: File, output: File, progress: suspend (Int) -> Unit,
) {
    val conversion = VideoOptions(VideoOperation.CONVERT, mode = options.mode)
    val files = mutableListOf<File>()
    var total = 0L
    clips.forEachIndexed { index, clip ->
        val result = File(dir, String.format(Locale.ROOT, "video-%03d.%s", index + 1, options.mode))
        writeEditedMovie(conversion, clip, null, result) { pct ->
            require(total + result.length() <= VIDEO_BYTE_LIMIT) { "The converted batch exceeds the supported file size." }
            progress(((index * 100 + pct) * 85 / clips.size) / 100)
        }
        files += result
        total += result.length()
    }
    zipMedia(files, output) { progress(85 + it * 15 / 100) }
}

private suspend fun zipMedia(files: List<File>, output: File, progress: suspend (Int) -> Unit) {
    val size = files.sumOf { it.length() }
    require(size in 1..VIDEO_BYTE_LIMIT) { "Generated files exceed the archive limit." }
    val buffer = ByteArray(64 * 1024)
    var done = 0L
    var last = -1
    ZipOutputStream(output.outputStream().buffered()).use { zip ->
        zip.setLevel(0)
        for (file in files) {
            zip.putNextEntry(ZipEntry(file.name))
            file.inputStream().use { input ->
                while (true) {
                    currentCoroutineContext().ensureActive()
                    val n = input.read(buffer)
                    if (n == -1) break
                    zip.write(buffer, 0, n)
                    done += n
                    val pct = (100 * done / size).toInt()
                    if (pct > last) { progress(pct); last = pct }
                }
            }
            zip.closeEntry()
        }
    }
}

internal suspend fun joinVideos(
    options: VideoOptions, clips: List<EditMovie>, dir: File, output: File, progress: suspend (Int) -> Unit,
) {
    val lengths = clips.map { if (options.operation == VideoOperation.MONTAGE) minOf(options.endMs, it.durationMs) else it.durationMs }
    val total = lengths.sum()
    require(total in 1..MAX_VIDEO_EDIT_MS) { "The joined timeline is limited to 30 minutes." }
    val withAudio = clips.any { it.hasAudio }
    val wide = clips.first().width and -2
    val high = clips.first().height and -2
    val fps = clips.first().fps
    val picture = "${pictureClock(fps)},scale=$wide:$high:force_original_aspect_ratio=decrease:force_divisible_by=2," +
        "pad=$wide:$high:(ow-iw)/2:(oh-ih)/2,setsar=1,tpad=stop_mode=clone:stop_duration=1"
    val parts = mutableListOf<File>()
    var done = 0L
    for ((index, clip) in clips.withIndex()) {
        currentCoroutineContext().ensureActive()
        val part = File(dir, "part-$index.mkv")
        val ms = lengths[index]
        val args = (listOf("-copyts") + clip.inputArgs).toMutableList()
        if (withAudio && !clip.hasAudio) args += listOf("-f", "lavfi", "-i", "anullsrc=r=48000:cl=stereo")
        args += listOf("-map", clip.pictureStream, "-vf", picture)
        args += pictureEncoder(clips.first().bitrateKbps)
        if (withAudio) {
            args += listOf("-map", if (clip.hasAudio) "0:a:0" else "1:a:0", "-af", "$audioClock,apad",
                "-c:a", "pcm_s16le", "-ar", "48000", "-ac", "2")
        }
        args += listOf("-t", seconds(ms)) + movieTail("matroska", part)
        runLocalMediaCommand(args, ms, { guardStage(dir, clips.size) }) {
            progress(((done + ms * it / 100) * 80 / total).toInt())
        }
        parts += part
        done += ms
    }
    // Only generated relative basenames can reach this private concat manifest.
    val manifest = File(dir, "list.ffconcat")
    manifest.writeText(parts.joinToString("\n", prefix = "ffconcat version 1.0\n", postfix = "\n") { "file '${it.name}'" })
    val args = mutableListOf("-protocol_whitelist", "file", "-f", "concat", "-safe", "1", "-i", manifest.absolutePath,
        "-map", "0:V:0", "-c:v", "copy")
    if (withAudio) args += listOf("-map", "0:a:0") + aacEncoder
    args += movieTail("mp4", output)
    runLocalMediaCommand(args, total, { require(output.length() <= VIDEO_BYTE_LIMIT) { "Joined video exceeds the supported file size." } }) {
        progress(80 + it / 5)
    }
    verifyEditResult(output, wide, high, total, fps, withAudio)
}
