package dev.toolbox.core.jobs

import dev.toolbox.core.processing.PdfOperation
import dev.toolbox.core.processing.PdfOptions
import org.json.JSONArray
import org.json.JSONObject

/** The job kind is the discriminator. Persist only the parameters used by that operation. */
internal fun PdfOptions.toJobSettings(): String = JSONObject().apply {
    when (operation) {
        PdfOperation.EXTRACT, PdfOperation.DELETE, PdfOperation.REORDER, PdfOperation.SPLIT_RANGES -> put("pages", pages)
        PdfOperation.ROTATE -> { put("pages", pages); put("degrees", degrees) }
        PdfOperation.CROP -> { put("pages", pages); put("margins", JSONArray(margins)) }
        PdfOperation.RENDER -> { put("pages", pages); put("dpi", dpi) }
        PdfOperation.INSERT_BLANK -> put("position", position)
        PdfOperation.SPLIT_COUNT -> put("chunkSize", chunkSize)
        PdfOperation.SPLIT_SIZE, PdfOperation.METADATA, PdfOperation.BOOKMARKS, PdfOperation.FILL_FORM -> put("value", value)
        PdfOperation.WATERMARK, PdfOperation.HEADER_FOOTER, PdfOperation.SIGN, PdfOperation.ANNOTATE, PdfOperation.REDACT -> {
            put("pages", pages)
            put("mode", mode)
            put("value", value)
            put("region", JSONArray(region))
            if (operation == PdfOperation.SIGN && mode == "draw") put("points", points)
        }
        else -> Unit
    }
}.toString()

internal fun JobRecord.pdfOptions(operation: PdfOperation): PdfOptions {
    val settings = JSONObject(requireNotNull(optionsJson) { "PDF job settings are missing." })
    val options = when (operation) {
        PdfOperation.EXTRACT, PdfOperation.DELETE, PdfOperation.REORDER, PdfOperation.SPLIT_RANGES ->
            PdfOptions(operation, pages = settings.getString("pages"))
        PdfOperation.ROTATE -> PdfOptions(operation, pages = settings.getString("pages"), degrees = settings.getInt("degrees"))
        PdfOperation.CROP -> {
            val margins = settings.getJSONArray("margins")
            require(margins.length() == 4) { "Expected four crop margins." }
            PdfOptions(operation, pages = settings.getString("pages"), margins = List(4) { margins.getDouble(it).toFloat() })
        }
        PdfOperation.RENDER -> PdfOptions(operation, pages = settings.getString("pages"), dpi = settings.getInt("dpi"))
        PdfOperation.INSERT_BLANK -> PdfOptions(operation, position = settings.getInt("position"))
        PdfOperation.SPLIT_COUNT -> PdfOptions(operation, chunkSize = settings.getInt("chunkSize"))
        PdfOperation.SPLIT_SIZE, PdfOperation.METADATA, PdfOperation.BOOKMARKS, PdfOperation.FILL_FORM ->
            PdfOptions(operation, value = settings.getString("value"))
        PdfOperation.WATERMARK, PdfOperation.HEADER_FOOTER, PdfOperation.SIGN, PdfOperation.ANNOTATE, PdfOperation.REDACT -> {
            val region = settings.getJSONArray("region")
            require(region.length() == 4)
            PdfOptions(operation, pages = settings.getString("pages"), mode = settings.getString("mode"),
                value = settings.getString("value"), region = List(4) { region.getDouble(it).toFloat() },
                points = settings.optString("points"))
        }
        else -> PdfOptions(operation)
    }
    return options.also { it.validate() }
}
