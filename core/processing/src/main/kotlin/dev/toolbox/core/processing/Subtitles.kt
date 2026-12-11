package dev.toolbox.core.processing

import java.util.Locale

data class SubtitleCue(val startMs: Long, val endMs: Long, val text: String)

object Subtitles {
    private val timing = Regex("""(\S+)\s+-->\s+(\S+)""")
    private val clock = Regex("""(?:(\d{1,2}):)?(\d{2}):(\d{2})([.,])(\d{3})""")

    fun read(input: String): List<SubtitleCue> {
        require(input.length <= 32_768) { "Subtitles exceed 32,768 characters." }
        val lines = input.removePrefix("\uFEFF").replace("\r\n", "\n").replace('\r','\n').split('\n')
        val vtt = lines.firstOrNull()?.trimEnd() == "WEBVTT"
        var index = if (vtt) 1 else 0
        require(!vtt || lines.getOrNull(index).isNullOrBlank()) { "Leave a blank line after WEBVTT." }
        val cues = mutableListOf<SubtitleCue>()
        while (index < lines.size) {
            if (lines[index].isBlank()) { index++; continue }
            if ("-->" !in lines[index]) index++
            val range = timing.matchEntire(lines.getOrNull(index++).orEmpty().trim())
            require(range != null) { "Expected start --> end for cue ${cues.size + 1}." }
            val start = parseTime(range.groupValues[1], vtt)
            val end = parseTime(range.groupValues[2], vtt)
            val first = index
            while (index < lines.size && lines[index].isNotBlank()) index++
            val content = lines.subList(first, index).joinToString("\n")
            require(end > start && (cues.isEmpty() || start >= cues.last().startMs)) { "Use increasing cue starts and a later end for each cue." }
            require(content.isNotBlank() && content.length <= 1024 && "-->" !in content && '<' !in content) {
                "Use plain subtitle text up to 1,024 characters per cue, without timing arrows or markup."
            }
            val text = if (vtt) content.replace("&gt;", ">").replace("&amp;", "&") else content
            cues += SubtitleCue(start, end, text)
            require(cues.size <= 512) { "A subtitle file may contain up to 512 cues." }
        }
        require(cues.isNotEmpty()) { "Enter at least one timed subtitle cue." }
        return cues
    }

    private fun parseTime(raw: String, vtt: Boolean): Long {
        val match = clock.matchEntire(raw)
        require(match != null && match.groupValues[4] == if (vtt) "." else ",") { "Use a subtitle timestamp with milliseconds." }
        val (hours, minutes, seconds, _, millis) = match.destructured
        require((vtt || hours.isNotEmpty()) && minutes.toInt() < 60 && seconds.toInt() < 60) { "Invalid subtitle timestamp." }
        return ((hours.toLongOrNull() ?: 0) * 3600 + minutes.toInt() * 60 + seconds.toInt()) * 1000 + millis.toInt()
    }

    fun render(cues: List<SubtitleCue>, vtt: Boolean): String = buildString {
        if (vtt) append("WEBVTT\n\n")
        cues.forEachIndexed { index, cue ->
            require(cue.startMs in 0..359_999_999L && cue.endMs in cue.startMs + 1..359_999_999L &&
                (index == 0 || cues[index-1].startMs <= cue.startMs)) { "Choose increasing cue times within 100 hours." }
            require(cue.text.isNotBlank() && cue.text.length <= 1024 && cue.text.lines().none(String::isBlank) &&
                "-->" !in cue.text && '<' !in cue.text) { "Enter plain cue text without blank lines, markup or timing arrows." }
            if (index > 0) append('\n')
            if (!vtt) appendLine(index + 1)
            append(timestamp(cue.startMs, vtt)).append(" --> ").appendLine(timestamp(cue.endMs, vtt))
            appendLine(if (vtt) cue.text.replace("&","&amp;").replace(">", "&gt;") else cue.text)
        }
    }

    private fun timestamp(ms: Long, vtt: Boolean): String = String.format(Locale.ROOT, "%02d:%02d:%02d%s%03d",
        ms / 3_600_000, ms / 60_000 % 60, ms / 1000 % 60, if (vtt) "." else ",", ms % 1000)
}
