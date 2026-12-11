package dev.toolbox.feature.pdf

import com.tom_roush.pdfbox.cos.COSName
import com.tom_roush.pdfbox.pdmodel.PDDocument
import com.tom_roush.pdfbox.pdmodel.PDPage
import com.tom_roush.pdfbox.pdmodel.PDPageContentStream
import com.tom_roush.pdfbox.pdmodel.PDResources
import com.tom_roush.pdfbox.pdmodel.common.PDRectangle
import com.tom_roush.pdfbox.pdmodel.font.PDFont
import com.tom_roush.pdfbox.pdmodel.graphics.color.PDColor
import com.tom_roush.pdfbox.pdmodel.graphics.color.PDDeviceRGB
import com.tom_roush.pdfbox.pdmodel.graphics.state.PDExtendedGraphicsState
import com.tom_roush.pdfbox.pdmodel.interactive.annotation.PDAnnotationMarkup
import com.tom_roush.pdfbox.pdmodel.interactive.annotation.PDAnnotationSquareCircle
import com.tom_roush.pdfbox.pdmodel.interactive.annotation.PDAnnotationText
import com.tom_roush.pdfbox.pdmodel.interactive.annotation.PDAnnotationTextMarkup
import com.tom_roush.pdfbox.pdmodel.interactive.annotation.PDAppearanceDictionary
import com.tom_roush.pdfbox.pdmodel.interactive.annotation.PDAppearanceStream
import dev.toolbox.core.processing.PdfOptions

internal fun annotatePdf(doc: PDDocument, page: PDPage, view: VisiblePdfPage, options: PdfOptions, font: PDFont?) {
    val rect = view.rect(options.region)
    val left = rect.lowerLeftX
    val bottom = rect.lowerLeftY
    val right = rect.upperRightX
    val top = rect.upperRightY
    val corners = listOf(left to top, right to top, left to bottom, right to bottom).map { (x, y) -> view.toUser.transformPoint(x, y) }
    val minX = corners.minOf { it.x }
    val minY = corners.minOf { it.y }
    val pageRect = PDRectangle(minX, minY, corners.maxOf { it.x } - minX, corners.maxOf { it.y } - minY)
    val annotation = when (options.mode) {
        "highlight", "underline", "strike" -> {
            val subtype = when (options.mode) { "highlight" -> "Highlight"; "underline" -> "Underline"; else -> "StrikeOut" }
            PDAnnotationTextMarkup(subtype).apply {
                quadPoints = corners.flatMap { listOf(it.x, it.y) }.toFloatArray()
            }
        }
        "comment" -> PDAnnotationText().apply {
            require(options.value.isNotBlank() && options.value.length <= 2048) { "Enter a comment of 1–2,048 characters." }
            name = "Comment"
            setNoRotate(false)
            setNoZoom(false)
        }
        "rectangle", "ellipse" -> PDAnnotationSquareCircle(if (options.mode == "ellipse") "Circle" else "Square")
        "text" -> PDAnnotationMarkup().apply {
            cosObject.setName(COSName.SUBTYPE, "FreeText")
            defaultAppearance = "/ToolboxFont 12 Tf 0 g"
        }
        else -> throw IllegalArgumentException("Choose a supported annotation type.")
    }
    annotation.rectangle = pageRect
    annotation.page = page
    annotation.isPrinted = true
    annotation.contents = options.value
    val color = when (options.mode) {
        "highlight", "comment" -> floatArrayOf(1f, .86f, .12f)
        "text" -> floatArrayOf(0f, 0f, 0f)
        else -> floatArrayOf(.08f, .25f, .70f)
    }
    annotation.color = PDColor(color, PDDeviceRGB.INSTANCE)
    val appearance = PDAppearanceStream(doc).apply { bBox = pageRect; resources = PDResources() }
    if (font != null) appearance.resources.put(COSName.getPDFName("ToolboxFont"), font)
    PDPageContentStream(doc, appearance).use { stream ->
        stream.transform(view.toUser)
        stream.setNonStrokingColor(color[0], color[1], color[2])
        stream.setStrokingColor(color[0], color[1], color[2])
        val line = minOf(2f, rect.width / 8, rect.height / 8)
        stream.setLineWidth(line)
        when (options.mode) {
            "highlight" -> {
                stream.setGraphicsStateParameters(PDExtendedGraphicsState().apply { nonStrokingAlphaConstant = .38f })
                stream.addRect(left, bottom, rect.width, rect.height)
                stream.fill()
            }
            "underline", "strike" -> {
                val y = if (options.mode == "underline") bottom + line else (top + bottom) / 2
                stream.moveTo(left, y)
                stream.lineTo(right, y)
                stream.stroke()
            }
            "rectangle" -> {
                stream.addRect(left + line / 2, bottom + line / 2, rect.width - line, rect.height - line)
                stream.stroke()
            }
            "ellipse" -> stream.strokeEllipse(rect, line)
            "comment" -> {
                val side = minOf(22f, rect.width, rect.height)
                stream.addRect(left, top - side, side, side)
                stream.fill()
                stream.setStrokingColor(.3f, .26f, .05f)
                for (i in 1..3) {
                    val y = top - i * side / 4
                    stream.moveTo(left + side / 5, y)
                    stream.lineTo(left + side * .8f, y)
                    stream.stroke()
                }
            }
            "text" -> stream.writeFittedText(options.value, rect, requireNotNull(font), 24f)
        }
    }
    annotation.appearance = PDAppearanceDictionary().apply { setNormalAppearance(appearance) }
    page.annotations.add(annotation)
}

private fun PDPageContentStream.strokeEllipse(rect: PDRectangle, line: Float) {
    val cx = rect.lowerLeftX + rect.width / 2
    val cy = rect.lowerLeftY + rect.height / 2
    val rx = (rect.width - line) / 2
    val ry = (rect.height - line) / 2
    val dx = rx * .55228475f
    val dy = ry * .55228475f
    moveTo(cx + rx, cy)
    curveTo(cx + rx, cy + dy, cx + dx, cy + ry, cx, cy + ry)
    curveTo(cx - dx, cy + ry, cx - rx, cy + dy, cx - rx, cy)
    curveTo(cx - rx, cy - dy, cx - dx, cy - ry, cx, cy - ry)
    curveTo(cx + dx, cy - ry, cx + rx, cy - dy, cx + rx, cy)
    closePath()
    stroke()
}
