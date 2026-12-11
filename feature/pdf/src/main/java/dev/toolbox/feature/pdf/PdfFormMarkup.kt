package dev.toolbox.feature.pdf

import com.tom_roush.pdfbox.cos.COSArray
import com.tom_roush.pdfbox.cos.COSDictionary
import com.tom_roush.pdfbox.cos.COSName
import com.tom_roush.pdfbox.pdmodel.PDDocument
import com.tom_roush.pdfbox.pdmodel.PDPageContentStream
import com.tom_roush.pdfbox.pdmodel.common.PDRectangle
import com.tom_roush.pdfbox.pdmodel.interactive.form.PDCheckBox
import com.tom_roush.pdfbox.pdmodel.interactive.form.PDTextField
import com.tom_roush.pdfbox.util.Matrix
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import java.util.Collections
import java.util.IdentityHashMap

internal suspend fun checkMarkupFormTree(doc: PDDocument) {
    val form = doc.documentCatalog.cosObject.getDictionaryObject("AcroForm") as? COSDictionary ?: return
    val roots = form.getDictionaryObject("Fields") as? COSArray ?: return
    val visited = Collections.newSetFromMap(IdentityHashMap<COSDictionary, Boolean>())
    val job = currentCoroutineContext()
    fun check(nodes: COSArray, parent: COSDictionary?, depth: Int) {
        require(depth <= 64 && nodes.size() <= 16_384) { "The PDF form is too complex." }
        for (index in 0 until nodes.size()) {
            job.ensureActive()
            val field = nodes.getObject(index) as? COSDictionary
            require(field != null && visited.size < 16_384 && visited.add(field)) { "The PDF form tree is invalid or too large." }
            val declaredParent = field.getDictionaryObject("Parent")
            require(declaredParent == null || declaredParent === parent) { "The PDF form has inconsistent field references." }
            (field.getDictionaryObject("Kids") as? COSArray)?.let { check(it, field, depth + 1) }
        }
    }
    check(roots, null, 0)
}

internal suspend fun fillPdfFields(doc: PDDocument, values: String, progress: suspend (Int) -> Unit) {
    val form = requireNotNull(doc.documentCatalog.acroForm) { "The PDF has no AcroForm." }
    require(!form.hasXFA()) { "XFA forms cannot be filled here." }
    val lines = values.lines().filter { it.isNotBlank() }
    require(lines.size in 1..128) { "Enter 1–128 field=value lines." }
    val seen = mutableSetOf<String>()
    for ((index, line) in lines.withIndex()) {
        currentCoroutineContext().ensureActive()
        val separator = line.indexOf('=')
        require(separator > 0) { "Enter one field=value pair per line." }
        val name = line.substring(0, separator).trim()
        val value = line.substring(separator + 1)
        require(seen.add(name)) { "Specify each form field once." }
        val field = requireNotNull(form.getField(name)) { "The PDF has no field named ‘$name’." }
        require(!field.isReadOnly) { "The field ‘$name’ is read-only." }
        when (field) {
            is PDTextField -> {
                require(field.maxLen <= 0 || value.length <= field.maxLen) { "The value exceeds the field’s maximum length." }
                field.value = value
            }
            is PDCheckBox -> when (value.trim().lowercase()) {
                "on", "true", "yes" -> {
                    require(!field.onValue.isNullOrBlank()) { "This checkbox has no checked state." }
                    field.check()
                }
                "off", "false", "no" -> field.unCheck()
                else -> throw IllegalArgumentException("Enter on or off for ‘$name’.")
            }
            else -> throw IllegalArgumentException("Only AcroForm text fields and checkboxes can be filled.")
        }
        progress(90 * (index + 1) / lines.size)
    }
}

internal suspend fun flattenPdfAppearances(doc: PDDocument, progress: suspend (Int) -> Unit) {
    val catalog = doc.documentCatalog
    val form = catalog.acroForm
    require(form?.hasXFA() != true && form?.needAppearances != true) { "Flattening requires static, up-to-date field appearances." }
    require(catalog.cosObject.getDictionaryObject("StructTreeRoot") == null) { "Flattening tagged annotations is unsupported." }
    val widgets = Collections.newSetFromMap(IdentityHashMap<COSDictionary, Boolean>())
    if (form != null) for (field in form.fieldTree) {
        if (field is com.tom_roush.pdfbox.pdmodel.interactive.form.PDTerminalField) {
            require(field.widgets.isNotEmpty() && field.fieldType != "Sig") { "The PDF has fields without flattenable widgets." }
            widgets.addAll(field.widgets.map { it.cosObject })
        }
    }
    val job = currentCoroutineContext()
    val types = setOf("Widget", "Highlight", "Underline", "StrikeOut", "Squiggly", "Square", "Circle", "FreeText", "Ink", "Stamp", "Line", "Polygon", "PolyLine")
    var total = 0
    for ((index, page) in doc.pages.withIndex()) {
        job.ensureActive()
        val annotationArray = page.cosObject.getDictionaryObject(COSName.ANNOTS) as? COSArray
        if (annotationArray != null && annotationArray.size() > 0) {
            total += annotationArray.size()
            require(total <= 16_384) { "The PDF exceeds the flattening limit of 16,384 annotations." }
            PDPageContentStream(doc, page, PDPageContentStream.AppendMode.APPEND, true, true).use { stream ->
                for (annotation in page.annotations) {
                    job.ensureActive()
                    require(annotation.subtype in types && !annotation.isHidden && !annotation.isInvisible && !annotation.isNoView &&
                        !annotation.isNoRotate && !annotation.isNoZoom && annotation.optionalContent == null &&
                        listOf("Popup", "IRT", "A", "AA").none { annotation.cosObject.getDictionaryObject(it) != null }) {
                        "This PDF contains hidden, interactive or unsupported annotations. Flattening would lose information."
                    }
                    if (annotation.subtype == "Widget") {
                        require(widgets.remove(annotation.cosObject)) { "This PDF contains a widget outside its form." }
                    }
                    val rect = requireNotNull(annotation.rectangle) { "An annotation has no rectangle." }
                    val ap = requireNotNull(annotation.normalAppearanceStream) { "An annotation has no normal appearance to flatten." }
                    val bounds = requireNotNull(ap.bBox) { "An appearance has no bounding box." }
                    val transform = appearancePlacement(rect, bounds, ap.matrix)
                    stream.saveGraphicsState()
                    stream.transform(transform)
                    stream.drawForm(ap)
                    stream.restoreGraphicsState()
                }
            }
            page.cosObject.removeItem(COSName.ANNOTS)
        }
        progress(90 * (index + 1) / doc.numberOfPages)
    }
    require(total > 0 && widgets.isEmpty()) { "The PDF has no visible annotations, or some widgets cannot be flattened." }
    catalog.cosObject.removeItem(COSName.ACRO_FORM)
}

private fun appearancePlacement(rect: PDRectangle, bbox: PDRectangle, matrix: Matrix): Matrix {
    val corners = listOf(
        matrix.transformPoint(bbox.lowerLeftX, bbox.lowerLeftY), matrix.transformPoint(bbox.upperRightX, bbox.lowerLeftY),
        matrix.transformPoint(bbox.upperRightX, bbox.upperRightY), matrix.transformPoint(bbox.lowerLeftX, bbox.upperRightY),
    )
    val minX = corners.minOf { it.x }
    val minY = corners.minOf { it.y }
    val sx = rect.width / (corners.maxOf { it.x } - minX)
    val sy = rect.height / (corners.maxOf { it.y } - minY)
    require(sx.isFinite() && sy.isFinite() && sx > 0 && sy > 0) { "An annotation has an invalid appearance transform." }
    return Matrix(sx, 0f, 0f, sy, rect.lowerLeftX - minX * sx, rect.lowerLeftY - minY * sy)
}
