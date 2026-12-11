package dev.toolbox.feature.pdf

import com.tom_roush.pdfbox.contentstream.operator.Operator
import com.tom_roush.pdfbox.cos.COSArray
import com.tom_roush.pdfbox.cos.COSBase
import com.tom_roush.pdfbox.cos.COSDictionary
import com.tom_roush.pdfbox.cos.COSName
import com.tom_roush.pdfbox.cos.COSString
import com.tom_roush.pdfbox.pdfparser.PDFStreamParser
import com.tom_roush.pdfbox.pdfwriter.ContentStreamWriter
import com.tom_roush.pdfbox.pdmodel.PDDocument
import com.tom_roush.pdfbox.pdmodel.PDPage
import com.tom_roush.pdfbox.pdmodel.common.PDStream
import com.tom_roush.pdfbox.pdmodel.font.PDFont
import dev.toolbox.core.processing.PdfOptions
import dev.toolbox.core.processing.PdfRunEdit
import dev.toolbox.core.processing.parsePdfPages
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.IOException

private const val PAGE_BYTES = 4 * 1024 * 1024
private const val DOCUMENT_BYTES = 64 * 1024 * 1024
private const val RUN_LIMIT = 65_536
private const val MATCH_LIMIT = 5_000

internal suspend fun editPdfText(doc: PDDocument, options: PdfOptions, progress: suspend (Int) -> Unit) {
    val count = doc.numberOfPages
    val editsByPage = options.runEdits.groupBy { it.page }
    val selected = if (editsByPage.isNotEmpty()) editsByPage.keys.sorted() else if (options.pages.isBlank()) (1..count).toList() else parsePdfPages(options.pages, count)
    require(selected.all { it in 1..count }) { "An edited page is missing. Select the text again." }
    var decodedBytes = 0
    var matches = 0
    for ((index, number) in selected.withIndex()) {
        currentCoroutineContext().ensureActive()
        val page = doc.getPage(number - 1)
        if (page.hasContents()) {
            // PDF pages may share streams. Only the selected page gets a new /Contents reference.
            val content = boundedEditCommands(page, DOCUMENT_BYTES - decodedBytes)
            decodedBytes += content.size
            matches += rewriteTextRuns(doc, page, content, options, MATCH_LIMIT - matches, editsByPage[number].orEmpty())
        }
        progress((index + 1) * 100 / selected.size)
    }
    require(matches == options.runEdits.size || options.runEdits.isEmpty()) { "Selected text changed or is no longer editable. Select it again." }
    require(matches > 0) {
        "No editable match on the selected pages. Match case and use text within a single text run. Scans, form content and text split across commands cannot be replaced here."
    }
}

internal suspend fun boundedEditCommands(page: PDPage, remaining: Int = DOCUMENT_BYTES): ByteArray {
    val limit = minOf(PAGE_BYTES, remaining)
    val content = ByteArrayOutputStream()
    val streams = page.contentStreams
    val buffer = ByteArray(32 * 1024)
    while (streams.hasNext()) {
        val stream = streams.next()
        require(!stream.cosObject.containsKey(COSName.F)) { "External page content cannot be edited." }
        stream.createInputStream().use { input ->
            while (true) {
                currentCoroutineContext().ensureActive()
                val n = input.read(buffer)
                if (n < 0) break
                require(n < limit - content.size()) { "Editing supports 4 MiB of commands per page and 64 MiB across the selected pages." }
                content.write(buffer, 0, n)
            }
        }
        require(content.size() < limit) { "Too many page content streams." }
        content.write(10)
    }
    return content.toByteArray()
}

private suspend fun rewriteTextRuns(doc: PDDocument, page: PDPage, data: ByteArray, options: PdfOptions, remaining: Int, edits: List<PdfRunEdit>): Int {
    val targets = edits.associateBy { it.operatorIndex to it.stringIndex }
    var operatorIndex = -1
    val parser = PDFStreamParser(data)
    val tokens = ArrayList<Any>()
    val operands = ArrayList<COSBase>()
    val fonts = ArrayList<PDFont?>()
    var font: PDFont? = null
    var inText = false
    var alternateTextDepth = 0
    var matches = 0
    val task = currentCoroutineContext()
    while (true) {
        task.ensureActive()
        val token = parser.parseNextToken() ?: break
        require(tokens.size < 120_000) { "This page has too many drawing commands to edit." }
        tokens.add(token)
        if (token is COSBase) {
            operands.add(token)
            continue
        }
        require(token is Operator) { "Unrecognized PDF command." }
        when (token.name) {
            "BT" -> inText = true
            "ET" -> inText = false
            "q" -> fonts.add(font)
            "Q" -> font = if (fonts.isEmpty()) null else fonts.removeAt(fonts.lastIndex)
            "Tf" -> font = (operands.firstOrNull() as? COSName)?.let { page.resources?.getFont(it) }
            "gs" -> (operands.firstOrNull() as? COSName)?.let { name ->
                page.resources?.getExtGState(name)?.fontSetting?.let { font = it.font }
            }
            "BMC", "BDC" -> {
                val attributes = when (val props = operands.getOrNull(1)) {
                    is COSDictionary -> props
                    is COSName -> page.resources?.getProperties(props)?.cosObject
                    else -> null
                }
                if (alternateTextDepth > 0 || attributes?.containsKey("ActualText") == true) alternateTextDepth++
            }
            "EMC" -> if (alternateTextDepth > 0) alternateTextDepth--
            "Tj", "'", "\"", "TJ" -> {
                operatorIndex++
                val currentFont = font
                if (inText && alternateTextDepth == 0 && currentFont != null) {
                    val operand = operands.lastOrNull()
                    fun replace(string: COSString, index: Int) {
                        val target = targets[operatorIndex to index]
                        if (target != null || edits.isEmpty()) {
                            matches += replaceRun(string, currentFont, options, remaining - matches, target)
                        }
                    }
                    if (operand is COSString) replace(operand, 0)
                    if (operand is COSArray) {
                        var index = 0
                        for (entry in operand) if (entry is COSString) replace(entry, index++)
                    }
                }
            }
        }
        operands.clear()
    }
    if (matches > 0) {
        val updated = PDStream(doc)
        updated.createOutputStream(COSName.FLATE_DECODE).buffered().use { stream ->
            val writer = ContentStreamWriter(stream)
            for (chunk in tokens.asSequence().chunked(1024)) {
                task.ensureActive()
                writer.writeTokens(chunk)
            }
        }
        page.setContents(updated)
    }
    return matches
}

private fun replaceRun(run: COSString, font: PDFont, options: PdfOptions, remaining: Int, target: PdfRunEdit?): Int {
    val raw = run.bytes
    require(raw.size <= RUN_LIMIT) { "This PDF contains a text run over 64 KiB." }
    val input = ByteArrayInputStream(raw)
    val text = StringBuilder()
    // Each Unicode boundary maps to a byte offset in the original font-specific string.
    val offsets = ArrayList<Int>(raw.size + 1).apply { add(0) }
    while (input.available() > 0) {
        val before = input.available()
        val code = font.readCode(input)
        require(input.available() < before) { "Invalid PDF character code." }
        val unicode = font.toUnicode(code)?.takeIf(String::isNotEmpty) ?: "\u0000"
        require(unicode.length <= RUN_LIMIT - text.length) { "Decoded text exceeds the per-run limit." }
        text.append(unicode)
        repeat(unicode.length - 1) { offsets.add(-1) }
        offsets.add(raw.size - input.available())
    }
    if (target != null) {
        require(text.toString() == target.original) { "The selected text changed. Select it again." }
        run.setValue(encodeReplacement(font, target.replacement, raw, text, offsets))
        return 1
    }
    val find = options.findText
    var hit = text.indexOf(find)
    if (hit < 0) return 0
    val replacement = encodeReplacement(font, options.replacementText, raw, text, offsets)
    val changed = ByteArrayOutputStream()
    var previous = 0
    var count = 0
    while (hit >= 0) {
        val end = hit + find.length
        val first = offsets[hit]
        val last = offsets[end]
        require(first >= 0 && last >= 0) { "The match cuts through a ligature. Replace the entire glyph." }
        require(++count <= remaining) { "Use a smaller page selection (up to 5,000 matches per edit)." }
        require(changed.size() + first - previous + replacement.size <= RUN_LIMIT) { "Replacement text exceeds 64 KiB in a single run." }
        changed.write(raw, previous, first - previous)
        changed.write(replacement)
        previous = last
        hit = text.indexOf(find, end)
    }
    require(changed.size() + raw.size - previous <= RUN_LIMIT) { "Replacement text exceeds 64 KiB in a single run." }
    changed.write(raw, previous, raw.size - previous)
    run.setValue(changed.toByteArray())
    return count
}

private fun encodeReplacement(font: PDFont, replacement: String, raw: ByteArray, text: StringBuilder, offsets: List<Int>): ByteArray {
    val result = ByteArrayOutputStream()
    var i = 0
    while (i < replacement.length) {
        val glyph = String(Character.toChars(replacement.codePointAt(i)))
        var existing = text.indexOf(glyph)
        while (existing >= 0 && (offsets[existing] < 0 || offsets[existing + glyph.length] < 0)) {
            existing = text.indexOf(glyph, existing + 1)
        }
        if (existing >= 0) {
            val start = offsets[existing]
            result.write(raw, start, offsets[existing + glyph.length] - start)
        } else {
            val unsupported = "The original font cannot represent part of the replacement. Choose text supported by this font."
            val bytes = try { font.encode(glyph) } catch (ex: IllegalArgumentException) { throw IOException(unsupported, ex) }
                catch (ex: UnsupportedOperationException) { throw IOException(unsupported, ex) }
            val check = ByteArrayInputStream(bytes)
            require(bytes.isNotEmpty() && font.toUnicode(font.readCode(check)) == glyph && check.available() == 0) { unsupported }
            result.write(bytes)
        }
        i += glyph.length
    }
    return result.toByteArray()
}
