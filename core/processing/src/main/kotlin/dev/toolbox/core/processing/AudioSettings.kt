package dev.toolbox.core.processing

import dev.toolbox.core.processing.ConvertOperation.*

data class AudioSettings(
    val splitMs: Long = 1_000,
    val bitrateKbps: Int = 128,
    val quality: Int = 5,
    val fadeInMs: Long = 250,
    val fadeOutMs: Long = 250,
    val noiseDb: Int = -35,
    val bassDb: Int = 0,
    val midDb: Int = 0,
    val trebleDb: Int = 0,
    val semitones: Double = 0.0,
    val speed: Double = 1.0,
    val sampleRate: Int = 44_100,
    val channels: Int = 2,
    val silenceDb: Int = -40,
    val silenceMs: Long = 300,
) {
    fun validate(op: ConvertOperation, format: String) {
        when (op) {
            AUDIO_SPLIT -> require(splitMs in 100..1_800_000) { "Choose a segment length between 100 ms and 30 minutes." }
            AUDIO_COMPRESS -> {
                require(format in listOf("m4a", "flac")) { "Select AAC or FLAC for adjustable compression." }
                if (format == "flac") require(quality in 0..12) { "Choose a FLAC compression level from 0 to 12." }
                else require(bitrateKbps in 32..256) { "Choose a bitrate from 32 to 256 kb/s." }
            }
            AUDIO_FADE -> require(fadeInMs in 0..1_800_000 && fadeOutMs in 0..1_800_000 && fadeInMs + fadeOutMs > 0) { "Choose at least one fade, within 30 minutes." }
            AUDIO_DENOISE -> require(noiseDb in -80..-20) { "Use a noise floor from −80 to −20 dB." }
            AUDIO_EQ -> require(listOf(bassDb, midDb, trebleDb).all { it in -12..12 }) { "Use a gain from −12 to +12 dB for each band." }
            AUDIO_PITCH -> require(semitones in -12.0..12.0) { "Choose a pitch shift within one octave." }
            AUDIO_SPEED -> require(speed in 0.25..4.0) { "Choose a speed from 0.25× to 4×." }
            AUDIO_RESAMPLE -> {
                require(sampleRate in sampleRates && channels in 1..2) { "Select a supported sample rate and channel count." }
                require(format != "ogg" || sampleRate == 48_000 && channels == 2) { "Ogg export requires 48 kHz stereo." }
            }
            AUDIO_SILENCE -> require(silenceDb in -80..-10 && silenceMs in 10..10_000) { "Use a threshold from −80 to −10 dB and a quiet interval of 10–10,000 ms." }
            else -> Unit
        }
    }
    companion object {
        val sampleRates = listOf(8000, 16000, 22050, 24000, 32000, 44100, 48000, 88200, 96000)
    }
}
