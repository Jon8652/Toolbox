package dev.toolbox.feature.video

import dev.toolbox.core.processing.VideoOperation
import dev.toolbox.core.processing.VideoOptions
import dev.toolbox.core.processing.VideoProcessor
import java.io.File
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext

class ToolboxVideoProcessor : VideoProcessor {
    private val tracks = LocalVideoProcessor()

    override suspend fun process(operation: VideoOperation, input: File, output: File, progress: suspend (Int) -> Unit) =
        processInputs(VideoOptions(operation), listOf(input), output, progress)

    override suspend fun processInputs(options: VideoOptions, inputs: List<File>, output: File, progress: suspend (Int) -> Unit) =
        withContext(Dispatchers.IO) {
            options.validate()
            val operation = options.operation
            val sources = inputs.size - if (operation.hasAttachment) 1 else 0
            require(sources in operation.minSources..operation.maxSources) { "Select the required sources and attachment." }
            require(inputs.all { it.isFile && it.length() in 1..VIDEO_BYTE_LIMIT } && inputs.sumOf(File::length) <= VIDEO_BYTE_LIMIT) {
                "Select local inputs totaling within the supported file size."
            }
            require(inputs.none { it.canonicalFile == output.canonicalFile } && (!output.exists() || output.isFile && output.length() == 0L)) {
                "Select a new output separate from the inputs."
            }
            var success = false
            try {
                currentCoroutineContext().ensureActive()
                progress(0)
                when (operation) {
                    VideoOperation.MUTE, VideoOperation.EXTRACT_AUDIO -> tracks.process(operation, inputs.single(), output, progress)
                    VideoOperation.METADATA_EDIT, VideoOperation.METADATA_VIEW -> videoMetadata(options, inputs.single(), output, progress)
                    VideoOperation.BURN -> burnSubtitles(inputs.first(), inputs.last(), output, progress)
                    VideoOperation.STORYBOARD -> createStoryboard(options, inputs.single(), output, progress)
                    VideoOperation.SLIDESHOW -> createSlideshow(options, inputs, output, progress)
                    else -> processVideoEdit(options, inputs, output, progress)
                }
                require(output.length() in 1..VIDEO_BYTE_LIMIT) { "The output is empty or exceeds the supported file size." }
                currentCoroutineContext().ensureActive()
                progress(100)
                success = true
            } finally {
                if (!success) output.delete()
            }
        }
}
