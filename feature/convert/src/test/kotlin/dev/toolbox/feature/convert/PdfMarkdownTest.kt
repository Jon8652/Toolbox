package dev.toolbox.feature.convert

import java.io.StringWriter
import org.junit.Assert.assertEquals
import org.junit.Test

class PdfMarkdownTest {
    @Test fun preservesParagraphsUnicodeAndBlankPagesWithStableNewlines() {
        val output = StringWriter()
        output.writePdfMarkdownPage(1, " Première ligne\r\nwrapped text\r\n\r\n\r\nمرحبا\n")
        output.writePdfMarkdownPage(2, "")
        output.writePdfMarkdownPage(3, "Last page")
        assertEquals("## Page 1\n\nPremière ligne\nwrapped text\n\nمرحبا\n\n## Page 2\n\n## Page 3\n\nLast page\n", output.toString())
    }

    @Test fun escapesSourceMarkupAndPreventsIndentedCodeOrListBlocks() {
        val output = StringWriter()
        output.writePdfMarkdownPage(1, "    # title\n1. item\n42) note\n---\n<img> &copy;\n![x](file)\n*em* | C:\\x\n3.14")
        assertEquals(
            "## Page 1\n\n\\# title\n1\\. item\n42\\) note\n\\---\n&lt;img&gt; &amp;copy;\n!\\[x\\](file)\n\\*em\\* \\| C:\\\\x\n3.14\n",
            output.toString(),
        )
    }
}
