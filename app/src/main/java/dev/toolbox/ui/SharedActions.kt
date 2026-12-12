package dev.toolbox.ui

import android.os.Build
import androidx.activity.ComponentActivity
import androidx.lifecycle.ViewModelProvider
import dev.toolbox.core.catalog.ToolCatalog
import dev.toolbox.core.processing.ConvertOperation
import dev.toolbox.core.processing.ImageOperation
import dev.toolbox.core.processing.PdfOperation
import dev.toolbox.core.processing.VideoOperation

internal enum class SharedMediaBatch(val kind: String, val title: String, val fileOptions: ConvertOperation) {
    COMPRESS_VIDEOS(VideoOperation.COMPRESS.kind, "Compress videos", ConvertOperation.VIDEO_FORMAT),
    CONVERT_VIDEOS(ConvertOperation.VIDEO_FORMAT.kind, "Convert videos", ConvertOperation.VIDEO_FORMAT),
    COMPRESS_AUDIO(ConvertOperation.AUDIO_COMPRESS.kind, "Compress audio files", ConvertOperation.AUDIO_COMPRESS),
    CONVERT_AUDIO(ConvertOperation.AUDIO_FORMAT.kind, "Convert audio files", ConvertOperation.AUDIO_FORMAT);

    val editorKey get() = "separate-$kind"
    fun action() = SharedAction(kind, title, detail = "Save each file separately.", batch = this)
}

internal data class SharedAction(val kind: String, val label: String, val imageMode: String? = null,
                                val detail: String? = null, val batch: SharedMediaBatch? = null)

private fun supportsSharedPhoto(mime: String): Boolean {
    if (mime in setOf("image/heic", "image/heif") && Build.VERSION.SDK_INT < 28) return false
    return mime == "image/*" || mime in ConvertOperation.IMAGE_PDF.inputMimes
}

private fun supportsSharedVideo(mime: String) = mime == "video/*" || mime in ConvertOperation.VIDEO_FORMAT.inputMimes
private fun supportsSharedAudio(mime: String) = mime == "audio/*" || mime in ConvertOperation.AUDIO_FORMAT.inputMimes

internal fun sharedActions(mimeTypes: List<String>, availableKinds: Set<String> = ToolCatalog.availableByKind.keys): List<SharedAction> {
    val count = mimeTypes.size
    val actions = when {
        count == 1 -> singleFileActions(mimeTypes.single())
        count in 2..32 && mimeTypes.all { it == "application/pdf" } -> listOf(SharedAction("pdf", "Merge PDFs"))
        count >= 2 && mimeTypes.all(::supportsSharedPhoto) -> buildList {
            if (count <= ImageOperation.BATCH.maxInputs) add(SharedAction(ImageOperation.BATCH.kind, "Compress photos", imageMode = "compress"))
            if (count <= ImageOperation.COLLAGE.maxInputs) add(SharedAction(ImageOperation.COLLAGE.kind, ImageOperation.COLLAGE.title))
            if (count <= ConvertOperation.IMAGE_PDF.maxInputs) add(SharedAction(ConvertOperation.IMAGE_PDF.kind, ConvertOperation.IMAGE_PDF.title))
        }
        count >= 2 && mimeTypes.all(::supportsSharedVideo) -> buildList {
            if (count <= VideoOperation.MERGE.maxSources) add(SharedAction(VideoOperation.MERGE.kind, VideoOperation.MERGE.title))
            if (count <= CONVERT_BATCH_LIMIT) {
                add(SharedMediaBatch.COMPRESS_VIDEOS.action())
                add(SharedMediaBatch.CONVERT_VIDEOS.action())
            }
        }
        count >= 2 && mimeTypes.all(::supportsSharedAudio) -> buildList {
            val merge = ConvertOperation.AUDIO_MERGE
            val mix = ConvertOperation.AUDIO_MIX
            if (count in merge.minInputs..merge.maxInputs) {
                add(SharedAction(merge.kind, merge.title, detail = "Play the tracks one after another."))
            }
            if (count in mix.minInputs..mix.maxInputs) {
                add(SharedAction(mix.kind, mix.title, detail = "Play the tracks together from the start."))
            }
            if (count <= CONVERT_BATCH_LIMIT) {
                add(SharedMediaBatch.COMPRESS_AUDIO.action())
                add(SharedMediaBatch.CONVERT_AUDIO.action())
            }
        }
        else -> emptyList()
    }
    return actions.filter { it.kind in availableKinds }
}

private fun singleFileActions(mimeType: String): List<SharedAction> = when {
    mimeType == "application/pdf" -> listOf(
        SharedAction(PdfOperation.SIGN.kind, "Sign PDF"),
        SharedAction(PdfOperation.COMPRESS.kind, PdfOperation.COMPRESS.title),
        SharedAction("pdf", "Merge PDFs"),
        SharedAction(ConvertOperation.PDF_MARKDOWN.kind, ConvertOperation.PDF_MARKDOWN.title),
    )
    supportsSharedPhoto(mimeType) -> buildList {
        if (mimeType == "image/jpeg" || mimeType == "image/png") add(SharedAction("image", "Compress image"))
        add(SharedAction(ConvertOperation.IMAGE_PDF.kind, "Convert to PDF"))
        add(SharedAction(ImageOperation.RESIZE.kind, ImageOperation.RESIZE.title))
        add(SharedAction(ImageOperation.ADJUST.kind, "Blur image", imageMode = "blur"))
        add(SharedAction(ImageOperation.UPSCALE.kind, ImageOperation.UPSCALE.title))
    }
    supportsSharedVideo(mimeType) -> buildList {
        add(SharedAction(VideoOperation.TRIM.kind, VideoOperation.TRIM.title))
        add(SharedAction(VideoOperation.COMPRESS.kind, VideoOperation.COMPRESS.title))
        if (mimeType == "video/mp4") add(SharedAction(VideoOperation.MUTE.kind, VideoOperation.MUTE.title))
        add(SharedAction(VideoOperation.STORYBOARD.kind, VideoOperation.STORYBOARD.title))
    }
    supportsSharedAudio(mimeType) -> listOf(
        SharedAction(ConvertOperation.AUDIO_TRIM.kind, ConvertOperation.AUDIO_TRIM.title),
        SharedAction(ConvertOperation.AUDIO_COMPRESS.kind, ConvertOperation.AUDIO_COMPRESS.title),
        SharedAction(ConvertOperation.AUDIO_FORMAT.kind, "Convert audio"),
        SharedAction(ConvertOperation.AUDIO_RINGTONE.kind, ConvertOperation.AUDIO_RINGTONE.title),
    )
    else -> emptyList()
}

/** The receiver has validated read access and resolved the displayed names. */
internal fun prepareSharedAction(
    activity: ComponentActivity,
    model: ToolboxViewModel,
    files: List<SharedFile>,
    action: SharedAction,
): Boolean {
    val state = model.workbench.value
    if (state.busy || state.queuedId != null) return false
    val sources = files.map { SelectedDocument(it.uri, it.displayName) }
    action.batch?.let { mode ->
        val editor = ViewModelProvider(activity)[mode.editorKey, ConvertModel::class.java]
        return editor.useSharedSources(mode.fileOptions, sources)
    }
    val conversion = ConvertOperation.fromKind(action.kind)
    if (conversion == null) return model.useSharedSources(action.kind, sources)
    // ConvertWorkbench owns one activity-scoped model per tool. Use its same key and Hilt factory.
    val editor = ViewModelProvider(activity)[action.kind, ConvertModel::class.java]
    return editor.useSharedSources(conversion, sources)
}
