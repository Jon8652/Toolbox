package dev.toolbox.core.processing

import java.io.File

val tableFormats = listOf("CSV", "TSV", "JSON", "XLSX")
val textEncodings = listOf("UTF-8", "UTF-16LE", "UTF-16BE", "windows-1252", "ISO-8859-1", "US-ASCII")

enum class TextOperation(
    val kind: String,
    val title: String,
    val modes: List<String> = emptyList(),
) {
    COUNT("text_count", "Count text"),
    DIFF("text_diff", "Compare text"),
    CASE("text_case", "Convert case", listOf("Uppercase", "Lowercase", "Title case")),
    REPLACE("text_replace", "Find and replace"),
    SORT("text_sort", "Sort lines", listOf("Ascending", "Descending")),
    DEDUP("text_dedup", "Remove duplicate lines"),
    TRIM("text_trim", "Trim whitespace"),
    NUMBER("text_number", "Line numbers", listOf("Add", "Remove")),
    WRAP("text_wrap", "Wrap or unwrap lines", listOf("Wrap", "Unwrap")),
    JOIN_SPLIT("text_join_split", "Join or split lines", listOf("Join", "Split")),
    FREQUENCY("text_frequency", "Word frequency"),
    BASE64("text_base64", "Base64 text", listOf("Encode", "Decode")),
    URL("text_url", "URL encoding", listOf("Encode", "Decode")),
    NEWLINES("text_newlines", "Convert line endings", listOf("LF", "CRLF", "CR")),
    DELIMITER(
        "text_delimiter",
        "Convert table delimiter",
        listOf("CSV to TSV", "TSV to CSV", "CSV to semicolon", "Semicolon to CSV"),
    ),
    REGEX("text_regex", "Regex find and replace", listOf("Find", "Replace")),
    JSON("text_json", "Format or validate JSON", listOf("Format JSON", "Validate JSON")),
    XML("text_xml", "Format or validate XML", listOf("Format XML", "Validate XML")),
    YAML("text_yaml", "Format or validate YAML", listOf("Format YAML", "Validate YAML")),
    MARKDOWN("text_markdown", "Markdown editor", listOf("HTML", "Plain text")),
    HTML("text_html", "Convert HTML", listOf("Markdown", "Plain text")),
    ENCODING("text_encoding", "Convert text encoding", textEncodings),
    TABLE("text_table", "Convert a table", tableFormats.flatMap { from ->
        tableFormats.filter { it != from }.map { to -> "$from to $to" }
    }),
    EXTRACT_TABLE("text_extract_table", "Extract a table", listOf("CSV", "TSV", "Whitespace columns", "Pipe columns")),
    CLEAN_TABLE("text_clean_table", "Clean up a table", listOf(
        "Trim cells", "Remove empty rows", "Remove duplicate rows", "Set cell", "Delete row", "Delete column",
    )),
    SUBTITLES("video_subtitles", "Create or edit subtitles", listOf("SRT", "WebVTT"));

    companion object {
        fun fromKind(kind: String) = entries.find { it.kind == kind }
    }
}

const val TEXT_INPUT_LIMIT = 131_072
const val TEXT_OUTPUT_LIMIT = 524_288

data class TextRequest(
    val operation: TextOperation,
    val source: String,
    val comparison: String = "",
    val mode: String = operation.modes.firstOrNull().orEmpty(),
    val find: String = "",
    val replacement: String = "",
    val width: Int = 80,
    val inputEncoding: String = "UTF-8",
) {
    fun validate() {
        require(source.length <= TEXT_INPUT_LIMIT && comparison.length <= TEXT_INPUT_LIMIT) {
            "Each text input is limited to 131,072 UTF-16 units."
        }
        require(operation.modes.isEmpty() || mode in operation.modes) { "Choose a supported mode." }
        require(find.length <= 512 && replacement.length <= 1024) {
            "The search or replacement text is too long."
        }
        if (
            operation == TextOperation.REPLACE || operation == TextOperation.REGEX ||
                operation == TextOperation.JOIN_SPLIT && mode == "Split"
        ) {
            require(find.isNotEmpty()) { "Enter the text to find or split on." }
        }
        if (operation == TextOperation.WRAP && mode == "Wrap")
            require(width in 1..1024) { "Choose a width from 1 to 1,024." }
        if (operation == TextOperation.ENCODING)
            require(inputEncoding in textEncodings) { "Select a supported input encoding." }
    }

    val readsWorkbook: Boolean get() = operation == TextOperation.TABLE && mode.startsWith("XLSX to ")
    val writesWorkbook: Boolean get() = operation == TextOperation.TABLE && mode.endsWith(" to XLSX")

    val outputExtension: String get() = when (operation) {
        TextOperation.SUBTITLES -> if (mode == "SRT") "srt" else "vtt"
        TextOperation.TABLE -> mode.substringAfter(" to ").lowercase(java.util.Locale.ROOT)
        TextOperation.EXTRACT_TABLE, TextOperation.CLEAN_TABLE -> "csv"
        TextOperation.MARKDOWN -> if (mode == "HTML") "html" else "txt"
        TextOperation.HTML -> if (mode == "Markdown") "md" else "txt"
        TextOperation.JSON, TextOperation.XML, TextOperation.YAML ->
            if (mode.startsWith("Format ")) kindExtension() else "txt"
        TextOperation.DELIMITER -> if (mode.endsWith("TSV")) "tsv" else "csv"
        else -> "txt"
    }

    private fun kindExtension() = operation.kind.removePrefix("text_")

    val outputMime: String get() = when (outputExtension) {
        "xlsx" -> "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet"
        "vtt" -> "text/vtt"
        "srt" -> "application/x-subrip"
        "csv" -> "text/csv"
        "tsv" -> "text/tab-separated-values"
        "json" -> "application/json"
        "xml" -> "application/xml"
        "yaml" -> "application/yaml"
        "html" -> "text/html"
        "md" -> "text/markdown"
        else -> "text/plain"
    }
}

fun interface TextProcessor {
    fun transform(request: TextRequest): String
    fun writeResult(request: TextRequest, output: File) {
        output.writeText(transform(request), Charsets.UTF_8)
    }
}
