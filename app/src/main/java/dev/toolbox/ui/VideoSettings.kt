package dev.toolbox.ui

import android.net.Uri
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import dev.toolbox.core.processing.VideoOperation
import dev.toolbox.core.processing.VideoOperation.*
import dev.toolbox.core.processing.VideoOptions
import dev.toolbox.core.processing.SourceAspectRatio
import dev.toolbox.core.processing.defaultVideoDimensions
import dev.toolbox.core.processing.upscaledVideoSize
import dev.toolbox.feature.image.readDisplayImageSize
import dev.toolbox.feature.video.readVideoSourceProperties

private val sourceFields = setOf(CROP, RESOLUTION, UPSCALE, COMPRESS, BITRATE, GIF, FRAMES, SLIDESHOW)
internal data class VideoSourceDefaults(val fields: Map<String, String>, val aspect: SourceAspectRatio? = null)

/** A null result indicates an active read. Manual field edits take precedence in the workbench. */
@Composable
internal fun videoSourceFields(op: VideoOperation?, uri: Uri?): VideoSourceDefaults? {
    if (op !in sourceFields || uri == null) return VideoSourceDefaults(emptyMap())
    val context = LocalContext.current
    return key(op?.kind, uri.toString()) {
        // SAF may return a destination immediately after recreating this Activity.
        var fields by rememberSaveable { mutableStateOf<Map<String, String>?>(null) }
        LaunchedEffect(Unit) {
            if (fields != null) return@LaunchedEffect
            if (op == SLIDESHOW) {
                fields = readDisplayImageSize(context, uri)?.let { photo ->
                    val (w, h) = defaultVideoDimensions(photo.width, photo.height, slideshow = true)
                    mapOf("width" to w.toString(), "height" to h.toString())
                }.orEmpty()
            } else {
                fields = readVideoSourceProperties(context, uri)?.let { source ->
                    when (op) {
                        COMPRESS -> mapOf("bitrate" to source.compressionKbps.toString())
                        BITRATE -> mapOf("bitrate" to source.encoderKbps.toString())
                        GIF, FRAMES -> {
                            val width = if (source.width in 2..2048 && source.height <= 2048 &&
                                source.width.toLong() * source.height <= 2_100_000) source.width
                                else defaultVideoDimensions(source.width, source.height).first
                            mapOf("width" to width.toString())
                        }
                        RESOLUTION, UPSCALE -> mapOf("width" to source.width.toString(), "height" to source.height.toString())
                        else -> {
                            val (w, h) = defaultVideoDimensions(source.width, source.height)
                            mapOf("width" to w.toString(), "height" to h.toString())
                        }
                    }
                }.orEmpty()
            }
        }
        fields?.let { source ->
            if (op == RESOLUTION && source.isNotEmpty()) {
                val ratio = SourceAspectRatio(source.getValue("width").toInt(), source.getValue("height").toInt())
                val (w, h) = defaultVideoDimensions(ratio.width, ratio.height)
                VideoSourceDefaults(mapOf("width" to w.toString(), "height" to h.toString()), ratio)
            } else VideoSourceDefaults(source)
        }
    }
}

private data class VideoField(val key: String, val label: String, val initial: String)

private fun videoFields(op: VideoOperation): List<VideoField> {
    val w = VideoField("width", "Width (px)", "320")
    val h = VideoField("height", "Height (px)", "240")
    val x = VideoField("x", "Left (px)", "0")
    val y = VideoField("y", "Top (px)", "0")
    val fps = VideoField("fps", "Frames per second", "12")
    return when (op) {
        TRIM -> listOf(VideoField("start","Start (ms)","0"), VideoField("end","End (ms)","1000"))
        SPLIT -> listOf(VideoField("split","Clip length (ms)","1000"))
        MONTAGE -> listOf(VideoField("end","Excerpt per video (ms)","1000"))
        STORYBOARD -> listOf(VideoField("frames","Number of frames","6"), VideoField("columns","Columns","3"))
        SLIDESHOW -> listOf(w.copy(initial = "1280"), h.copy(initial = "720"),
            VideoField("slideSeconds","Seconds per slide","2"))
        CROP -> listOf(x,y,w,h)
        RESOLUTION -> listOf(w,h)
        COMPRESS, BITRATE -> listOf(VideoField("bitrate","Video bitrate (kb/s)", if (op == COMPRESS) "640" else "1200"))
        FRAME_RATE -> listOf(fps)
        GIF, FRAMES -> listOf(w,fps)
        SPEED -> listOf(VideoField("speed","Playback speed (×)","1.5"))
        WATERMARK -> listOf(x,y)
        else -> emptyList()
    }
}

private fun modes(op: VideoOperation) = when(op) {
    ROTATE_FLIP -> listOf("clockwise","counterclockwise","180","horizontal","vertical")
    AUDIO_TRACK -> listOf("replace","mix")
    CONVERT, BATCH -> listOf("mp4","mkv")
    else -> emptyList()
}

internal fun videoOptions(op: VideoOperation, edits: Map<String,String>): VideoOptions {
    if (op == UPSCALE && "width" in edits && "height" in edits) {
        upscaledVideoSize(edits.getValue("width").toInt(), edits.getValue("height").toInt())
    }
    val raw = videoFields(op).associate { it.key to (edits[it.key] ?: it.initial) }
    fun integer(key: String, default: Int) = raw[key]?.let { it.toIntOrNull() ?: throw IllegalArgumentException("Enter a whole number for $key.") } ?: default
    return VideoOptions(op, integer("start",0).toLong(), integer("end",1000).toLong(), integer("split",1000).toLong(),
        integer("width",320), integer("height",240), integer("x",0), integer("y",0),
        integer("bitrate",1200), integer("fps",12),
        raw["speed"]?.let { it.toDoubleOrNull() ?: throw IllegalArgumentException("Enter a playback speed.") } ?: 1.0,
        edits["mode"] ?: modes(op).firstOrNull().orEmpty(), edits["text"].orEmpty(),
        frameCount = integer("frames",6), columns = integer("columns",3), slideSeconds = integer("slideSeconds",2),
    ).also { it.validate() }
}

@Composable
internal fun VideoSettings(op: VideoOperation, edits: Map<String,String>, enabled: Boolean, change: (String,String) -> Unit) {
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        if (op == UPSCALE) {
            val width = edits["width"]?.toIntOrNull()
            val height = edits["height"]?.toIntOrNull()
            if (width != null && height != null) {
                Text("$width × $height → ${width.toLong() * 2} × ${height.toLong() * 2} px")
            }
            Supporting("Experimental · 2× Lanczos · MP4. Output supports up to 2,048 px per side and 2.1 MP.")
        }
        for (field in videoFields(op)) {
            OutlinedTextField(edits[field.key] ?: field.initial, { if (it.length <= 12) change(field.key,it) },
                Modifier.fillMaxWidth(), label = { Text(field.label) }, singleLine = true, enabled = enabled,
                keyboardOptions = KeyboardOptions(keyboardType = if (field.key == "speed") KeyboardType.Decimal else KeyboardType.Number))
        }
        val choices = modes(op)
        if (choices.isNotEmpty()) {
            var open by remember(op) { mutableStateOf(false) }
            Box {
                OutlinedButton({ open = true }, enabled = enabled) { Text(edits["mode"] ?: choices.first()) }
                DropdownMenu(open, { open = false }) {
                    choices.forEach { mode -> DropdownMenuItem(text = { Text(mode) }, onClick = { change("mode",mode); open = false }) }
                }
            }
        }
        if (op == METADATA_EDIT) {
            OutlinedTextField(edits["text"].orEmpty(), { if (it.length <= 2048) change("text", it) },
                Modifier.fillMaxWidth(), label = { Text("MP4 tags") }, minLines = 3, enabled = enabled)
            Supporting("Enter one title, artist, album or comment assignment per line, such as title=Holiday. An empty value clears that tag.")
        }
    }
}
