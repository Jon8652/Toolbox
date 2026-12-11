package dev.toolbox.feature.video

import dev.toolbox.core.media.runLocalMediaCommand

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Typeface
import android.text.Layout
import android.text.StaticLayout
import android.text.TextPaint
import dev.toolbox.core.processing.Subtitles
import java.io.File
import java.nio.ByteBuffer
import java.nio.file.Files
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive

/** Rasterize text locally. User-entered caption text never enters an FFmpeg expression. */
internal suspend fun burnSubtitles(input: File, subtitles: File, output: File, progress: suspend (Int) -> Unit) {
    val clip = inspectEditMovie(input)
    require(subtitles.length() in 1..131_072) { "Choose a UTF-8 subtitle file up to 128 KiB." }
    val text = Charsets.UTF_8.newDecoder().decode(ByteBuffer.wrap(subtitles.readBytes())).toString()
    val cues = Subtitles.read(text)
    require(cues.size <= 24 && cues.last().endMs <= clip.durationMs &&
        cues.zipWithNext().all { (first, next) -> first.endMs <= next.startMs }) {
        "Burn in up to 24 nonoverlapping cues within the picture duration."
    }
    val directory = Files.createTempDirectory(output.absoluteFile.parentFile.toPath(), "captions-").toFile()
    try {
        val args = (listOf("-copyts") + clip.inputArgs).toMutableList()
        val graph = StringBuilder("[${clip.pictureStream}]fps=${clip.fps}:start_time=0,pad=ceil(iw/2)*2:ceil(ih/2)*2[base]")
        var previous = "base"
        var pixels = 0L
        for ((index, cue) in cues.withIndex()) {
            currentCoroutineContext().ensureActive()
            val image = File(directory, "cue-$index.png")
            pixels += drawCue(clip, cue.text, image)
            require(pixels <= 8_000_000) { "The caption images exceed eight million pixels in total." }
            args += listOf("-threads", "1", "-protocol_whitelist", "file", "-f", "png_pipe", "-i", image.absolutePath)
            val next = "v$index"
            graph.append(";[$previous][${index+1}:v]overlay=0:H-h:eof_action=repeat:enable='gte(t,")
                .append(seconds(cue.startMs)).append(")*lt(t,").append(seconds(cue.endMs)).append(")'[$next]")
            previous = next
        }
        args += listOf("-filter_complex", graph.toString(), "-map", "[$previous]")
        if (clip.hasAudio) args += listOf("-map", "0:a:0", "-c:a", "copy") else args += "-an"
        args += listOf("-t", seconds(clip.durationMs))
        args += pictureEncoder(clip.bitrateKbps)
        args += movieTail("mp4", output)
        runLocalMediaCommand(args, clip.durationMs, { require(output.length() <= VIDEO_BYTE_LIMIT) { "The result exceeds the supported file size." } }, progress)
        inspectEditMovie(output)
    } finally {
        directory.deleteRecursively()
    }
}

private fun drawCue(clip: EditMovie, text: String, file: File): Long {
    val margin = (clip.width / 40).coerceAtLeast(1)
    val lineWidth = clip.width - 2 * margin
    require(lineWidth >= 4) { "The picture is too narrow for captions." }
    val paint = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.WHITE
        typeface = Typeface.create("sans-serif", Typeface.BOLD)
        textSize = (clip.height / 18f).coerceIn(8f, 64f)
    }
    val layout = StaticLayout.Builder.obtain(text, 0, text.length, paint, lineWidth)
        .setAlignment(Layout.Alignment.ALIGN_CENTER).setIncludePad(false).build()
    val height = layout.height + 2 * margin
    require(layout.lineCount <= 3 && height <= clip.height) { "Shorten the cue to fit three lines within the picture." }
    val bitmap = Bitmap.createBitmap(clip.width, height, Bitmap.Config.ARGB_8888)
    try {
        val canvas = Canvas(bitmap)
        canvas.drawColor(Color.argb(192, 0, 0, 0))
        canvas.translate(margin.toFloat(), margin.toFloat())
        layout.draw(canvas)
        file.outputStream().use { check(bitmap.compress(Bitmap.CompressFormat.PNG, 100, it)) }
    } finally {
        bitmap.recycle()
    }
    return clip.width.toLong() * height
}
