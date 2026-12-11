package dev.toolbox.feature.text

import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.time.Instant
import java.util.zip.ZipEntry
import java.util.zip.ZipInputStream
import org.junit.Assert.*
import org.junit.Test

class EpubWriterTest {
    @Test fun writesStoredMimetypeAndNavigableSelfContainedXhtmlInPageOrder() {
        val source = listOf("A <title> & escaped \"quotation\"\n東京", "", "x".repeat(4095) + "🌱")
        val out = ByteArrayOutputStream()
        val pages = mutableListOf<Int>()
        EpubWriter.write(source, out) { pages += it }
        assertEquals(listOf(1,2,3), pages)
        val bytes = out.toByteArray()
        assertEquals(0, bytes[28].toInt()) // The first local ZIP header has no extra fields.
        assertEquals(0, bytes[29].toInt())
        val parts = linkedMapOf<String,String>()
        ZipInputStream(ByteArrayInputStream(bytes)).use { zip ->
            while (true) {
                val entry = zip.nextEntry ?: break
                if (parts.isEmpty()) {
                    assertEquals("mimetype", entry.name)
                    assertEquals(ZipEntry.STORED, entry.method)
                }
                assertNull(parts.put(entry.name,zip.readBytes().toString(Charsets.UTF_8)))
            }
        }
        assertEquals("application/epub+zip",parts["mimetype"])
        val container = readLocalXml(parts.getValue("META-INF/container.xml"), 10)
        val packagePath = (container.getElementsByTagNameNS("*","rootfile").item(0) as org.w3c.dom.Element).getAttribute("full-path")
        val book = readLocalXml(parts.getValue(packagePath), 32)
        val opf = "http://www.idpf.org/2007/opf"
        val root = book.documentElement
        val items = root.elements(opf,"manifest").single().elements(opf,"item").associateBy { it.getAttribute("id") }
        val spine = root.elements(opf,"spine").single().elements(opf,"itemref").map { it.getAttribute("idref") }.toList()
        assertEquals(listOf("p1","p2","p3"),spine)
        assertTrue(root.elements(opf,"metadata").single().elements(opf,"meta").single().textContent.let(Instant::parse).epochSecond > 0)
        val xhtml = "http://www.w3.org/1999/xhtml"
        val dir = packagePath.substringBeforeLast('/') + "/"
        val navPath = items.values.single { it.getAttribute("properties") == "nav" }.getAttribute("href")
        val nav = readLocalXml(parts.getValue(dir + navPath), 30).getElementsByTagNameNS(xhtml, "a")
        assertEquals(spine.size, nav.length)
        for ((index,id) in spine.withIndex()) {
            val href = items.getValue(id).getAttribute("href")
            assertEquals(href, (nav.item(index) as org.w3c.dom.Element).getAttribute("href"))
            val page = readLocalXml(parts.getValue(dir + href), 10)
            assertEquals(source[index],page.getElementsByTagNameNS(xhtml,"p").item(0).textContent)
        }
    }

    @Test fun rejectsMissingTextOverLimitAndInvalidXmlCharacters() {
        for (invalid in listOf(emptyList(), listOf(" "), List(2001) { "X" }, listOf("X".repeat(2_000_001)),
            listOf("content\u0001"), listOf("unpaired\uD800"))) {
            assertThrows(IllegalArgumentException::class.java) { EpubWriter.write(invalid,ByteArrayOutputStream()) }
        }
    }
}
