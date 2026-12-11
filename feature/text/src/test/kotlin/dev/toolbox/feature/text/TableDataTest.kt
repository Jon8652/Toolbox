package dev.toolbox.feature.text

import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.util.zip.ZipEntry
import java.util.zip.ZipInputStream
import java.util.zip.ZipOutputStream
import org.junit.Assert.*
import org.junit.Test

class TableDataTest {
    private val csv = "name,value,flag\r\n\"x,y\",\"one\"\"two\",\r\n\"line\n2\",🐚,TRUE"
    private val tsv = "name\tvalue\tflag\r\nx,y\t\"one\"\"two\"\t\r\n\"line\n2\"\t🐚\tTRUE"
    private val json = """[["name","value","flag"],["x,y","one\"two",""],["line\n2","🐚","TRUE"]]"""

    @Test fun everyCsvTsvJsonAndXlsxDirectionPreservesCellValues() {
        val formats = mapOf("CSV" to csv, "TSV" to tsv, "JSON" to json, "XLSX" to TableData.importWorkbook(TableData.exportWorkbook(csv)))
        for ((from, input) in formats) for ((to, expected) in formats) {
            if (from == to) continue
            val result = TableData.convert(input, "$from to $to")
            val contents = if (to == "XLSX") TableData.importWorkbook(TableData.exportWorkbook(result)) else result
            assertEquals("$from to $to", expected, contents)
        }
    }

    @Test fun jsonObjectTablesBuildOrderedHeadersAndMapPrimitiveValues() {
        assertEquals("A,B,C\r\n2,,\r\n,false,true", TableData.convert("""[{"A":2,"B":null},{"B":false,"C":true}]""", "JSON to CSV"))
        for (bad in listOf("""[{"a":{} }]""", """{"a":4}""", """[{},1]""", """[[]]""")) {
            assertThrows(IllegalArgumentException::class.java) { TableData.convert(bad, "JSON to CSV") }
        }
    }

    @Test fun extractionHandlesAllFourManualLayoutsAndQuotedMultilineCells() {
        assertEquals(csv, TableData.extract(csv, "CSV"))
        assertEquals(csv, TableData.extract(tsv, "TSV"))
        assertEquals("first,second\r\ngood,morning", TableData.extract("first    second\n\n  good\tmorning", "Whitespace columns"))
        assertEquals("one,two,\r\nthree,four,", TableData.extract("| one | two |  |\n|three| four ||", "Pipe columns"))
    }

    @Test fun manualCleanupRunsEveryModeAndPreservesRaggedRows() {
        val source = "  first ,b\r\n,,\r\nabc\r\nabc"
        fun clean(mode: String, where: String = "", value: String = "") = TableData.clean(source, mode, where, value)
        assertEquals("first,b\r\n,,\r\nabc\r\nabc", clean("Trim cells"))
        assertEquals("  first ,b\r\nabc\r\nabc", clean("Remove empty rows"))
        assertEquals("  first ,b\r\n,,\r\nabc", clean("Remove duplicate rows"))
        assertEquals("  first ,\"x,y\"\r\n,,\r\nabc\r\nabc", clean("Set cell", "1,2", "x,y"))
        assertEquals("  first ,b\r\n,,\r\nabc", clean("Delete row", "3"))
        assertEquals("  first \r\n,\r\nabc\r\nabc", clean("Delete column", "2"))
        assertEquals("b\r\n,\r\n\"\"\r\n\"\"", clean("Delete column", "1"))
        assertThrows(IllegalArgumentException::class.java) { clean("Set cell", "2,0", "x") }
        assertThrows(IllegalArgumentException::class.java) { clean("Delete row", "5") }
    }

    @Test fun previewAndTableBoundsAreEnforced() {
        val sample = List(32) { List(15) { "x" }.joinToString(",") }.joinToString("\n")
        val preview = TableData.previewCells(sample)
        assertEquals(25, preview.size)
        assertEquals(8, preview.first().size)
        for (bad in listOf(",".repeat(256), "x\n".repeat(4097), "x,\"bad", "\"x\"oops")) {
            assertThrows(IllegalArgumentException::class.java) { TableData.extract(bad, "CSV") }
        }
    }

    @Test fun importsIndependentXlsxWriterFixtureWithSharedStringsAndSparseCells() {
        val bytes = javaClass.getResourceAsStream("/table-shared-strings.xlsx")!!.use { it.readBytes() }
        val imported = TableData.importWorkbook(bytes)
        assertEquals(listOf(
            listOf("Name", "Count", "", "Active"),
            listOf(""),
            listOf("Café, Tokyo", "42", "", "TRUE"),
            listOf("  repeated  ", "  repeated  ", "", "=1+1"),
        ), TableData.previewCells(imported))
    }

    @Test fun writesRealWorkbookWithXmlSafeLiteralStringsAndNeverTurnsTextIntoAFormula() {
        val cells = listOf(listOf("=SUM(1,2)", "<&>", "_x0041_", "a\u0001b", "\r", "", " 😀 "))
        val bytes = TableData.exportWorkbook(writeDelimited(cells, ','))
        assertArrayEquals(byteArrayOf(0x50, 0x4b), bytes.copyOf(2))
        assertEquals(cells, TableData.previewCells(TableData.importWorkbook(bytes)))
        val sheet = parts(bytes).getValue("xl/worksheets/sheet1.xml").toString(Charsets.UTF_8)
        assertFalse(sheet.contains("<f>"))
        assertTrue(sheet.contains("t=\"inlineStr\""))
    }

    @Test fun invalidWorkbooksFailBeforeReturningPartialRows() {
        val base = parts(TableData.exportWorkbook("x"))
        val sheet = "xl/worksheets/sheet1.xml"
        val xml = base.getValue(sheet).toString(Charsets.UTF_8)
        for (bad in listOf(xml.replace("r=\"A1\"", "r=\"A4097\""), xml.replace("<is>", "<f>5</f><is>"),
            "<!DOCTYPE worksheet>$xml", xml.replace("r=\"A1\"", "r=\"AAA1\""))) {
            assertThrows(IllegalArgumentException::class.java) {
                TableData.importWorkbook(zip(base + (sheet to bad.toByteArray())))
            }
        }
        val workbook = base.getValue("xl/workbook.xml").toString(Charsets.UTF_8)
        assertThrows(IllegalArgumentException::class.java) {
            TableData.importWorkbook(zip(base + ("xl/workbook.xml" to workbook.replace("</sheets>", "<sheet name=\"Other\" sheetId=\"2\"/></sheets>").toByteArray())))
        }
        assertThrows(IllegalArgumentException::class.java) { TableData.importWorkbook(byteArrayOf(1)) }
        assertThrows(IllegalArgumentException::class.java) { TableData.importWorkbook(zip(mapOf("x.xml" to ByteArray(2 * 1024 * 1024 + 1)))) }
    }

    private fun parts(bytes: ByteArray): Map<String, ByteArray> = buildMap {
        ZipInputStream(ByteArrayInputStream(bytes)).use { zip ->
            while (true) put((zip.nextEntry ?: break).name, zip.readBytes())
        }
    }

    private fun zip(parts: Map<String, ByteArray>): ByteArray = ByteArrayOutputStream().apply {
        ZipOutputStream(this).use { output ->
            for ((file, bytes) in parts) {
                output.putNextEntry(ZipEntry(file))
                output.write(bytes)
                output.closeEntry()
            }
        }
    }.toByteArray()
}
