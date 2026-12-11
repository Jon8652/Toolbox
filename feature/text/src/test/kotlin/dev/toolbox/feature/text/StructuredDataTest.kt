package dev.toolbox.feature.text

import org.junit.Assert.*
import org.junit.Test

class StructuredDataTest {
    private fun format(type: String, source: String) = StructuredData.process(source, "Format $type")
    private fun validate(type: String, source: String) = StructuredData.process(source, "Validate $type")

    @Test fun strictJsonFormatsStringsBooleansNullAndExactDecimalTokens() {
        val input = """{"data":[null,false,900719925474099312345.001e-4,"x\ny"]}"""
        val formatted = format("JSON", input)
        assertTrue(formatted.contains("\n  \"data\": ["))
        assertTrue(formatted.contains("900719925474099312345.001e-4"))
        assertEquals("Valid JSON.", validate("JSON", formatted))
        assertEquals(formatted, format("JSON", formatted))
    }

    @Test fun jsonRejectsDuplicateKeysTrailingDataLeniencyAndExcessNesting() {
        for (bad in listOf("", """{"x":1,"x":2}""", "{'x':1}", "[2,]", "1 2", "/*comment*/42",
            "[".repeat(80) + "1" + "]".repeat(80))) {
            assertThrows(IllegalArgumentException::class.java) { validate("JSON", bad) }
        }
    }

    @Test fun xmlPreservesNamespacesMixedTextCDATAWhitespaceAndComments() {
        val input = """<?xml version="1.0"?><r xmlns:a="urn:test"><a:p x="a&#9;b">x <b/> y<![CDATA[ <q/> ]]></a:p><!--ok--><z xml:space="preserve">  <t/> </z></r>"""
        val formatted = format("XML", input)
        assertTrue(formatted.contains("\n  <a:p"))
        assertTrue(formatted.contains("""x="a&#9;b">x <b/> y<![CDATA[ <q/> ]]>"""))
        assertTrue(formatted.contains("""<z xml:space="preserve">  <t/> </z>"""))
        assertTrue(formatted.contains("<!--ok-->"))
        assertEquals("Valid XML.", validate("XML", formatted))
        assertEquals(formatted, format("XML", formatted))
        assertEquals("Valid XML.", validate("XML", "<r><!-- <!DOCTYPE is just a comment -->&amp;</r>"))
    }

    @Test fun xmlRejectsInvalidTreesDeclarationsAndDeepNesting() {
        assertEquals("Valid XML.", validate("XML", "<xml:a/>"))
        for (bad in listOf("<x></y>", "<unbound:a/>", "<!DOCTYPE r><r/>", "<r>&undefined;</r>", "<r>".repeat(70) + "</r>".repeat(70))) {
            assertThrows(bad, IllegalArgumentException::class.java) { validate("XML", bad) }
        }
    }

    @Test fun yamlFormatsMappingsSequencesAndKeepsExactScalarSpelling() {
        val formatted = format("YAML", "# inventory\nname: 'on'\nitems: [bread, 9007199254740993.0001]\n")
        assertTrue(formatted.contains("# inventory"))
        assertTrue(formatted.contains("- bread"))
        assertTrue(formatted.contains("9007199254740993.0001"))
        assertEquals("Valid YAML.", validate("YAML", formatted))
    }

    @Test fun yamlRejectsAmbiguousOrUnsupportedGraphsAndMultipleDocuments() {
        for (bad in listOf("x: [1", "x: 1\nx: 2", "x: &a one\ny: *a", "!custom x",
            "? [a,b]\n: test", "---\na\n---\nb", "[".repeat(80) + "0" + "]".repeat(80))) {
            assertThrows(IllegalArgumentException::class.java) { validate("YAML", bad) }
        }
    }
}
