package dev.toolbox.feature.text

import dev.toolbox.core.processing.ProcessingLimits
import org.w3c.dom.Element
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.net.URI
import java.util.zip.ZipEntry
import java.util.zip.ZipInputStream
import java.util.zip.ZipOutputStream

private const val SHEET = "http://schemas.openxmlformats.org/spreadsheetml/2006/main"
private const val REL = "http://schemas.openxmlformats.org/officeDocument/2006/relationships"
private const val PACKAGE = "http://schemas.openxmlformats.org/package/2006/relationships"
private const val TYPES = "http://schemas.openxmlformats.org/package/2006/content-types"
private const val WORKBOOK_TYPE = "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet.main+xml"
private const val WORKSHEET_TYPE = "application/vnd.openxmlformats-officedocument.spreadsheetml.worksheet+xml"
private const val PART_BYTES = 2 * 1024 * 1024
private val reference = Regex("([A-Z]{1,3})([1-9][0-9]{0,6})")
private val excelEscape = Regex("_x([0-9a-fA-F]{4})_")

private fun zipParts(bytes: ByteArray): Map<String, ByteArray> {
    require(bytes.size in 1..ProcessingLimits.WORKBOOK_BYTES) { "XLSX input is limited to 6 MiB." }
    val parts = mutableMapOf<String, ByteArray>()
    val names = mutableSetOf<String>()
    val chunk = ByteArray(8192)
    var total = 0
    ZipInputStream(ByteArrayInputStream(bytes)).use { zip ->
        while (true) {
            val part = zip.nextEntry ?: break
            require(names.add(part.name) && names.size <= 128) { "Duplicate or excessive workbook parts." }
            require(part.name.length <= 512 && !part.name.startsWith('/') && '\\' !in part.name &&
                part.name.split('/').none { it == "." || it == ".." }) { "Invalid workbook part name." }
            val xml = part.name.endsWith(".xml") || part.name.endsWith(".rels")
            val output = if (xml) ByteArrayOutputStream() else null
            var size = 0
            while (true) {
                val n = zip.read(chunk)
                if (n < 0) break
                size += n
                total += n
                require(size <= PART_BYTES && total <= 6 * 1024 * 1024) { "The expanded workbook exceeds its size limit." }
                output?.write(chunk, 0, n)
            }
            if (output != null) parts[part.name] = output.toByteArray()
        }
    }
    return parts
}

internal fun readWorkbook(bytes: ByteArray, forPrint: Boolean = false): Rows {
    val parts = zipParts(bytes)
    fun root(path: String, ns: String, name: String): Element {
        val bytesXml = requireNotNull(parts[path]) { "Missing workbook part." }
        val data = decodeUtf8(bytesXml).removePrefix("\uFEFF")
        val element = readLocalXml(data, 70_000).documentElement
        require(element.localName == name && element.namespaceURI == ns) { "Unexpected workbook XML." }
        return element
    }
    fun resolve(base: String, relationship: Element): String {
        require(relationship.getAttribute("TargetMode").ifEmpty { "Internal" } == "Internal") { "External workbook parts are unsupported." }
        val target = URI(relationship.getAttribute("Target"))
        require(!target.isAbsolute && target.authority == null && target.fragment == null && target.query == null) { "Invalid workbook relationship." }
        val path = URI("/$base").resolve(target).normalize().path.removePrefix("/")
        require(path in parts) { "Referenced workbook part is missing." }
        return path
    }
    val packageRels = root("_rels/.rels", PACKAGE, "Relationships")
    val workbookRel = packageRels.elements(PACKAGE, "Relationship").singleOrNull { it.getAttribute("Type") == "$REL/officeDocument" }
    val workbookPath = resolve("", requireNotNull(workbookRel) { "Expected one workbook." })
    val contentTypes = root("[Content_Types].xml", TYPES, "Types")
    require(contentTypes.elements(TYPES, "Override").any {
        it.getAttribute("PartName") == "/$workbookPath" && it.getAttribute("ContentType") == WORKBOOK_TYPE
    }) { "Choose a standard .xlsx workbook." }
    val workbook = root(workbookPath, SHEET, "workbook")
    val sheet = workbook.elements(SHEET, "sheets").singleOrNull()?.elements(SHEET, "sheet")?.singleOrNull()
    require(sheet != null) { "Choose a workbook with exactly one worksheet." }
    val sheetId = sheet.getAttributeNS(REL, "id")
    val relPath = workbookPath.substringBeforeLast('/', "").let { if (it.isEmpty()) "" else "$it/" } +
        "_rels/" + workbookPath.substringAfterLast('/') + ".rels"
    val rels = root(relPath, PACKAGE, "Relationships").elements(PACKAGE, "Relationship").toList()
    val worksheetRel = rels.singleOrNull { it.getAttribute("Id") == sheetId && it.getAttribute("Type") == "$REL/worksheet" }
    val worksheet = root(resolve(workbookPath, requireNotNull(worksheetRel) { "Unsupported sheet type or relationship." }), SHEET, "worksheet")
    if (forPrint) {
        val hiddenColumns = worksheet.elements(SHEET,"cols").flatMap { it.elements(SHEET,"col") }
            .any { it.getAttribute("hidden") in setOf("1", "true") }
        require(!hiddenColumns && sheet.getAttribute("state") in setOf("", "visible") &&
            listOf("drawing","legacyDrawing","oleObjects","mergeCells").none { worksheet.elements(SHEET,it).any() }) {
            "Choose a visible values-only sheet without hidden columns, merged cells or embedded objects."
        }
    }
    val stringsRel = rels.singleOrNull { it.getAttribute("Type") == "$REL/sharedStrings" }
    val strings = stringsRel?.let {
        root(resolve(workbookPath, it), SHEET, "sst").elements(SHEET, "si").map(::spreadsheetText).toList()
    } ?: emptyList()
    require(strings.size <= TABLE_CELLS) { "Too many workbook strings." }
    val sheetData = worksheet.elements(SHEET, "sheetData").singleOrNull()
    require(sheetData != null) { "The worksheet is missing its cell data." }
    val rows = mutableListOf<List<String>>()
    var cellCount = 0
    var characters = 0
    for (row in sheetData.elements(SHEET, "row")) {
        require(!forPrint || row.getAttribute("hidden") !in setOf("1", "true")) { "Hidden rows are unsupported in PDF export." }
        val rowNumber = row.getAttribute("r").let { if (it.isEmpty()) rows.size + 1 else it.toIntOrNull() }
        require(rowNumber != null && rowNumber in (rows.size + 1)..TABLE_ROWS) { "Unsupported row index." }
        while (rows.size + 1 < rowNumber) { rows.add(listOf("")); cellCount++ }
        val cells = mutableListOf<String>()
        for (c in row.elements(SHEET, "c")) {
            val ref = c.getAttribute("r")
            val column = if (ref.isEmpty()) cells.size + 1 else {
                val match = requireNotNull(reference.matchEntire(ref)) { "Invalid cell reference." }
                require(match.groupValues[2].toInt() == rowNumber) { "Cell reference disagrees with its row." }
                match.groupValues[1].fold(0) { number, letter -> number * 26 + (letter - 'A' + 1) }
            }
            require(column in (cells.size + 1)..TABLE_COLUMNS && cellCount + column <= TABLE_CELLS) { "Unsupported cell position." }
            require(c.elements(SHEET, "f").none()) { "Formula cells are unsupported. Export a values-only workbook." }
            while (cells.size + 1 < column) cells.add("")
            val stored = c.elements(SHEET, "v").singleOrNull()?.textContent.orEmpty()
            val value = when (c.getAttribute("t")) {
                "s" -> requireNotNull(stored.toIntOrNull()?.let(strings::getOrNull)) { "Invalid shared string index." }
                "inlineStr" -> c.elements(SHEET, "is").singleOrNull()?.let(::spreadsheetText).orEmpty()
                "b" -> when (stored) { "0" -> "FALSE"; "1" -> "TRUE"; else -> throw IllegalArgumentException("Invalid Boolean cell.") }
                "", "n", "d" -> stored
                "str" -> unescapeExcel(stored)
                else -> throw IllegalArgumentException("Unsupported workbook cell type.")
            }
            characters += value.length
            require(characters <= dev.toolbox.core.processing.TEXT_INPUT_LIMIT) { "The workbook exceeds the editor limit." }
            cells.add(value)
        }
        if (cells.isEmpty()) cells.add("")
        cellCount += cells.size
        require(cellCount <= TABLE_CELLS) { "Too many worksheet cells." }
        rows.add(cells)
    }
    return rows
}

private fun unescapeExcel(value: String) =
    excelEscape.replace(value) { it.groupValues[1].toInt(16).toChar().toString() }

private fun spreadsheetText(node: Element): String = unescapeExcel(buildString {
    for (child in node.children().filterIsInstance<Element>().filter { it.namespaceURI == SHEET }) {
        when (child.localName) {
            "t" -> append(child.textContent)
            "r" -> child.elements(SHEET, "t").forEach { append(it.textContent) }
        }
    }
})

private fun cellXml(value: String): String {
    val literal = excelEscape.replace(value) { "_x005F_" + it.value.drop(1) }
    return xmlEscape(buildString {
        for (ch in literal) {
            if (ch.code < 32 && ch !in "\r\n\t" || ch == '\uFFFE' || ch == '\uFFFF')
                append("_x").append(ch.code.toString(16).padStart(4, '0')).append('_')
            else append(ch)
        }
    })
}

private fun columnName(index: Int): String {
    var number = index + 1
    return buildString {
        while (number > 0) {
            number--
            append('A' + number % 26)
            number /= 26
        }
    }.reversed()
}

internal fun writeWorkbook(rows: Rows): ByteArray {
    val bytes = ByteArrayOutputStream()
    ZipOutputStream(bytes).use { zip ->
        fun part(name: String, xml: String) {
            zip.putNextEntry(ZipEntry(name))
            zip.write(xml.toByteArray(Charsets.UTF_8))
            zip.closeEntry()
        }
        part("[Content_Types].xml", """
            <Types xmlns="$TYPES">
              <Default Extension="rels" ContentType="application/vnd.openxmlformats-package.relationships+xml"/>
              <Default Extension="xml" ContentType="application/xml"/>
              <Override PartName="/xl/workbook.xml" ContentType="$WORKBOOK_TYPE"/>
              <Override PartName="/xl/worksheets/sheet1.xml" ContentType="$WORKSHEET_TYPE"/>
            </Types>
        """.trimIndent())
        fun relationship(type: String, path: String) =
            """<Relationships xmlns="$PACKAGE"><Relationship Id="rId1" Type="$REL/$type" Target="$path"/></Relationships>"""
        part("_rels/.rels", relationship("officeDocument", "xl/workbook.xml"))
        part("xl/workbook.xml", """<workbook xmlns="$SHEET" xmlns:r="$REL"><sheets><sheet name="Table" sheetId="1" r:id="rId1"/></sheets></workbook>""")
        part("xl/_rels/workbook.xml.rels", relationship("worksheet", "worksheets/sheet1.xml"))
        zip.putNextEntry(ZipEntry("xl/worksheets/sheet1.xml"))
        val writer = zip.bufferedWriter(Charsets.UTF_8)
        writer.write("""<worksheet xmlns="$SHEET"><sheetData>""")
        for ((i, row) in rows.withIndex()) {
            writer.write("""<row r="${i + 1}">""")
            for ((j, value) in row.withIndex()) {
                require(value.length <= 32_767) { "An Excel cell is limited to 32,767 UTF-16 units." }
                writer.write("""<c r="${columnName(j)}${i + 1}" t="inlineStr"><is><t xml:space="preserve">""")
                writer.write(cellXml(value))
                writer.write("</t></is></c>")
            }
            writer.write("</row>")
        }
        writer.write("</sheetData></worksheet>")
        writer.flush()
        zip.closeEntry()
    }
    return bytes.toByteArray()
}
