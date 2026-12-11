package dev.toolbox.feature.video

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.RectF
import android.media.MediaMetadataRetriever
import dev.toolbox.core.media.runLocalMediaCommand
import dev.toolbox.core.processing.VideoOptions
import dev.toolbox.core.processing.estimatePictureKbps
import dev.toolbox.feature.image.decodePrintImage
import java.io.File
import java.io.IOException
import java.nio.file.Files
import java.util.Locale
import kotlin.math.roundToInt
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive

private const val THUMBNAIL_LONG_EDGE = 320
private const val LABEL_HEIGHT = 28
private const val SLIDESHOW_FPS = 12

private fun Canvas.fitImage(image: Bitmap, left: Int, top: Int, width: Int, height: Int, paint: Paint) {
    val scale = minOf(width.toFloat() / image.width, height.toFloat() / image.height)
    val x = left + (width - image.width * scale) / 2
    val y = top + (height - image.height * scale) / 2
    drawBitmap(image, null, RectF(x, y, x + image.width * scale, y + image.height * scale), paint)
}

private fun writePng(image: Bitmap, file: File) {
    file.outputStream().buffered().use { stream ->
        if (!image.compress(Bitmap.CompressFormat.PNG, 100, stream)) throw IOException("Could not write the picture.")
    }
}

internal suspend fun createStoryboard(options: VideoOptions, input: File, output: File, progress: suspend (Int) -> Unit) {
    val clip = inspectEditMovie(input)
    if (!clip.multiplePictures) return drawStoryboard(options, clip, input, output, progress)
    // Android's frame retriever cannot select a track. Isolate the same moving picture as the
    // encoder first, otherwise it may return cover art or an alternate angle for every frame.
    val isolated = File.createTempFile("storyboard-picture-", ".tmp", output.absoluteFile.parentFile)
    try {
        if (clip.mp4TrackId != null) {
            Mp4VideoTimeline.read(input).copyPictureChunks(input, isolated) { progress(it / 4) }
        } else {
            videoUnavailableReason()?.let { throw IOException(it) }
            val args = listOf("-copyts") + clip.inputArgs + listOf("-map", clip.pictureStream,
                "-c:v", "copy", "-map_metadata", "-1", "-map_chapters", "-1",
                "-fs", VIDEO_BYTE_LIMIT.toString(), "-f", "matroska", isolated.absolutePath)
            runLocalMediaCommand(args, clip.durationMs, {}) { progress(it / 4) }
        }
        drawStoryboard(options, clip, isolated, output) { progress(25 + it * 3 / 4) }
    } finally { isolated.delete() }
}

private suspend fun drawStoryboard(options: VideoOptions, clip: EditMovie, input: File, output: File, progress: suspend (Int) -> Unit) {
    val columns = options.columns
    val count = options.frameCount
    val rows = (count + columns - 1) / columns
    val scale = THUMBNAIL_LONG_EDGE.toDouble() / maxOf(clip.width, clip.height)
    val imageHeight = (clip.height * scale).roundToInt().coerceAtLeast(1)
    val label = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.WHITE; textSize = 18f }
    val labelWidth = label.measureText("00:00.000").roundToInt() + 16
    val cellWidth = maxOf((clip.width * scale).roundToInt(), labelWidth)
    val cellHeight = imageHeight + LABEL_HEIGHT
    val sheet = Bitmap.createBitmap(columns * cellWidth, rows * cellHeight, Bitmap.Config.ARGB_8888)
    try {
        val canvas = Canvas(sheet)
        canvas.drawColor(Color.BLACK)
        val picture = Paint(Paint.FILTER_BITMAP_FLAG)
        val reader = MediaMetadataRetriever()
        try {
            input.inputStream().use { reader.setDataSource(it.fd) }
            for (index in 0 until count) {
                currentCoroutineContext().ensureActive()
                val positionMs = clip.durationMs * (2 * index + 1) / (2 * count)
                val frame = reader.getFrameAtTime(positionMs * 1000, MediaMetadataRetriever.OPTION_CLOSEST)
                    ?: throw IOException("Android could not read a storyboard frame.")
                val x = (index % columns) * cellWidth
                val y = (index / columns) * cellHeight
                try {
                    canvas.fitImage(frame, x, y, cellWidth, imageHeight, picture)
                } finally { frame.recycle() }
                val time = String.format(Locale.ROOT, "%02d:%02d.%03d", positionMs / 60_000, positionMs / 1000 % 60, positionMs % 1000)
                canvas.drawText(time, x + 8f, y + imageHeight + 20f, label)
                progress((index + 1) * 95 / count)
            }
        } finally { reader.release() }
        currentCoroutineContext().ensureActive()
        writePng(sheet, output)
    } finally { sheet.recycle() }
}

internal suspend fun createSlideshow(options: VideoOptions, inputs: List<File>, output: File, progress: suspend (Int) -> Unit) {
    videoUnavailableReason()?.let { throw IOException(it) }
    val stage = Files.createTempDirectory(output.absoluteFile.parentFile.toPath(), "slideshow-").toFile()
    try {
        val slide = Bitmap.createBitmap(options.width, options.height, Bitmap.Config.ARGB_8888)
        try {
            val canvas = Canvas(slide)
            val paint = Paint(Paint.FILTER_BITMAP_FLAG)
            var stagedBytes = 0L
            inputs.forEachIndexed { index, file ->
                currentCoroutineContext().ensureActive()
                val image = decodePrintImage(file, maxOf(options.width, options.height))
                try {
                    canvas.drawColor(Color.BLACK)
                    canvas.fitImage(image, 0, 0, options.width, options.height, paint)
                } finally { image.recycle() }
                val part = File(stage, String.format(Locale.ROOT, "slide-%03d.png", index))
                writePng(slide, part)
                stagedBytes += part.length()
                require(stagedBytes <= VIDEO_BYTE_LIMIT) { "The prepared slide images exceed the supported file size." }
                progress((index + 1) * 35 / inputs.size)
            }
        } finally { slide.recycle() }
        val duration = inputs.size * options.slideSeconds * 1000L
        val frames = inputs.size * options.slideSeconds * SLIDESHOW_FPS
        // Hold the last picture through its complete interval. The frame limit fixes the exact end time.
        val bitrate = estimatePictureKbps(options.width, options.height, SLIDESHOW_FPS).coerceIn(64, 20_000)
        val args = listOf("-threads", "1", "-protocol_whitelist", "file", "-f", "image2", "-c:v", "png",
            "-framerate", "1/${options.slideSeconds}", "-start_number", "0", "-i", File(stage, "slide-%03d.png").absolutePath,
            "-map", "0:v:0", "-an", "-vf", "tpad=stop_mode=clone:stop=1,fps=$SLIDESHOW_FPS,setsar=1",
            "-frames:v", frames.toString()) + pictureEncoder(bitrate) + movieTail("mp4", output)
        runLocalMediaCommand(args, duration, { require(output.length() <= VIDEO_BYTE_LIMIT) { "The slideshow exceeds the supported file size." } }) {
            progress(35 + 64 * it / 100)
        }
        verifyEditResult(output, options.width, options.height, duration, SLIDESHOW_FPS, false)
    } finally { stage.deleteRecursively() }
}
