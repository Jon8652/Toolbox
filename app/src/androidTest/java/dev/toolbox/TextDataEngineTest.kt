package dev.toolbox

import androidx.test.ext.junit.runners.AndroidJUnit4
import dev.toolbox.core.processing.TextOperation.*
import dev.toolbox.core.processing.TextRequest
import dev.toolbox.feature.text.LocalTextProcessor
import dev.toolbox.feature.text.TableData
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File
import androidx.test.platform.app.InstrumentationRegistry

@RunWith(AndroidJUnit4::class)
class TextDataEngineTest {
    private val engine = LocalTextProcessor()

    @Test fun usesAndroidXmlAndNativeRuntimeForAllThreeDocumentTypes() {
        val documents = listOf(
            Triple(JSON, """{"name":"東京","n":1}""", "JSON"),
            Triple(XML, "<items><item>東京</item></items>", "XML"),
            Triple(YAML, "names: [東京, Oslo]", "YAML"),
        )
        for ((operation, source, format) in documents) {
            val output = engine.transform(TextRequest(operation, source, mode = "Format $format"))
            assertTrue(output.contains("東京"))
            assertEquals("Valid $format.", engine.transform(TextRequest(operation, output, mode = "Validate $format")))
        }
        assertEquals("Valid XML.", engine.transform(TextRequest(XML, "<xml:a/>", mode = "Validate XML")))
        for (invalid in listOf("<unbound:a/>", "<!DOCTYPE r><r/>", "<r><x></r>")) {
            assertThrows(IllegalArgumentException::class.java) {
                engine.transform(TextRequest(XML, invalid, mode = "Validate XML"))
            }
        }
    }

    @Test fun exercisesOfflineMarkupRegexAndEditableTableTools() {
        assertTrue(engine.transform(TextRequest(MARKDOWN, "# Alpha")).contains("<h1>Alpha</h1>"))
        assertTrue(engine.transform(TextRequest(HTML, "<h2>Beta</h2>")).contains("## Beta"))
        assertEquals("red-9", engine.transform(TextRequest(REGEX, "9-red", mode = "Replace", find = "(\\d+)-(\\w+)", replacement = "$2-$1")))
        val csv = engine.transform(TextRequest(EXTRACT_TABLE, "name  age\nA  8", mode = "Whitespace columns"))
        val edited = engine.transform(TextRequest(CLEAN_TABLE, csv, mode = "Set cell", find = "2,2", replacement = "87"))
        assertEquals(listOf(listOf("name", "age"), listOf("A", "87")), TableData.previewCells(edited))
    }

    @Test fun workbookAndWindows1252ExportsContainRealFileBytes() {
        val folder = InstrumentationRegistry.getInstrumentation().targetContext.cacheDir
        val file = File.createTempFile("table-export", ".out", folder)
        try {
            val source = "who,amount\r\n東京,€"
            engine.writeResult(TextRequest(TABLE, source, mode = "CSV to XLSX"), file)
            assertEquals(0x50, file.inputStream().use { it.read() })
            assertEquals(TableData.previewCells(source), TableData.previewCells(TableData.importWorkbook(file.readBytes())))
            engine.writeResult(TextRequest(ENCODING, "€", mode = "windows-1252"), file)
            assertArrayEquals(byteArrayOf(0x80.toByte()), file.readBytes())
        } finally { file.delete() }
    }
}
