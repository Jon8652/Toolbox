package dev.toolbox.feature.text

import org.junit.Assert.*
import org.junit.Test

class MarkupToolsTest {
    @Test fun markdownExportsSemanticHtmlAndPlainText() {
        val source = "# Title\n\nA **bold** and *italic* sentence.\n\n`one < two`"
        assertEquals("<h1>Title</h1>\n<p>A <strong>bold</strong> and <em>italic</em> sentence.</p>\n" +
            "<p><code>one &lt; two</code></p>\n", MarkupTools.markdown(source, "HTML"))
        assertEquals("Title\n\nA bold and italic sentence.\n\none < two", MarkupTools.markdown(source, "Plain text"))
    }

    @Test fun htmlRetainsHeadingsListsLinksEscapesAndCode() {
        val html = "<h1>A &amp; B</h1><ol start='3'><li>First<ul><li>inner</li></ul></li><li>Next</li></ol>" +
            "<blockquote><p>Read <em>this</em> <a href='/guide'>guide</a>.</p></blockquote>" +
            "<pre><code>x &lt; y\n  line</code></pre>"
        val markdown = MarkupTools.html(html, "Markdown")
        val rendered = MarkupTools.markdown(markdown, "HTML")
        for (fragment in listOf("<h1>A &amp; B</h1>", "<ol start=\"3\">", "<ul>", "<li>inner</li>",
            "<blockquote>", "<em>this</em>", "href=\"/guide\">guide</a>", "<pre><code>x &lt; y\n  line\n</code></pre>")) {
            assertTrue("Expected $fragment in $rendered", rendered.contains(fragment))
        }
        assertTrue(MarkupTools.html(html, "Plain text").contains("3. First\n   - inner\n4. Next"))
    }

    @Test fun activeHtmlIsDiscardedAndImagesBecomeAlternativeText() {
        val html = "<script>hideA()</script><style>.hideB{}</style><p>Clean<img src='anything' alt=' mountain'>" +
            "<a href='javascript:alert(1)'> label</a><iframe src='remote'>hideC</iframe>" +
            "<span hidden>hideD</span></p>"
        for (mode in listOf("Plain text", "Markdown")) {
            assertEquals("Clean mountain label", MarkupTools.html(html, mode).trim())
        }
        val output = MarkupTools.markdown("<script>literal</script>\n\n![alt](https://example.test/a) " +
            "[label](javascript:test) [safe](https://example.test)", "HTML")
        assertTrue(output.contains("&lt;script&gt;literal&lt;/script&gt;"))
        assertTrue(output.contains("alt label <a "))
        assertTrue(output.contains("href=\"https://example.test\">safe</a>"))
        assertFalse(output.contains("<img"))
        assertFalse(output.contains("javascript:"))
    }

    @Test fun htmlConversionPreservesLiteralPunctuationAndBoundaryWhitespace() {
        val html = "<p>  a<strong>   bold  </strong>   <i> word </i> after &lt;x&gt; # *x* </p>"
        val markdown = MarkupTools.html(html, "Markdown")
        val same = MarkupTools.markdown(markdown, "HTML")
        assertTrue(same, same.contains("a <strong>bold</strong> <em>word</em> after &lt;x&gt; # *x*"))
        assertEquals("a bold word after <x> # *x*", MarkupTools.html(html, "Plain text"))
    }

    @Test fun plainHtmlHandlesTableCellsBreaksAndMalformedHtml() {
        val source = "<p>one<br>two<table><tr><td>A &amp; B<td>C<tr><td>D<td>E"
        val plain = MarkupTools.html(source, "Plain text")
        for (fragment in listOf("one\ntwo", "A & B | C", "D | E")) assertTrue(plain, plain.contains(fragment))
    }

    @Test fun previewUsesVisibleLabelsAndProvidesRangesForNativeTextFormatting() {
        val page = MarkupTools.preview("## News\n\n3. **first**\n4. _next_\n\n> `code` [here](https://test)\n\n![alt](image)")
        assertEquals("News\n\n3. first\n4. next\n\n│ code here\n\nalt", page.text)
        val spans = page.spans.associate { it.style to page.text.substring(it.start, it.end) }
        assertEquals(mapOf(MarkdownStyle.HEADING to "News", MarkdownStyle.BOLD to "first",
            MarkdownStyle.ITALIC to "next", MarkdownStyle.CODE to "code", MarkdownStyle.LINK to "here"), spans)
        assertEquals(2, page.spans.single { it.style == MarkdownStyle.HEADING }.level)
        assertFalse(page.truncated)
    }

    @Test fun boundsAreAppliedToThePreviewExpandedReferencesAndNestedInputs() {
        val preview = MarkupTools.preview("a".repeat(4095) + "🌍x")
        assertTrue(preview.truncated)
        assertEquals("a".repeat(4095), preview.text)
        val repeated = "[r]: https://test/" + "z".repeat(4096) + "\n\n" + "[r] ".repeat(128)
        assertThrows(IllegalArgumentException::class.java) { MarkupTools.markdown(repeated, "HTML") }
        assertThrows(IllegalArgumentException::class.java) { MarkupTools.html("<div>".repeat(90) + "x" + "</div>".repeat(90), "Plain text") }
    }
}
