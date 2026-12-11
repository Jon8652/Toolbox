package dev.toolbox.feature.text

import org.junit.Assert.*
import org.junit.Test

class RegexToolsTest {
    @Test fun findReportsUnicodeOffsetsAndEscapesReportSeparators() {
        assertEquals("Start\tEnd\tMatch\n2\t4\t\\tA\n4\t6\t\\nB\n",
            RegexTools.transform("🌍\tA\nB", "\\s[A-Z]", "", "Find"))
        assertEquals("No matches.", RegexTools.transform("xyz", "a+", "", "Find"))
    }

    @Test fun captureReplacementAcceptsWholeUnmatchedAndEscapedDollars() {
        assertEquals("b:a:ab:$ :a:a:$", RegexTools.transform("ab a", "(a)(b)?", "\$2:\$1:\$0:\$\$", "Replace"))
        assertEquals("prefix", RegexTools.transform("prefix", "never", "", "Replace"))
        assertEquals(">x<", RegexTools.transform("x", "^", ">", "Replace").let {
            RegexTools.transform(it, "$", "<", "Replace")
        })
    }

    @Test fun rejectsUnsupportedSyntaxUnknownCapturesAndOversizedOutput() {
        for (pattern in listOf("(", "(?=x)", "(x)\\1")) {
            assertThrows(IllegalArgumentException::class.java) { RegexTools.transform("xx", pattern, "", "Find") }
        }
        assertThrows(IllegalArgumentException::class.java) { RegexTools.transform("absent", "(z)", "\$2", "Replace") }
        assertThrows(IllegalArgumentException::class.java) { RegexTools.transform("x".repeat(4097), ".", "", "Find") }
        assertThrows(IllegalArgumentException::class.java) { RegexTools.transform("x".repeat(2048), ".", "y".repeat(1024), "Replace") }
    }

    @Test fun nestedQuantifiersFinishOnAnUnmatchedLongLine() {
        assertEquals("No matches.", RegexTools.transform("a".repeat(32000) + "!", "^(a+)+$", "", "Find"))
    }
}
