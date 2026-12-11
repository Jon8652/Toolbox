package dev.toolbox.feature.text

import dev.toolbox.core.processing.TEXT_OUTPUT_LIMIT
import dev.toolbox.core.processing.TextOperation.*
import dev.toolbox.core.processing.TextRequest
import org.junit.Assert.*
import org.junit.Test

class LocalTextProcessorTest {
    private val engine = LocalTextProcessor()

    private fun run(request: TextRequest) = engine.transform(request)

    @Test
    fun countsUnicodeWordsCodePointsLinesAndParagraphs() {
        assertEquals(
            "Words\t2\nCharacters (code points)\t8\nLines\t3\nParagraphs\t2\n",
            run(TextRequest(COUNT, "hi🙂\r\n\na!")),
        )
        assertTrue(run(TextRequest(COUNT, "")).contains("Lines\t0\n"))
    }

    @Test
    fun diffReportsAddedDeletedAndFinalNewlines() {
        assertEquals(
            "  a\n- b\n+ c\n+ [final newline]\n",
            run(TextRequest(DIFF, "a\r\nb", "a\nc\n")),
        )
        assertThrows(IllegalArgumentException::class.java) {
            run(TextRequest(DIFF, "x\n".repeat(1800), "y\n".repeat(1800)))
        }
    }

    @Test
    fun caseConversionIsUnicodeAndLocaleIndependent() {
        assertEquals("STRASSE", run(TextRequest(CASE, "Straße")))
        assertEquals("i", run(TextRequest(CASE, "I", mode = "Lowercase")))
        assertEquals("One Two", run(TextRequest(CASE, "oNE TWO", mode = "Title case")))
    }

    @Test
    fun longApostrophizedWordsAndCombiningMarksKeepTheirBoundaries() {
        val word = "a'".repeat(14_000) + "z"
        assertTrue(run(TextRequest(COUNT, word)).startsWith("Words\t1\n"))
        assertEquals(
            "O’neil, E\u0301lan Ⅳ!",
            run(TextRequest(CASE, "o’NEIL, e\u0301LAN Ⅳ!", mode = "Title case")),
        )
    }

    @Test
    fun replacementIsLiteralAndBounded() {
        assertEquals("x+x", run(TextRequest(REPLACE, ".*+.*", find = ".*", replacement = "x")))
        assertThrows(IllegalArgumentException::class.java) {
            run(TextRequest(REPLACE, "a".repeat(TEXT_OUTPUT_LIMIT / 100 + 1), find = "a", replacement = "x".repeat(100)))
        }
    }

    @Test
    fun sortLinesSupportsBothDirections() {
        assertEquals("a\nb\n", run(TextRequest(SORT, "b\r\na\r\n")))
        assertEquals("b\na", run(TextRequest(SORT, "a\nb", mode = "Descending")))
    }

    @Test
    fun dedupKeepsFirstOccurrence() {
        assertEquals("b\na\n", run(TextRequest(DEDUP, "b\na\nb\n")))
    }

    @Test
    fun trimPreservesBlankLineBoundaries() {
        assertEquals("a\n\nb", run(TextRequest(TRIM, " a \n \n b\t")))
    }

    @Test
    fun numberingRoundTripsIncludingBlankLines() {
        val numbered = run(TextRequest(NUMBER, "x\n\nz\n"))
        assertEquals("1. x\n2. \n3. z\n", numbered)
        assertEquals("x\n\nz\n", run(TextRequest(NUMBER, numbered, mode = "Remove")))
    }

    @Test
    fun wrapKeepsSurrogatePairsAndUnwrapKeepsParagraphs() {
        assertEquals("a🙂\nb", run(TextRequest(WRAP, "a🙂b", width = 2)))
        assertEquals("a b\n\nc", run(TextRequest(WRAP, "a\nb\n\nc", mode = "Unwrap")))
    }

    @Test
    fun joinAndSplitSupportLiteralSeparators() {
        assertEquals("a|b", run(TextRequest(JOIN_SPLIT, "a\nb\n", replacement = "|")))
        assertEquals("a\nb\n", run(TextRequest(JOIN_SPLIT, "a|b|", mode = "Split", find = "|")))
    }

    @Test
    fun frequencySortsByCountThenWord() {
        assertEquals("2\ta\n1\tb", run(TextRequest(FREQUENCY, "A b a")))
    }

    @Test
    fun base64RoundTripsUnicodeAndRejectsBinaryInTextMode() {
        assertEquals("Y2Fmw6k=", run(TextRequest(BASE64, "café")))
        assertEquals("café", run(TextRequest(BASE64, "Y2Fmw6k=", mode = "Decode")))
        for (bad in listOf("/w==", "??")) assertThrows(IllegalArgumentException::class.java) {
            run(TextRequest(BASE64, bad, mode = "Decode"))
        }
    }

    @Test
    fun urlComponentsPreserveLiteralPlusAndValidateEscapes() {
        assertEquals("a%2Bb%20%C3%A9", run(TextRequest(URL, "a+b é")))
        assertEquals("a+b é", run(TextRequest(URL, "a+b%20%C3%A9", mode = "Decode")))
        for (bad in listOf("%", "%ZZ", "%FF")) assertThrows(IllegalArgumentException::class.java) {
            run(TextRequest(URL, bad, mode = "Decode"))
        }
    }

    @Test
    fun newlineConversionHandlesMixedLineEndingsAndTerminator() {
        for ((mode, eol) in listOf("LF" to "\n", "CRLF" to "\r\n", "CR" to "\r")) {
            assertEquals(
                "x${eol}y${eol}z$eol",
                run(TextRequest(NEWLINES, "x\ry\r\nz\n", mode = mode)),
            )
        }
    }

    @Test
    fun tableConversionHandlesQuotedFieldsEmbeddedNewlinesAndTrailingEmptyCells() {
        val original = "\"x,y\",\"two\"\"!\",\r\n\"r\ns\",end,"
        val tsv = run(TextRequest(DELIMITER, original))
        assertEquals("x,y\t\"two\"\"!\"\t\r\n\"r\ns\"\tend\t", tsv)
        assertEquals(original, run(TextRequest(DELIMITER, tsv, mode = "TSV to CSV")))
        assertEquals("\"x;y\";z", run(TextRequest(DELIMITER, "x;y,z", mode = "CSV to semicolon")))
        assertEquals("x;y,z", run(TextRequest(DELIMITER, "\"x;y\";z", mode = "Semicolon to CSV")))
        for (bad in listOf("\"x", "a\"b", "\"x\"tail")) assertThrows(
            IllegalArgumentException::class.java
        ) {
            run(TextRequest(DELIMITER, bad))
        }
    }
}
