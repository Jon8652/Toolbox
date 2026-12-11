package dev.toolbox.feature.convert

import dev.toolbox.feature.text.MarkupTools
import dev.toolbox.feature.text.readLocalXml
import java.io.ByteArrayOutputStream
import java.io.File
import java.net.URI
import java.nio.ByteBuffer
import java.util.zip.ZipFile
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import org.w3c.dom.Element
import org.w3c.dom.Node

private const val WORD = "http://schemas.openxmlformats.org/wordprocessingml/2006/main"
private const val PRESENTATION = "http://schemas.openxmlformats.org/presentationml/2006/main"
private const val DRAWING = "http://schemas.openxmlformats.org/drawingml/2006/main"
private const val REL = "http://schemas.openxmlformats.org/officeDocument/2006/relationships"
private const val PACKAGE_REL = "http://schemas.openxmlformats.org/package/2006/relationships"
private const val TYPES = "http://schemas.openxmlformats.org/package/2006/content-types"
private const val CONTAINER = "urn:oasis:names:tc:opendocument:xmlns:container"
private const val OPF = "http://www.idpf.org/2007/opf"

internal fun utf8(bytes: ByteArray): String =
    Charsets.UTF_8.newDecoder().decode(ByteBuffer.wrap(bytes)).toString().removePrefix("\uFEFF")

private fun Element.children(ns: String, name: String): List<Element> = buildList {
    var child = firstChild
    while (child != null) {
        if (child is Element && child.localName == name && child.namespaceURI == ns) add(child)
        child = child.nextSibling
    }
}

private fun Element.descendants(ns: String, name: String): List<Element> {
    val found = getElementsByTagNameNS(ns, name)
    return List(found.length) { found.item(it) as Element }
}

/** Only package members explicitly resolved from local relationships are opened. */
private class BookPackage(val archive: ZipFile) {
    private var remaining = 8 * 1024 * 1024
    init {
        require(archive.size() in 1..256) { "Choose a package with up to 256 parts." }
        val names = mutableSetOf<String>()
        for (entry in archive.entries()) {
            val name = entry.name.removeSuffix("/")
            require(name.length in 1..512 && names.add(name) && '\\' !in name &&
                name.split('/').none { it.isEmpty() || it == "." || it == ".." }) { "Invalid or duplicate package path." }
        }
    }

    fun read(path: String): String {
        val entry = requireNotNull(archive.getEntry(path)) { "Missing local package member." }
        val max = minOf(2 * 1024 * 1024, remaining)
        require(!entry.isDirectory && entry.size in 0..max.toLong()) { "The expanded document exceeds its size limit." }
        val bytes = ByteArrayOutputStream()
        archive.getInputStream(entry).use { stream ->
            val buffer = ByteArray(8192)
            while (true) {
                val n = stream.read(buffer)
                if (n < 0) break
                require(n <= max - bytes.size()) { "The expanded document exceeds its size limit." }
                bytes.write(buffer, 0, n)
            }
        }
        remaining -= bytes.size()
        return utf8(bytes.toByteArray())
    }

    fun xml(path: String, ns: String, root: String): Element {
        val element = readLocalXml(read(path), 32_768).documentElement
        require(element.localName == root && element.namespaceURI == ns) { "Unexpected document XML part." }
        return element
    }

    fun resolve(base: String, target: String): String {
        val uri = URI(target)
        require(target.isNotBlank() && !uri.isAbsolute && uri.rawAuthority == null && uri.query == null &&
            uri.fragment == null && '\\' !in target) { "Only local package members are supported." }
        val normalized = URI(null, null, "/$base", null).resolve(uri).normalize().path.removePrefix("/")
        require(normalized.split('/').none { it == ".." || it == "." || it.isEmpty() } &&
            archive.getEntry(normalized)?.isDirectory == false) { "A referenced document member is missing or unsupported." }
        return normalized
    }

    fun relationships(base: String): List<Element> {
        val dir = base.substringBeforeLast('/', "").let { if (it.isEmpty()) "" else "$it/" }
        val file = base.substringAfterLast('/')
        return xml("${dir}_rels/$file.rels", PACKAGE_REL, "Relationships").children(PACKAGE_REL, "Relationship")
    }

    fun relation(base: String, item: Element): String {
        require(item.getAttribute("TargetMode").ifEmpty { "Internal" } == "Internal") { "External package relationships are unsupported." }
        return resolve(base, item.getAttribute("Target"))
    }

    fun mainPart(mime: String): String {
        val main = requireNotNull(relationships("").singleOrNull { it.getAttribute("Type") == "$REL/officeDocument" }) {
            "Choose an Office Open XML document."
        }
        val path = relation("", main)
        val overrides = xml("[Content_Types].xml", TYPES, "Types").children(TYPES, "Override")
        require(overrides.any { it.getAttribute("PartName") == "/$path" && it.getAttribute("ContentType") == mime }) {
            "This Office document type is unsupported."
        }
        return path
    }
}

private fun Element.rejectParts(ns: String, vararg names: String) {
    require(names.none { getElementsByTagNameNS(ns,it).length != 0 }) {
        "This file contains drawings, embedded content, tracked changes or fields outside the text-layout converter."
    }
}

/** Preserve run boundaries, explicit breaks and tab stops while ignoring formatting instructions. */
private fun paragraphText(paragraph: Element, ns: String): String = buildString {
    fun visit(node: Node) {
        when {
            node is Element && node.namespaceURI == ns && node.localName in setOf("pPr", "rPr", "endParaRPr") -> Unit
            node is Element && node.namespaceURI == ns && node.localName == "t" -> append(node.textContent)
            node is Element && node.namespaceURI == ns && node.localName in setOf("br", "cr") -> append('\n')
            node is Element && node.namespaceURI == ns && node.localName == "tab" -> append('\t')
            else -> {
                var child = node.firstChild
                while (child != null) {
                    visit(child)
                    child = child.nextSibling
                }
            }
        }
    }
    visit(paragraph)
}

internal suspend fun wordText(file: File): String = ZipFile(file).use { zip ->
    val book = BookPackage(zip)
    val path = book.mainPart("application/vnd.openxmlformats-officedocument.wordprocessingml.document.main+xml")
    val body = book.xml(path, WORD, "document").children(WORD, "body").single()
    body.rejectParts(WORD, "drawing", "pict", "object", "altChunk", "footnoteReference", "endnoteReference",
        "headerReference", "footerReference", "fldChar", "fldSimple", "ins", "del", "moveFrom", "moveTo", "sym",
        "vanish", "webHidden")
    body.rejectParts("http://schemas.openxmlformats.org/officeDocument/2006/math", "oMath", "oMathPara")
    val task = currentCoroutineContext()
    val paragraphs = mutableListOf<String>()
    fun blocks(node: Node) {
        task.ensureActive()
        if (node is Element && node.namespaceURI == WORD) {
            if (node.localName == "p") {
                paragraphs += paragraphText(node, WORD)
                return
            }
            if (node.localName == "tbl") {
                require(node.descendants(WORD, "tbl").isEmpty()) { "Nested Word tables are unsupported." }
                paragraphs += node.children(WORD, "tr").joinToString("\n") { row ->
                    row.children(WORD, "tc").joinToString(" | ") { cell ->
                        cell.descendants(WORD, "p").joinToString(" ") { paragraphText(it, WORD) }
                    }
                }
                return
            }
        }
        var child = node.firstChild
        while (child != null) {
            blocks(child)
            child = child.nextSibling
        }
    }
    blocks(body)
    paragraphs.joinToString("\n\n").also {
        require(it.isNotBlank() && it.length <= 131_072) { "Choose a DOCX with up to 131,072 characters of body text." }
    }
}

internal suspend fun slideText(file: File): List<CharSequence> = ZipFile(file).use { zip ->
    val book = BookPackage(zip)
    val path = book.mainPart("application/vnd.openxmlformats-officedocument.presentationml.presentation.main+xml")
    val ids = book.xml(path, PRESENTATION, "presentation").children(PRESENTATION, "sldIdLst").single().children(PRESENTATION, "sldId")
    require(ids.size in 1..64) { "Choose a presentation with 1–64 text slides." }
    val rels = book.relationships(path)
    var total = 0
    ids.map { id ->
        currentCoroutineContext().ensureActive()
        val rel = rels.single { it.getAttribute("Id") == id.getAttributeNS(REL, "id") && it.getAttribute("Type") == "$REL/slide" }
        val slide = book.xml(book.relation(path, rel), PRESENTATION, "sld")
        require(slide.getAttribute("show") !in setOf("0","false") &&
            slide.descendants(PRESENTATION, "cNvPr").none { it.getAttribute("hidden") in setOf("1","true") }) {
            "Hidden slides and shapes are unsupported in a text-layout PDF."
        }
        slide.rejectParts(PRESENTATION, "pic", "graphicFrame", "oleObj", "contentPart", "timing")
        slide.rejectParts(DRAWING, "fld", "blip")
        val text = slide.descendants(PRESENTATION, "txBody").flatMap { it.children(DRAWING, "p") }
            .joinToString("\n\n") { paragraphText(it, DRAWING) }
        total += text.length
        require(text.isNotBlank() && total <= 131_072) { "Choose text slides with up to 131,072 characters in total." }
        text
    }
}

internal suspend fun epubText(file: File): List<CharSequence> = ZipFile(file).use { zip ->
    val book = BookPackage(zip)
    require(book.read("mimetype") == "application/epub+zip" && zip.getEntry("META-INF/encryption.xml") == null) {
        "Choose an unencrypted EPUB with local XHTML chapters."
    }
    val root = book.xml("META-INF/container.xml", CONTAINER, "container")
    val packagePath = book.resolve("", root.descendants(CONTAINER, "rootfile").single().getAttribute("full-path"))
    val opf = book.xml(packagePath, OPF, "package")
    require(opf.descendants(OPF, "meta").none { it.getAttribute("property") == "rendition:layout" && it.textContent.trim() == "pre-paginated" }) {
        "Fixed-layout EPUBs are unsupported."
    }
    val manifest = opf.children(OPF, "manifest").single().children(OPF, "item")
    val refs = opf.children(OPF,"spine").single().children(OPF,"itemref").filter { it.getAttribute("linear") != "no" }
    require(refs.size in 1..64) { "Choose an EPUB with 1–64 linear chapters." }
    var total = 0
    refs.map { ref ->
        currentCoroutineContext().ensureActive()
        require("rendition:layout-pre-paginated" !in ref.getAttribute("properties").split(' ')) { "Fixed-layout EPUBs are unsupported." }
        val item = manifest.single { it.getAttribute("id") == ref.getAttribute("idref") }
        require(item.getAttribute("media-type") == "application/xhtml+xml") { "Only XHTML spine documents are supported." }
        val markup = book.read(book.resolve(packagePath, item.getAttribute("href")))
        val styled = styledMarkup(MarkupTools.printable(markup, html = true))
        total += styled.length
        require(total <= 131_072) { "EPUB text exceeds 131,072 characters." }
        styled
    }
}
