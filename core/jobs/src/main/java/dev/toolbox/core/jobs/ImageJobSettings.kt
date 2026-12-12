package dev.toolbox.core.jobs

import dev.toolbox.core.processing.CollagePlacement
import dev.toolbox.core.processing.ImageOperation
import dev.toolbox.core.processing.ImageOptions
import org.json.JSONArray
import org.json.JSONObject

internal fun ImageOptions.toJobSettings(): String = JSONObject().apply {
    when (operation) {
        ImageOperation.UPSCALE -> { put("scale", amount.toInt()); put("mode", mode) }
        ImageOperation.RESIZE -> { put("width", width); put("height", height) }
        ImageOperation.ROTATE -> put("degrees", degrees)
        ImageOperation.FLIP -> put("axis", axis)
        ImageOperation.CROP -> put("region", JSONArray(region))
        ImageOperation.CONVERT -> { put("format", format); put("quality", quality) }
        else -> {
            put("mode", mode)
            put("value", value)
            put("color", color)
            put("amount", amount.toDouble())
            put("points", points)
            put("columns", columns)
            if (placements.isNotEmpty()) put("placements", JSONArray().apply {
                for (p in placements) put(JSONArray(listOf(p.x.toDouble(), p.y.toDouble(), p.zoom.toDouble(), p.quarterTurns)))
            })
            put("width", width)
            put("height", height)
            put("degrees", degrees)
            put("region", JSONArray(region))
            put("format", format)
            put("quality", quality)
        }
    }
}.toString()

internal fun JobRecord.imageOptions(op: ImageOperation): ImageOptions {
    val json = JSONObject(requireNotNull(optionsJson))
    return when (op) {
        ImageOperation.UPSCALE -> ImageOptions(op, amount = json.getInt("scale").toFloat(), mode = json.getString("mode"))
        ImageOperation.RESIZE -> ImageOptions(op, width = json.getInt("width"), height = json.getInt("height"))
        ImageOperation.ROTATE -> ImageOptions(op, degrees = json.getInt("degrees"))
        ImageOperation.FLIP -> ImageOptions(op, axis = json.getString("axis"))
        ImageOperation.CROP -> {
            val values = json.getJSONArray("region")
            require(values.length() == 4)
            ImageOptions(op, region = List(4) { values.getDouble(it).toFloat() })
        }
        ImageOperation.CONVERT -> ImageOptions(op, format = json.getString("format"), quality = json.getInt("quality"))
        else -> {
            val region = json.getJSONArray("region")
            require(region.length() == 4)
            ImageOptions(op, width = json.getInt("width"), height = json.getInt("height"), degrees = json.getInt("degrees"),
                region = List(4) { region.getDouble(it).toFloat() }, format = json.getString("format"),
                quality = json.getInt("quality"), mode = json.getString("mode"), value = json.getString("value"),
                color = json.getString("color"), amount = json.getDouble("amount").toFloat(),
                points = json.getString("points"), columns = json.getInt("columns"),
                placements = if (json.has("placements")) {
                    val items = json.getJSONArray("placements")
                    require(items.length() <= ImageOperation.COLLAGE.maxInputs)
                    List(items.length()) { i ->
                        val p = items.getJSONArray(i)
                        require(p.length() in 3..4)
                        val turns = if (p.length() == 4) p.getInt(3) else 0
                        CollagePlacement(p.getDouble(0).toFloat(), p.getDouble(1).toFloat(), p.getDouble(2).toFloat(), turns)
                    }
                } else emptyList())
        }
    }.also { it.validate() }
}
