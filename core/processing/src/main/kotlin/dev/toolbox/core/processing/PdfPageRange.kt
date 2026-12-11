package dev.toolbox.core.processing

const val MAX_PDF_PAGES = 2_000

private val pageSpan = Regex("""([0-9]+)(?:\s*-\s*([0-9]+))?""")

/** One-based pages in the user's order. Expanding a selection never exceeds the page count. */
fun parsePdfPages(spec: String, pageCount: Int): List<Int> {
    require(pageCount in 1..MAX_PDF_PAGES) { "Choose a PDF with 1–2,000 pages." }
    require(spec.length <= 16_384) { "Page selection is too long." }
    require(spec.isNotBlank()) { "Enter a page selection such as 1,3-5." }

    val seen = BooleanArray(pageCount + 1)
    val result = mutableListOf<Int>()
    for (token in spec.splitToSequence(',')) {
        val match = pageSpan.matchEntire(token.trim())
        requireNotNull(match) { "Enter page numbers or ascending ranges separated by commas." }
        val first = match.groupValues[1].toIntOrNull()
        val last = match.groups[2]?.let { it.value.toIntOrNull() ?: 0 } ?: first
        require(first != null && last != null && first in 1..pageCount && last in first..pageCount) {
            "Each range must run forwards within pages 1–$pageCount."
        }
        for (page in first..last) {
            require(!seen[page]) { "Page $page appears more than once." }
            seen[page] = true
            result += page
        }
    }
    return result
}
