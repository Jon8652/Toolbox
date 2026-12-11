package dev.toolbox.feature.audio

import dev.toolbox.core.catalog.ToolEntry
import dev.toolbox.core.catalog.ToolGroup
import dev.toolbox.core.catalog.ToolStatus
import dev.toolbox.core.media.nativeMediaUnavailableReason
import dev.toolbox.core.processing.ConvertOperation
import dev.toolbox.core.processing.ConvertOperation.*

private fun entry(op: ConvertOperation, description: String, title: String = op.title, route: String = op.kind): ToolEntry {
    val reason = if (op.needsNativeMedia) nativeMediaUnavailableReason() else null
    return ToolEntry(title, if (reason == null) ToolStatus.AVAILABLE else ToolStatus.UNSUPPORTED,
        reason ?: description, route.takeIf { reason == null })
}

val audioTools = ToolGroup("audio", "Audio", listOf(
    entry(AUDIO_FORMAT, "Export WAV, AAC in M4A, FLAC or Ogg Vorbis."),
    entry(AUDIO_TRIM, "Save the interval between two timestamps."),
    entry(AUDIO_SPLIT, "Save numbered segments of equal length and a final remainder in a ZIP."),
    entry(AUDIO_MERGE, "Join tracks in the order you choose."),
    entry(AUDIO_MIX, "Layer tracks from the beginning with equal gain."),
    entry(AUDIO_COMPRESS, "Choose an AAC bitrate or a FLAC compression level."),
    ToolEntry("Record audio", ToolStatus.AVAILABLE, "Record with the microphone and save an AAC file in M4A.", "audio_record"),
    entry(AUDIO_FADE, "Choose how long the track fades in and out."),
    entry(AUDIO_NORMALIZE, "Adjust the peak to −1 dBFS."),
    entry(AUDIO_DENOISE, "Reduce background noise with a frequency-domain filter."),
    entry(AUDIO_EQ, "Adjust the bass, midrange and treble."),
    entry(AUDIO_PITCH, "Shift pitch by up to one octave while preserving tempo."),
    entry(AUDIO_SPEED, "Change the tempo from 0.25× to 4× while preserving pitch."),
    entry(AUDIO_RESAMPLE, "Set the output sample rate and choose mono or stereo."),
    entry(AUDIO_SILENCE, "Remove quiet intervals using a threshold and minimum duration."),
    entry(AUDIO_RINGTONE, "Export a clip of up to 30 seconds for Android’s sound settings."),
    entry(AUDIO_TAGS, "Edit supported ID3 fields and keep the original MP3 audio."),
    entry(AUDIO_TAGS, "Apply the same tags to separate MP3 copies.", "Batch MP3 tags", "audio_batch_tags"),
    entry(AUDIO_FORMAT, "Convert up to 16 audio files into a chosen folder.", "Batch audio conversion", "audio_batch"),
    entry(AUDIO_NOTES, "Listen to a track and write your own timestamped notes."),
    entry(AUDIO_WAVEFORM, "View the track’s amplitude over time and export a PNG."),
    ToolEntry("MP3 encoding", ToolStatus.UNSUPPORTED, "The bundled FFmpeg Min build includes an MP3 decoder only."),
))
