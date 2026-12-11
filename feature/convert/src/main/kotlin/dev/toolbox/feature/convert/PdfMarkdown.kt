package dev.toolbox.feature.convert

import java.io.Writer

/** Only the generated heading introduces markup. PDF text stays literal in CommonMark. */
internal fun Writer.writePdfMarkdownPage(pageNumber: Int, content: String) {
    if (pageNumber > 1) append('\n')
    append("## Page ").append(pageNumber.toString()).append('\n')
    var paragraphBreak = true
    for (rawLine in content.lineSequence()) {
        val line = rawLine.trim()
        if (line.isEmpty()) {
            paragraphBreak = true
            continue
        }
        if (paragraphBreak) append('\n')
        // A leading number followed by "." or ")" can open a list in Markdown.
        val leadingDigits = line.take(9).takeWhile { it in '0'..'9' }.length
        for ((index, ch) in line.withIndex()) {
            when (ch) {
                '<' -> append("&lt;")
                '>' -> append("&gt;")
                '&' -> append("&amp;")
                else -> {
                    val blockMarker = index == 0 && ch in "#+-="
                    val listMarker = index == leadingDigits && leadingDigits > 0 && ch in ".)" &&
                        (index == line.lastIndex || line[index + 1] in " \t")
                    if (blockMarker || listMarker || ch in "\\*_~|[]`") append('\\')
                    append(ch)
                }
            }
        }
        append('\n')
        paragraphBreak = false
    }
}
