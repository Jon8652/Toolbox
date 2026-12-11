package dev.toolbox.feature.audio

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import java.io.DataInputStream
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.Locale
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive

internal fun formatAudioTime(ms: Long): String = String.format(Locale.ROOT, "%02d:%02d:%02d.%03d",
    ms / 3_600_000, ms / 60_000 % 60, ms / 1000 % 60, ms % 1000)

internal data class TimedNote(val ms: Long, val text: String)

internal fun parseAudioNotes(value: String): List<TimedNote> {
    require(value.length <= 32_768) { "Use up to 32,768 characters of notes." }
    val notes = mutableListOf<TimedNote>()
    for (line in value.lineSequence().filter(String::isNotBlank)) {
        val bar = line.indexOf('|')
        val ms = line.takeIf { bar > 0 }?.substring(0, bar)?.trim()?.toLongOrNull()
        require(ms != null && ms in 0..1_800_000) { "Use milliseconds | note on each line." }
        require(notes.isEmpty() || ms >= notes.last().ms) { "Put notes in playback order." }
        val text = line.substring(bar + 1).trim()
        require(text.isNotBlank() && text.none { it.isISOControl() }) { "Enter a single line of text for each timestamp." }
        require(notes.size < 1024) { "Use up to 1024 notes per export." }
        notes += TimedNote(ms, text)
    }
    require(notes.isNotEmpty()) { "Enter at least one timestamped note." }
    return notes
}

private const val WIDTH = 1200
private const val LEFT = 76
private const val RIGHT = WIDTH - 22
private const val COLUMNS = RIGHT - LEFT

internal suspend fun drawWaveform(
    pcm: File, rate: Int, channels: Int, output: File, progress: suspend (Int) -> Unit,
) {
    val frames = pcm.length() / (2 * channels)
    require(frames > 0 && channels in 1..2) { "Empty audio waveform." }
    val minima = Array(channels) { IntArray(COLUMNS) { Int.MAX_VALUE } }
    val maxima = Array(channels) { IntArray(COLUMNS) { Int.MIN_VALUE } }
    val raw = ByteBuffer.allocate(64 * 1024).order(ByteOrder.LITTLE_ENDIAN)
    DataInputStream(pcm.inputStream().buffered()).use { input ->
        var frame = 0L
        while (frame < frames) {
            currentCoroutineContext().ensureActive()
            val count = minOf(frames - frame, (raw.capacity() / (2 * channels)).toLong()).toInt()
            input.readFully(raw.array(), 0, count * 2 * channels)
            raw.rewind()
            repeat(count) {
                val col = (frame * COLUMNS / frames).toInt()
                for (ch in 0 until channels) {
                    val sample = raw.short.toInt()
                    minima[ch][col] = minOf(minima[ch][col], sample)
                    maxima[ch][col] = maxOf(maxima[ch][col], sample)
                }
                frame++
            }
            progress((frame * 95 / frames).toInt())
        }
    }
    val height = if (channels == 1) 300 else 500
    val bitmap = Bitmap.createBitmap(WIDTH, height, Bitmap.Config.ARGB_8888)
    try {
        val canvas = Canvas(bitmap)
        canvas.drawColor(Color.WHITE)
        val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply { textSize = 20f }
        val laneHeight = (height - 60f) / channels
        for (ch in 0 until channels) {
            val mid = 8f + laneHeight * (ch + .5f)
            val amplitude = (laneHeight / 2 - 7f) / 32768
            paint.color = Color.rgb(194, 203, 207)
            canvas.drawLine(LEFT.toFloat(), mid, RIGHT.toFloat(), mid, paint)
            paint.color = Color.rgb(39, 53, 62)
            canvas.drawText(if (channels == 1) "Mono" else if (ch == 0) "L" else "R", 8f, mid + 6f, paint)
            paint.color = Color.rgb(0, 102, 101)
            for (i in 0 until COLUMNS) {
                if (minima[ch][i] > maxima[ch][i]) continue
                val top = mid - maxima[ch][i] * amplitude
                val bottom = mid - minima[ch][i] * amplitude
                canvas.drawRect((LEFT + i).toFloat(), top, (LEFT + i + 1).toFloat(), maxOf(top + 1, bottom), paint)
            }
        }
        val duration = (frames * 1000 + rate - 1) / rate
        paint.color = Color.rgb(39, 53, 62)
        for (i in 0..4) {
            paint.textAlign = when (i) { 0 -> Paint.Align.LEFT; 4 -> Paint.Align.RIGHT; else -> Paint.Align.CENTER }
            val x = LEFT + i * COLUMNS / 4f
            canvas.drawText(formatAudioTime(duration * i / 4), x, height - 11f, paint)
        }
        currentCoroutineContext().ensureActive()
        output.outputStream().buffered().use {
            check(bitmap.compress(Bitmap.CompressFormat.PNG, 100, it)) { "Could not save the waveform." }
        }
    } finally { bitmap.recycle() }
}
