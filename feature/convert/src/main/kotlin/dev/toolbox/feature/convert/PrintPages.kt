package dev.toolbox.feature.convert

import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.Typeface
import android.graphics.pdf.PdfDocument
import android.text.Layout
import android.text.SpannableString
import android.text.Spanned
import android.text.StaticLayout
import android.text.TextPaint
import android.text.style.ForegroundColorSpan
import android.text.style.RelativeSizeSpan
import android.text.style.StyleSpan
import android.text.style.TypefaceSpan
import dev.toolbox.feature.image.decodePrintImage
import dev.toolbox.feature.text.MarkdownPage
import dev.toolbox.feature.text.MarkdownStyle
import java.io.File
import kotlin.math.min
import kotlin.math.sqrt
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive

internal fun styledMarkup(page: MarkdownPage): CharSequence = SpannableString(page.text).apply {
    for (span in page.spans) {
        fun put(style: Any) = setSpan(style, span.start, span.end, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
        when (span.style) {
            MarkdownStyle.HEADING -> {
                put(StyleSpan(Typeface.BOLD))
                put(RelativeSizeSpan(when (span.level) { 1 -> 1.8f; 2 -> 1.5f; else -> 1.25f }))
            }
            MarkdownStyle.BOLD -> put(StyleSpan(Typeface.BOLD))
            MarkdownStyle.ITALIC -> put(StyleSpan(Typeface.ITALIC))
            MarkdownStyle.CODE -> put(TypefaceSpan("monospace"))
            MarkdownStyle.LINK -> put(ForegroundColorSpan(Color.rgb(31,72,102)))
        }
    }
}

private const val WIDTH = 595
private const val HEIGHT = 842
private const val MARGIN = 36
private const val PAGE_LIMIT = 256

private fun layout(value: CharSequence, width: Int, size: Float): StaticLayout {
    val paint = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
        textSize = size
        color = Color.BLACK
        typeface = Typeface.create("sans-serif", Typeface.NORMAL)
    }
    return StaticLayout.Builder.obtain(value, 0, value.length, paint, width)
        .setAlignment(Layout.Alignment.ALIGN_NORMAL).setIncludePad(false).setLineSpacing(2f, 1f).build()
}

private inline fun PdfDocument.sheet(width: Int, height: Int, draw: (Canvas) -> Unit) {
    require(pages.size < PAGE_LIMIT) { "The conversion exceeds 256 output pages." }
    val page = startPage(PdfDocument.PageInfo.Builder(width, height, pages.size + 1).create())
    try {
        page.canvas.drawColor(Color.WHITE)
        draw(page.canvas)
    } finally { finishPage(page) }
}

internal suspend fun PdfDocument.printChapters(chapters: List<CharSequence>, progress: suspend (Int) -> Unit) {
    for ((index, chapter) in chapters.withIndex()) {
        currentCoroutineContext().ensureActive()
        require(chapter.isNotBlank()) { "Choose a document with printable text." }
        val layout = layout(chapter, WIDTH - MARGIN * 2, 12f)
        var line = 0
        while (line < layout.lineCount) {
            currentCoroutineContext().ensureActive()
            val top = layout.getLineTop(line)
            var end = line
            while (end < layout.lineCount && layout.getLineBottom(end) <= top + HEIGHT - MARGIN * 2) end++
            require(end > line) { "A line is too tall to fit on a PDF page." }
            sheet(WIDTH, HEIGHT) { canvas ->
                canvas.save()
                canvas.translate(MARGIN.toFloat(), MARGIN.toFloat() - top)
                canvas.clipRect(0, top, layout.width, layout.getLineBottom(end-1))
                layout.draw(canvas)
                canvas.restore()
            }
            line = end
            progress(10 + ((index + line.toDouble()/layout.lineCount) * 75 / chapters.size).toInt())
        }
    }
}

internal suspend fun PdfDocument.printImages(inputs: List<File>, progress: suspend (Int) -> Unit) {
    val edge = min(1800, sqrt(8_000_000.0 / inputs.size).toInt())
    val paint = Paint(Paint.FILTER_BITMAP_FLAG or Paint.ANTI_ALIAS_FLAG)
    inputs.forEachIndexed { index, file ->
        val image = decodePrintImage(file, edge)
        try {
            val wide = image.width > image.height
            val w = if (wide) HEIGHT else WIDTH
            val h = if (wide) WIDTH else HEIGHT
            val ratio = min((w-48f)/image.width, (h-48f)/image.height)
            val dx = (w - image.width * ratio) / 2f
            val dy = (h - image.height * ratio) / 2f
            sheet(w,h) { it.drawBitmap(image, null, RectF(dx,dy,w-dx,h-dy), paint) }
        } finally { image.recycle() }
        progress(10 + 75*(index+1)/inputs.size)
    }
}

private fun columnLabel(column: Int): String {
    var n = column + 1
    val label = StringBuilder()
    while (n > 0) {
        n--
        label.append('A' + n % 26)
        n /= 26
    }
    return label.reverse().toString()
}

/** Print wide sheets in column bands, repeating the actual column letters on every page. */
internal suspend fun PdfDocument.printCells(rows: List<List<String>>, progress: suspend (Int) -> Unit) {
    val columns = rows.maxOfOrNull { it.size } ?: 0
    require(columns > 0 && rows.any { row -> row.any(String::isNotBlank) }) { "The worksheet has no printable values." }
    val border = Paint().apply { style = Paint.Style.STROKE; strokeWidth = 0.5f; color = Color.LTGRAY }
    val header = Paint(Paint.ANTI_ALIAS_FLAG).apply { textSize = 10f; typeface = Typeface.DEFAULT_BOLD }
    for (first in 0 until columns step 8) {
        val count = min(8, columns-first)
        val width = (HEIGHT-2*MARGIN)/count
        var row = 0
        while (row < rows.size) {
            val task = currentCoroutineContext()
            task.ensureActive()
            sheet(HEIGHT,WIDTH) { canvas ->
                var y = MARGIN
                for (i in 0 until count) canvas.drawText(columnLabel(first+i), (MARGIN+i*width+4).toFloat(), y+12f, header)
                y += 18
                while (row < rows.size) {
                    task.ensureActive()
                    val cells = List(count) { layout(rows[row].getOrElse(first+it) { "" }, width-8, 10f) }
                    val height = cells.maxOf { it.height } + 8
                    require(height <= WIDTH - MARGIN*2 - 18) { "A worksheet cell is too tall to fit on a page." }
                    if (y + height > WIDTH - MARGIN) break
                    for ((i,cell) in cells.withIndex()) {
                        val x = MARGIN+i*width
                        canvas.drawRect(x.toFloat(), y.toFloat(), (x+width).toFloat(), (y+height).toFloat(), border)
                        canvas.save()
                        canvas.translate(x+4f, y+4f)
                        cell.draw(canvas)
                        canvas.restore()
                    }
                    row++
                    y += height
                }
            }
            progress(10 + ((first + count * row.toDouble()/rows.size) * 75 / columns).toInt())
        }
    }
}
