package dev.toolbox.feature.text

import dev.toolbox.core.processing.TEXT_INPUT_LIMIT
import com.google.gson.JsonParser
import org.junit.Assert.*
import org.junit.Test

class StructuredConversionsTest {
    private val ns = "http://www.w3.org/2005/xpath-functions"
    private val csv = "name,notes\r\n東京,\"two, words\"\r\n\"a\"\"b\",\"one\ntwo\"\r\n\"\""
    private val table = JsonParser.parseString("""[["name","notes"],["東京","two, words"],["a\"b","one\ntwo"],[""]]""")
    private val samples = mapOf(
        "csv" to csv,
        "json" to table.toString(),
        "yaml" to "- [name, notes]\n- [東京, 'two, words']\n- ['a\"b', \"one\\ntwo\"]\n- ['']\n",
        "xml" to """<array xmlns="$ns"><array><string>name</string><string>notes</string></array><array><string>東京</string><string>two, words</string></array><array><string>a"b</string><string>one&#10;two</string></array><array><string/></array></array>""",
    )

    private fun verify(from: String, to: String) {
        val result = StructuredConversions.convert(samples.getValue(from), from, to)
        if (to == "csv") assertEquals(csv, result)
        val json = if (to == "json") result else StructuredConversions.convert(result, to, "json")
        assertEquals(table, JsonParser.parseString(json))
        if (to == "xml") assertEquals(ns, readLocalXml(result, 100).documentElement.namespaceURI)
        if (to == "yaml") assertTrue(result.startsWith("- "))
    }

    @Test fun csvToJson() = verify("csv","json")
    @Test fun csvToXml() = verify("csv","xml")
    @Test fun csvToYaml() = verify("csv","yaml")
    @Test fun jsonToCsv() = verify("json","csv")
    @Test fun jsonToXml() = verify("json","xml")
    @Test fun jsonToYaml() = verify("json","yaml")
    @Test fun xmlToCsv() = verify("xml","csv")
    @Test fun xmlToJson() = verify("xml","json")
    @Test fun xmlToYaml() = verify("xml","yaml")
    @Test fun yamlToCsv() = verify("yaml","csv")
    @Test fun yamlToJson() = verify("yaml","json")
    @Test fun yamlToXml() = verify("yaml","xml")

    @Test fun formatsTextAboveTheFormerEditorLimitWithoutTruncation() {
        val value = "a".repeat(100_000)
        val xml = StructuredConversions.convert("""{"s":"$value"}""", "json", "xml")
        val result = StructuredConversions.convert(xml, "xml", "json")
        assertEquals(value, JsonParser.parseString(result).asJsonObject.get("s").asString)
    }

    @Test fun preservesNestedTypesUnicodeKeyOrderAndExactDecimalSpelling() {
        val original = """{"\t<&\"":["",null,false,"null","false",900719925474099312345.001e-4,{"name":"🌱\r\n"}],"empty":{}}"""
        for ((first, second) in listOf("yaml" to "xml","xml" to "yaml")) {
            val a = StructuredConversions.convert(original,"json",first)
            val b = StructuredConversions.convert(a,first,second)
            val result = StructuredConversions.convert(b,second,"json")
            assertEquals(original, result)
        }
    }

    @Test fun csvUsesOrderedColumnHeadersAndScalarTextForRecords() {
        val objects = """[{"n":12345678901234567890,"b":true,"v":null},{"n":0,"v":"a,b","late":"value"}]"""
        assertEquals("n,b,v,late\r\n12345678901234567890,true,,\r\n0,,\"a,b\",value",
            StructuredConversions.convert(objects, "json","csv"))
        assertEquals("[]",StructuredConversions.convert("","csv","json"))
    }

    @Test fun importsOrdinaryXmlRecordTablesWithMissingAndMultilineFields() {
        val records = """<stock><item><sku>01</sku><label>Black &amp; green</label></item><item><sku>02</sku><notes><![CDATA[x,y]]></notes></item></stock>"""
        assertEquals("sku,label,notes\r\n01,Black & green,\r\n02,,\"x,y\"", StructuredConversions.convert(records,"xml","csv"))
        val json = """[{"sku":"01","label":"Black & green"},{"sku":"02","notes":"x,y"}]"""
        assertEquals(json, StructuredConversions.convert(records, "xml","json"))
        assertEquals(json, StructuredConversions.convert(StructuredConversions.convert(records, "xml","yaml"), "yaml", "json"))
        for (input in listOf("<r><a><v>1</v></a><b><v>2</v></b></r>", "<r><a><v>1</v><v>2</v></a></r>",
            "<r data='x'><a><v>1</v></a></r>", "<r><a><v><label>2</label></v></a></r>")) {
            assertThrows(IllegalArgumentException::class.java) { StructuredConversions.convert(input, "xml","csv") }
        }
    }

    @Test fun rejectsExternalMarkupDuplicateKeysUnrepresentableXmlAndExcessiveInput() {
        for ((type, source) in listOf("xml" to "<!DOCTYPE r SYSTEM 'file:///unused'><r/>",
            "xml" to """<map xmlns="$ns"><string key="a"/><null key="a"/></map>""",
            "xml" to """<array xmlns="$ns"><number key="unexpected">1</number></array>""",
            "xml" to """<boolean xmlns="$ns">yes</boolean>""",
            "xml" to "<doc>mixed</doc>", "yaml" to "a: &shared [1]\nb: *shared", "yaml" to "!custom x",
            "json" to """{"duplicate":1,"duplicate":2}""", "csv" to "x".repeat(TEXT_INPUT_LIMIT + 1))) {
            assertThrows("$type input", IllegalArgumentException::class.java) {
                StructuredConversions.convert(source,type,if (type == "json") "yaml" else "json")
            }
        }
        assertThrows(IllegalArgumentException::class.java) { StructuredConversions.convert("""{"x":"\u0000"}""","json","xml") }
        assertThrows(IllegalArgumentException::class.java) { StructuredConversions.convert("""{"x":"\ud800"}""","json","yaml") }
        assertThrows(IllegalArgumentException::class.java) { StructuredConversions.convert("""[[{"x":1}]]""","json","csv") }
        assertThrows(IllegalArgumentException::class.java) { StructuredConversions.convert("x","csv","csv") }
    }
}
