package dev.toolbox.core.jobs

import dev.toolbox.core.processing.VideoOperation
import dev.toolbox.core.processing.VideoOptions
import org.json.JSONObject

internal fun VideoOptions.toJobSettings(): String = JSONObject().apply {
    require(text.isEmpty()) { "User-entered metadata is transient." }
    put("startMs", startMs); put("endMs", endMs); put("splitMs", splitMs)
    put("width", width); put("height", height); put("x", x); put("y", y)
    put("bitrateKbps", bitrateKbps); put("fps", fps); put("speed", speed); put("mode", mode)
    if (operation == VideoOperation.STORYBOARD) {
        put("frameCount", frameCount)
        put("columns", columns)
    }
    if (operation == VideoOperation.SLIDESHOW) put("slideSeconds", slideSeconds)
}.toString()

internal fun JobRecord.videoOptions(op: VideoOperation): VideoOptions {
    val json = optionsJson?.let(::JSONObject)
    if (json == null) {
        require(op == VideoOperation.MUTE || op == VideoOperation.EXTRACT_AUDIO) { "Re-enter the video settings and submit a new job." }
        return VideoOptions(op)
    }
    return VideoOptions(op, json.getLong("startMs"), json.getLong("endMs"), json.getLong("splitMs"),
        json.getInt("width"), json.getInt("height"), json.getInt("x"), json.getInt("y"),
        json.getInt("bitrateKbps"), json.getInt("fps"), json.getDouble("speed"), json.getString("mode"),
        frameCount = json.optInt("frameCount", 6), columns = json.optInt("columns", 3),
        slideSeconds = json.optInt("slideSeconds", 2)).also { it.validate() }
}
