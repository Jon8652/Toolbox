package dev.toolbox.feature.text

import java.io.FilterOutputStream
import java.io.OutputStream
import java.time.Instant
import java.time.temporal.ChronoUnit
import java.util.UUID
import java.util.zip.CRC32
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

/** Writes a reflowable EPUB 3 with one chapter per source page. The caller owns the output stream. */
object EpubWriter {
    private const val xhtml = "http://www.w3.org/1999/xhtml"
    private const val ops = "http://www.idpf.org/2007/ops"
    private const val title = "Converted document"

    fun write(chapters: List<String>, output: OutputStream, pageWritten: (Int) -> Unit = {}) {
        require(chapters.size in 1..2_000 && chapters.sumOf { it.length.toLong() } <= 2_000_000) {
            "EPUB export supports up to 2,000 pages and 2,000,000 text characters."
        }
        require(chapters.any { it.isNotBlank() }) { "The document contains no extractable text." }
        val stream = object : FilterOutputStream(output) {
            override fun write(b: ByteArray, off: Int, len: Int) = out.write(b, off, len)
            override fun close() = flush()
        }
        ZipOutputStream(stream).use { zip ->
            val mime = "application/epub+zip".toByteArray(Charsets.US_ASCII)
            zip.putNextEntry(ZipEntry("mimetype").apply {
                method = ZipEntry.STORED
                size = mime.size.toLong()
                compressedSize = size
                crc = CRC32().apply { update(mime) }.value
            })
            zip.write(mime)
            zip.closeEntry()
            fun entry(path: String, content: String) {
                zip.putNextEntry(ZipEntry(path))
                zip.write(content.toByteArray(Charsets.UTF_8))
                zip.closeEntry()
            }
            entry("META-INF/container.xml", """<container version="1.0" xmlns="urn:oasis:names:tc:opendocument:xmlns:container"><rootfiles><rootfile full-path="EPUB/book.opf" media-type="application/oebps-package+xml"/></rootfiles></container>""")
            val pages = 1..chapters.size
            entry("EPUB/book.opf", buildString {
                append("""<package xmlns="http://www.idpf.org/2007/opf" version="3.0" unique-identifier="book-id"><metadata xmlns:dc="http://purl.org/dc/elements/1.1/">""")
                append("<dc:identifier id=\"book-id\">urn:uuid:${UUID.randomUUID()}</dc:identifier>")
                append("<dc:title>$title</dc:title><dc:language>und</dc:language>")
                append("<meta property=\"dcterms:modified\">${Instant.now().truncatedTo(ChronoUnit.SECONDS)}</meta></metadata>")
                append("""<manifest><item id="contents" href="contents.xhtml" media-type="application/xhtml+xml" properties="nav"/>""")
                for (page in pages) append("""<item id="p$page" href="page-$page.xhtml" media-type="application/xhtml+xml"/>""")
                append("</manifest><spine>")
                for (page in pages) append("""<itemref idref="p$page"/>""")
                append("</spine></package>")
            })
            entry("EPUB/contents.xhtml", buildString {
                append("""<html xmlns="$xhtml" xmlns:epub="$ops" lang="en"><head><title>Contents</title></head><body><nav epub:type="toc"><h1>Contents</h1><ol>""")
                for (page in pages) append("""<li><a href="page-$page.xhtml">Page $page</a></li>""")
                append("</ol></nav></body></html>")
            })
            for ((index, chapter) in chapters.withIndex()) {
                val page = index + 1
                zip.putNextEntry(ZipEntry("EPUB/page-$page.xhtml"))
                val writer = zip.bufferedWriter(Charsets.UTF_8)
                writer.write("""<html xmlns="$xhtml"><head><title>Page $page</title></head><body><p style="white-space:pre-wrap">""")
                var start = 0
                while (start < chapter.length) {
                    var end = minOf(start + 4096, chapter.length)
                    if (end < chapter.length && chapter[end - 1].isHighSurrogate()) end--
                    writer.write(xmlText(chapter.substring(start, end)))
                    start = end
                }
                writer.write("</p></body></html>")
                writer.flush()
                zip.closeEntry()
                pageWritten(page)
            }
        }
    }
}
