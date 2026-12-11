package dev.toolbox.feature.pdf

import android.graphics.RectF
import com.tom_roush.pdfbox.contentstream.PDFStreamEngine
import com.tom_roush.pdfbox.contentstream.operator.Operator
import com.tom_roush.pdfbox.contentstream.operator.state.*
import com.tom_roush.pdfbox.contentstream.operator.text.*
import com.tom_roush.pdfbox.cos.*
import com.tom_roush.pdfbox.pdmodel.PDPage
import com.tom_roush.pdfbox.pdmodel.font.PDFont
import com.tom_roush.pdfbox.util.Matrix
import com.tom_roush.pdfbox.util.Vector
import dev.toolbox.core.processing.PdfRunEdit
import kotlinx.coroutines.ensureActive
import kotlin.coroutines.CoroutineContext

data class PdfTextHit(val target: PdfRunEdit, val bounds: RectF)

/** Track only the page's text operators. Form XObjects and annotation appearances have separate content streams. */
internal class PdfTextHitMap(private val page: PDPage, private val number: Int, private val task: CoroutineContext) : PDFStreamEngine() {
    val hits = mutableListOf<PdfTextHit>()
    private val crop = page.cropBox
    private val rotation = Math.floorMod(page.rotation, 360)
    private var operator = -1
    private var string = 0
    private var nested = false
    private var alternateDepth = 0
    private var operations = 0
    private var glyphs = 0
    private var eligible = false
    private val text = StringBuilder()
    private val rect = RectF()

    init {
        listOf(BeginText(), EndText(), Concatenate(), SetGraphicsStateParameters(), Save(), Restore(), NextLine(),
            SetCharSpacing(), MoveText(), MoveTextSetLeading(), SetFontAndSize(), ShowText(), ShowTextAdjusted(),
            SetTextLeading(), SetMatrix(), SetTextRenderingMode(), SetTextRise(), SetWordSpacing(),
            SetTextHorizontalScaling(), ShowTextLine(), ShowTextLineAndSpace()).forEach(::addOperator)
    }

    override fun processOperator(op: Operator, operands: MutableList<COSBase>?) {
        task.ensureActive()
        require(++operations <= 120_000) { "This page has too many drawing commands to edit." }
        if (nested) { super.processOperator(op, operands); return }
        when (op.name) {
            "BMC", "BDC" -> {
                val props = when (val value = operands?.getOrNull(1)) {
                    is COSDictionary -> value
                    is COSName -> resources?.getProperties(value)?.cosObject
                    else -> null
                }
                if (alternateDepth > 0 || props?.containsKey("ActualText") == true) alternateDepth++
            }
            "EMC" -> if (alternateDepth > 0) alternateDepth--
            "Tj", "TJ", "'", "\"" -> { operator++; string = 0 }
        }
        nested = true
        try { super.processOperator(op, operands) } finally { nested = false }
    }

    override fun showText(bytes: ByteArray) {
        val index = string++
        val state = graphicsState.textState
        val mode = state.renderingMode
        eligible = alternateDepth == 0 && (mode.isFill || mode.isStroke) && state.font != null
        rect.setEmpty()
        text.setLength(0)
        super.showText(bytes)
        if (eligible && text.isNotBlank() && !rect.isEmpty && rect.intersect(0f, 0f, 1f, 1f)) {
            require(hits.size < 8_000) { "This page has too many text runs to select visually." }
            val value = text.toString()
            hits.add(PdfTextHit(PdfRunEdit(number, operator, index, value, value), RectF(rect)))
        }
    }

    override fun showGlyph(matrix: Matrix, font: PDFont, code: Int, advance: Vector) {
        task.ensureActive()
        require(++glyphs <= 200_000) { "This page contains too many glyphs to preview." }
        if (!eligible) return
        val unicode = font.toUnicode(code)
        if (unicode.isNullOrEmpty() || unicode.any(Char::isISOControl) || text.length + unicode.length > 512) {
            eligible = false
            return
        }
        text.append(unicode)
        // The text rendering matrix includes font size, rise, horizontal scaling and the graphics transform.
        val corners = if (font.isVertical) arrayOf(matrix.transformPoint(-.5f, 0f), matrix.transformPoint(.5f, 0f),
            matrix.transformPoint(-.5f, advance.y), matrix.transformPoint(.5f, advance.y)) else
            arrayOf(matrix.transformPoint(0f, -.2f), matrix.transformPoint(advance.x, -.2f),
                matrix.transformPoint(0f, .85f), matrix.transformPoint(advance.x, .85f))
        val glyph = RectF(Float.POSITIVE_INFINITY, Float.POSITIVE_INFINITY, Float.NEGATIVE_INFINITY, Float.NEGATIVE_INFINITY)
        for (pt in corners) {
            val x = (pt.x - crop.lowerLeftX) / crop.width
            val y = (pt.y - crop.lowerLeftY) / crop.height
            val u = when (rotation) { 0 -> x; 90 -> y; 180 -> 1f - x; else -> 1f - y }
            val v = when (rotation) { 0 -> 1f - y; 90 -> x; 180 -> y; else -> 1f - x }
            glyph.left = minOf(glyph.left, u)
            glyph.right = maxOf(glyph.right, u)
            glyph.top = minOf(glyph.top, v)
            glyph.bottom = maxOf(glyph.bottom, v)
        }
        rect.union(glyph)
    }
}
