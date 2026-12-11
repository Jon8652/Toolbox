package dev.toolbox.core.processing

import dev.toolbox.core.processing.ConvertOperation.*
import org.junit.Assert.*
import org.junit.Test

class AudioSettingsTest {
    @Test fun fixedFileTypesAndSourceCountsMatchTheAudioWorkflows() {
        for ((op, type) in mapOf(AUDIO_SPLIT to "application/zip", AUDIO_NOTES to "text/plain", AUDIO_TAGS to "audio/mpeg", AUDIO_WAVEFORM to "image/png"))
            assertEquals(type, ConvertOptions(op, audioFormat = "flac").outputMime)
        for (op in listOf(AUDIO_MIX, AUDIO_MERGE)) assertEquals(2..8, op.minInputs..op.maxInputs)
        assertEquals("audio/mp4", ConvertOptions(AUDIO_COMPRESS).outputMime)
        assertFalse(AUDIO_TAGS.needsNativeMedia)
        assertTrue(AUDIO_NOTES.privateDraft)
    }

    @Test fun validationRejectsUnavailableCompressionAndInvalidAudioControls() {
        fun fails(op: ConvertOperation, settings: AudioSettings = AudioSettings(), format: String = "wav") {
            assertTrue(op.title, runCatching { ConvertOptions(op, audioFormat = format, audioSettings = settings).validate() }.isFailure)
        }
        fails(AUDIO_COMPRESS, format = "ogg")
        fails(AUDIO_COMPRESS, AudioSettings(bitrateKbps = 512), "m4a")
        fails(AUDIO_COMPRESS, AudioSettings(quality = 13), "flac")
        fails(AUDIO_RESAMPLE, AudioSettings(channels = 1), "ogg")
        fails(AUDIO_SPLIT, AudioSettings(splitMs = 0))
        fails(AUDIO_FADE, AudioSettings(fadeInMs = 0, fadeOutMs = 0))
        fails(AUDIO_DENOISE, AudioSettings(noiseDb = 0))
        fails(AUDIO_EQ, AudioSettings(midDb = -13))
        fails(AUDIO_PITCH, AudioSettings(semitones = Double.NaN))
        fails(AUDIO_SPEED, AudioSettings(speed = 0.0))
        fails(AUDIO_SILENCE, AudioSettings(silenceMs = -1))
        assertTrue(runCatching { ConvertOptions(AUDIO_RINGTONE, endMs = 30_001).validate() }.isFailure)
        ConvertOptions(AUDIO_RESAMPLE, audioFormat = "ogg", audioSettings = AudioSettings(sampleRate = 48_000, channels = 2)).validate()
    }
}
