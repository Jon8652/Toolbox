package dev.toolbox.core.jobs

import dev.toolbox.core.processing.AudioSettings
import dev.toolbox.core.processing.ConvertOperation
import dev.toolbox.core.processing.ConvertOptions
import org.json.JSONObject

fun ConvertOptions.toJobSettings(): String {
    require(!operation.privateDraft) { "Private audio drafts stay in memory." }
    validate()
    return JSONObject().apply {
        put("version", 2)
        put("kind", operation.kind)
        put("from", from)
        put("to", to)
        put("audioFormat", audioFormat)
        put("imageFormat", imageFormat)
        put("videoFormat", videoFormat)
        put("startMs", startMs)
        put("endMs", endMs)
        if (operation.hasAudioEncoder) put("audio", JSONObject().apply {
            put("splitMs", audioSettings.splitMs)
            put("bitrateKbps", audioSettings.bitrateKbps)
            put("quality", audioSettings.quality)
            put("fadeInMs", audioSettings.fadeInMs)
            put("fadeOutMs", audioSettings.fadeOutMs)
            put("noiseDb", audioSettings.noiseDb)
            put("bassDb", audioSettings.bassDb)
            put("midDb", audioSettings.midDb)
            put("trebleDb", audioSettings.trebleDb)
            put("semitones", audioSettings.semitones)
            put("speed", audioSettings.speed)
            put("sampleRate", audioSettings.sampleRate)
            put("channels", audioSettings.channels)
            put("silenceDb", audioSettings.silenceDb)
            put("silenceMs", audioSettings.silenceMs)
        })
    }.toString()
}

fun decodeConvertSettings(operation: ConvertOperation, encoded: String): ConvertOptions {
    val json = JSONObject(encoded)
    val version = json.getInt("version")
    require(!operation.privateDraft && version in 1..2 && json.getString("kind") == operation.kind) { "Unsupported conversion settings." }
    val audio = if (version == 2 && operation.hasAudioEncoder) json.getJSONObject("audio").let {
        AudioSettings(
            splitMs = it.getLong("splitMs"),
            bitrateKbps = it.getInt("bitrateKbps"),
            quality = it.getInt("quality"),
            fadeInMs = it.getLong("fadeInMs"),
            fadeOutMs = it.getLong("fadeOutMs"),
            noiseDb = it.getInt("noiseDb"),
            bassDb = it.getInt("bassDb"),
            midDb = it.getInt("midDb"),
            trebleDb = it.getInt("trebleDb"),
            semitones = it.getDouble("semitones"),
            speed = it.getDouble("speed"),
            sampleRate = it.getInt("sampleRate"),
            channels = it.getInt("channels"),
            silenceDb = it.getInt("silenceDb"),
            silenceMs = it.getLong("silenceMs"),
        )
    } else AudioSettings()
    return ConvertOptions(operation, json.getString("from"), json.getString("to"), json.getString("audioFormat"),
        json.getLong("startMs"), json.getLong("endMs"), json.getString("imageFormat"), json.getString("videoFormat"), audio).also { it.validate() }
}
