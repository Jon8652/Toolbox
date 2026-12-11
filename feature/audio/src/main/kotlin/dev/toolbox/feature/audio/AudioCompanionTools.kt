package dev.toolbox.feature.audio

import dev.toolbox.core.media.nativeMediaUnavailableReason
import dev.toolbox.core.processing.ProcessingLimits
import dev.toolbox.core.processing.ConvertOperation
import dev.toolbox.core.processing.ConvertOptions
import java.io.File
import java.nio.file.Files
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext

class AudioCompanionTools {
    suspend fun process(options: ConvertOptions, input: File, output: File, progress: suspend (Int) -> Unit) {
        withContext(Dispatchers.IO) {
            options.validate()
            require(input.isFile && input.length() in 12..ProcessingLimits.AUDIO_BYTES) { "Choose a local audio file smaller than 4 GiB." }
            require(input.canonicalFile != output.canonicalFile && (!output.exists() || output.isFile && output.length() == 0L)) {
                "Choose a new output separate from the source audio."
            }
            val stream = inspect(input)
            var complete = false
            try {
                if (options.operation == ConvertOperation.AUDIO_TAGS) {
                    require(stream.demuxer == "mp3") { "Choose an MP3 file for tag editing." }
                    editMp3(input, output, options.audioTags, progress)
                    require(inspect(output).demuxer == "mp3") { "Could not verify the edited MP3." }
                } else {
                    require(options.operation == ConvertOperation.AUDIO_WAVEFORM || options.operation == ConvertOperation.AUDIO_NOTES)
                    nativeMediaUnavailableReason()?.let { throw IllegalArgumentException(it) }
                    val notes = if (options.operation == ConvertOperation.AUDIO_NOTES) parseAudioNotes(options.audioNotes) else null
                    val pcm = Files.createTempFile(output.absoluteFile.parentFile!!.toPath(), "analysis-", ".pcm").toFile()
                    try {
                        decodePcmFile(input, stream, stream.rate, stream.channels, pcm) { progress(it * 70 / 100) }
                        if (notes == null) {
                            drawWaveform(pcm, stream.rate, stream.channels, output) { progress(70 + it * 29 / 100) }
                        } else {
                            val frames = pcm.length() / (stream.channels * 2)
                            require(notes.last().ms * stream.rate < frames * 1000) { "A timestamp is outside the decoded audio." }
                            output.bufferedWriter(Charsets.UTF_8).use { writer ->
                                for ((index, note) in notes.withIndex()) {
                                    currentCoroutineContext().ensureActive()
                                    writer.append(formatAudioTime(note.ms)).append('\t').append(note.text).append('\n')
                                    progress(70 + (index + 1) * 29 / notes.size)
                                }
                            }
                        }
                    } finally { pcm.delete() }
                }
                currentCoroutineContext().ensureActive()
                progress(100)
                complete = true
            } finally { if (!complete) output.delete() }
        }
    }
}
