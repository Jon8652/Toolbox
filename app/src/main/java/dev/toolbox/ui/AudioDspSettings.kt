package dev.toolbox.ui

import androidx.compose.runtime.Composable
import dev.toolbox.core.processing.AudioSettings
import dev.toolbox.core.processing.ConvertOperation.*
import dev.toolbox.core.processing.ConvertOptions

@Composable
internal fun AudioDspSettings(options: ConvertOptions, enabled: Boolean, change: (ConvertOptions) -> Unit) {
    val s = options.audioSettings
    fun update(settings: AudioSettings) = change(options.copy(audioSettings = settings))
    when (options.operation) {
        AUDIO_SPLIT -> ConversionMilliseconds("Segment length (ms)", s.splitMs, enabled) { update(s.copy(splitMs = it)) }
        AUDIO_MERGE -> Supporting("Arrange 2–8 tracks in playback order.")
        AUDIO_MIX -> Supporting("Choose 2–8 tracks. Each starts at zero and contributes an equal share of the mix.")
        AUDIO_COMPRESS -> if (options.audioFormat == "flac")
            AudioChoice("Compression level", s.quality, (0..12).toList(), enabled) { update(s.copy(quality = it)) }
        else AudioChoice("Bitrate (kb/s)", s.bitrateKbps, listOf(32, 48, 64, 96, 128, 160, 192, 224, 256), enabled) { update(s.copy(bitrateKbps = it)) }
        AUDIO_FADE -> {
            ConversionMilliseconds("Fade in (ms)", s.fadeInMs, enabled) { update(s.copy(fadeInMs = it)) }
            ConversionMilliseconds("Fade out (ms)", s.fadeOutMs, enabled) { update(s.copy(fadeOutMs = it)) }
        }
        AUDIO_DENOISE -> AudioChoice("Noise floor (dB)", s.noiseDb, (-80..-20 step 5).toList(), enabled) { update(s.copy(noiseDb = it)) }
        AUDIO_EQ -> {
            val gains = (-12..12).toList()
            AudioChoice("Bass · 200 Hz (dB)", s.bassDb, gains, enabled) { update(s.copy(bassDb = it)) }
            AudioChoice("Mid · 1 kHz (dB)", s.midDb, gains, enabled) { update(s.copy(midDb = it)) }
            AudioChoice("Treble · 3 kHz (dB)", s.trebleDb, gains, enabled) { update(s.copy(trebleDb = it)) }
        }
        AUDIO_PITCH -> AudioChoice("Pitch (semitones)", s.semitones, (-12..12).map(Int::toDouble), enabled) { update(s.copy(semitones = it)) }
        AUDIO_SPEED -> AudioChoice("Playback speed (×)", s.speed, (1..16).map { it / 4.0 }, enabled) { update(s.copy(speed = it)) }
        AUDIO_RESAMPLE -> {
            AudioChoice("Sample rate (Hz)", s.sampleRate, AudioSettings.sampleRates, enabled) { update(s.copy(sampleRate = it)) }
            ConversionChoice("Channels", s.channels, listOf(1, 2), enabled, { if (it == 1) "Mono" else "Stereo" }) { update(s.copy(channels = it)) }
        }
        AUDIO_SILENCE -> {
            AudioChoice("Silence threshold (dB)", s.silenceDb, (-80..-10 step 5).toList(), enabled) { update(s.copy(silenceDb = it)) }
            ConversionMilliseconds("Minimum silence (ms)", s.silenceMs, enabled) { update(s.copy(silenceMs = it)) }
        }
        AUDIO_RINGTONE -> Supporting("Export up to 30 seconds. You can select the saved clip in Android’s sound settings.")
        else -> Unit
    }
}

@Composable
private fun <T> AudioChoice(label: String, value: T, choices: List<T>, enabled: Boolean, change: (T) -> Unit) {
    ConversionChoice(label, value, choices, enabled, { it.toString() }, change)
}
