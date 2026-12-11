package dev.toolbox.feature.text

import com.google.gson.JsonArray
import com.google.gson.JsonElement
import com.google.gson.JsonParser
import dev.toolbox.core.processing.TEXT_INPUT_LIMIT
import dev.toolbox.core.processing.TEXT_OUTPUT_LIMIT

internal const val TABLE_ROWS = 4096
internal const val TABLE_COLUMNS = 256
internal const val TABLE_CELLS = 16_384
internal typealias Rows = List<List<String>>

internal fun checkGrid(rows: Rows): Rows {
    require(rows.size <= TABLE_ROWS && rows.all { it.size in 1..TABLE_COLUMNS } &&
        rows.sumOf { it.size.toLong() } <= TABLE_CELLS) {
        "Tables support up to 4,096 rows, 256 columns and 16,384 cells."
    }
    return rows
}

/** All table cells are text. The editor represents a selected workbook as CSV. */
object TableData {
    fun printableWorkbookRows(bytes: ByteArray): List<List<String>> = readWorkbook(bytes, forPrint = true)

    fun convert(source: String, mode: String): String {
        val input = mode.substringBefore(" to ")
        val output = mode.substringAfter(" to ")
        require(input != output && input in formats && output in formats) { "Choose a supported table conversion." }
        val rows = when (input) {
            "JSON" -> readJsonTable(source)
            "TSV" -> readDelimited(source, '\t')
            else -> readDelimited(source, ',')
        }
        val result = when (output) {
            "JSON" -> JsonArray().also { document ->
                rows.forEach { row -> document.add(JsonArray().also { cells -> row.forEach(cells::add) }) }
            }.toString()
            "TSV" -> writeDelimited(rows, '\t')
            else -> writeDelimited(rows, ',')
        }
        require(result.length <= TEXT_OUTPUT_LIMIT) { "The converted table exceeds the output limit." }
        return result
    }

    fun importWorkbook(bytes: ByteArray): String = writeDelimited(readWorkbook(bytes), ',').also {
        require(it.length <= TEXT_INPUT_LIMIT) { "The workbook exceeds the text editor limit." }
    }

    fun exportWorkbook(previewCsv: String): ByteArray = writeWorkbook(readDelimited(previewCsv, ','))

    fun previewCells(source: String): List<List<String>> =
        readDelimited(source, ',').take(25).map { it.take(8) }

    fun extract(source: String, mode: String): String {
        val rows = when (mode) {
            "CSV" -> readDelimited(source, ',')
            "TSV" -> readDelimited(source, '\t')
            "Whitespace columns", "Pipe columns" -> {
                val lines = source.lineSequence().filter { it.isNotBlank() }
                checkGrid(lines.map { line ->
                    if (mode == "Whitespace columns") line.trim().split(whitespace)
                    else line.trim().removePrefix("|").removeSuffix("|").split('|').map { it.trim() }
                }.toList())
            }
            else -> throw IllegalArgumentException("Choose a table extraction mode.")
        }
        return writeDelimited(rows, ',')
    }

    fun clean(source: String, mode: String, find: String, replacement: String): String {
        val rows = readDelimited(source, ',')
        fun rowIndex(value: String) = index(value, rows.size, "row")
        val result = when (mode) {
            "Trim cells" -> rows.map { row -> row.map(String::trim) }
            "Remove empty rows" -> rows.filter { row -> row.any(String::isNotBlank) }
            "Remove duplicate rows" -> rows.distinct()
            "Set cell" -> {
                val address = find.split(',')
                require(address.size == 2) { "Enter a one-based row,column address." }
                val row = rowIndex(address[0])
                val column = index(address[1], rows[row].size, "column")
                rows.mapIndexed { i, record ->
                    if (i == row) record.mapIndexed { j, value -> if (j == column) replacement else value }
                    else record
                }
            }
            "Delete row" -> {
                val row = rowIndex(find)
                rows.filterIndexed { i, _ -> i != row }
            }
            "Delete column" -> {
                val width = rows.maxOfOrNull { it.size } ?: 0
                val column = index(find, width, "column")
                if (width == 1) emptyList() else rows.map { row ->
                    row.filterIndexed { i, _ -> i != column }.ifEmpty { listOf("") }
                }
            }
            else -> throw IllegalArgumentException("Choose a table cleanup mode.")
        }
        return writeDelimited(result, ',')
    }

    private fun index(raw: String, count: Int, type: String): Int {
        val n = raw.trim().toIntOrNull()
        require(n != null && n in 1..count) { "Choose an existing $type, starting at 1." }
        return n - 1
    }

    private val formats = setOf("CSV", "TSV", "JSON", "XLSX")
    private val whitespace = Regex("[\\t ]+")
}

private fun readJsonTable(source: String): Rows {
    processJson(source, false)
    val document = JsonParser.parseString(source)
    require(document.isJsonArray) { "Use a JSON array of rows or objects." }
    val array = document.asJsonArray
    fun cell(value: JsonElement) = when {
        value.isJsonNull -> ""
        value.isJsonPrimitive -> value.asString
        else -> throw IllegalArgumentException("Cells must contain a string, number, boolean or null.")
    }
    if (array.size() > 0 && array[0].isJsonObject) {
        require(array.size() < TABLE_ROWS && array.all { it.isJsonObject }) { "Choose at most 4,095 object rows." }
        val keys = linkedSetOf<String>()
        for (obj in array) keys.addAll(obj.asJsonObject.keySet())
        require(keys.size in 1..TABLE_COLUMNS && keys.size * (array.size() + 1) <= TABLE_CELLS) { "The table exceeds the column or cell limit." }
        return listOf(keys.toList()) + array.map { row -> keys.map { row.asJsonObject.get(it)?.let(::cell).orEmpty() } }
    }
    return checkGrid(array.map { row ->
        require(row.isJsonArray) { "Use arrays for every row." }
        row.asJsonArray.map(::cell)
    })
}

internal fun readDelimited(source: String, delimiter: Char): Rows {
    if (source.isEmpty()) return emptyList()
    val rows = mutableListOf<List<String>>()
    var row = mutableListOf<String>()
    var index = 0
    var count = 0
    while (true) {
        require(++count <= TABLE_CELLS && row.size < TABLE_COLUMNS && rows.size < TABLE_ROWS) {
            "The table exceeds its row, column or cell limit."
        }
        val value = StringBuilder()
        if (source.getOrNull(index) == '"') {
            index++
            while (true) {
                require(index < source.length) { "A quoted cell is missing its closing quote." }
                val c = source[index++]
                if (c != '"') value.append(c)
                else if (source.getOrNull(index) == '"') { index++; value.append('"') }
                else break
            }
        } else {
            while (index < source.length) {
                val c = source[index]
                if (c == delimiter || c == '\n' || c == '\r') break
                require(c != '"') { "Quote the entire field containing a quote." }
                value.append(c)
                index++
            }
        }
        row.add(value.toString())
        if (index == source.length) { rows.add(row); break }
        when (val separator = source[index++]) {
            delimiter -> Unit
            '\r', '\n' -> {
                if (separator == '\r' && source.getOrNull(index) == '\n') index++
                rows.add(row)
                if (index == source.length) break
                row = mutableListOf()
            }
            else -> throw IllegalArgumentException("Unexpected character after quoted cell.")
        }
    }
    return rows
}

internal fun writeDelimited(rows: Rows, delimiter: Char): String = buildString {
    for ((i, row) in rows.withIndex()) {
        if (i > 0) append("\r\n")
        for ((j, cell) in row.withIndex()) {
            if (j > 0) append(delimiter)
            if (row.size == 1 && cell.isEmpty() || cell.any { it == delimiter || it in "\"\r\n" })
                append('"').append(cell.replace("\"", "\"\"")).append('"')
            else append(cell)
        }
        require(length <= TEXT_OUTPUT_LIMIT) { "The table exceeds the output limit." }
    }
}
