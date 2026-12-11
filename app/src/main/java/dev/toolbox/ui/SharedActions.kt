package dev.toolbox.ui

import android.os.Build
import androidx.activity.ComponentActivity
import androidx.lifecycle.ViewModelProvider
import dev.toolbox.core.catalog.ToolCatalog
import dev.toolbox.core.processing.ConvertOperation
import dev.toolbox.core.processing.ImageOperation
import dev.toolbox.core.processing.PdfOperation
import dev.toolbox.core.processing.VideoOperation

internal data class SharedAction(val kind: String, val label: String, val imageAdjustment: String? = null)

internal fun sharedActions(mimeType: String, availableKinds: Set<String> = ToolCatalog.availableByKind.keys): List<SharedAction> {
    val actions = when {
        mimeType == "application/pdf" -> listOf(
            SharedAction(PdfOperation.SIGN.kind, "Sign PDF"),
            SharedAction(PdfOperation.COMPRESS.kind, PdfOperation.COMPRESS.title),
            SharedAction("pdf", "Merge PDFs"),
            SharedAction(ConvertOperation.PDF_MARKDOWN.kind, ConvertOperation.PDF_MARKDOWN.title),
        )
        (mimeType == "image/heic" || mimeType == "image/heif") && Build.VERSION.SDK_INT < 28 -> emptyList()
        mimeType == "image/*" || mimeType in ConvertOperation.IMAGE_PDF.inputMimes -> buildList {
            if (mimeType == "image/jpeg" || mimeType == "image/png") add(SharedAction("image", "Compress image"))
            add(SharedAction(ConvertOperation.IMAGE_PDF.kind, "Convert to PDF"))
            add(SharedAction(ImageOperation.RESIZE.kind, ImageOperation.RESIZE.title))
            add(SharedAction(ImageOperation.ADJUST.kind, "Blur image", imageAdjustment = "blur"))
        }
        mimeType == "video/*" || mimeType in ConvertOperation.VIDEO_FORMAT.inputMimes -> buildList {
            add(SharedAction(VideoOperation.TRIM.kind, VideoOperation.TRIM.title))
            add(SharedAction(VideoOperation.COMPRESS.kind, VideoOperation.COMPRESS.title))
            if (mimeType == "video/mp4") add(SharedAction(VideoOperation.MUTE.kind, VideoOperation.MUTE.title))
            add(SharedAction(VideoOperation.STORYBOARD.kind, VideoOperation.STORYBOARD.title))
        }
        mimeType == "audio/*" || mimeType in ConvertOperation.AUDIO_FORMAT.inputMimes -> listOf(
            SharedAction(ConvertOperation.AUDIO_TRIM.kind, ConvertOperation.AUDIO_TRIM.title),
            SharedAction(ConvertOperation.AUDIO_COMPRESS.kind, ConvertOperation.AUDIO_COMPRESS.title),
            SharedAction(ConvertOperation.AUDIO_FORMAT.kind, "Convert audio"),
            SharedAction(ConvertOperation.AUDIO_RINGTONE.kind, ConvertOperation.AUDIO_RINGTONE.title),
        )
        else -> emptyList()
    }
    return actions.filter { it.kind in availableKinds }
}

/** The share receiver has already validated read access and resolved the displayed name. */
internal fun prepareSharedAction(
    activity: ComponentActivity,
    model: ToolboxViewModel,
    file: SharedFile,
    action: SharedAction,
): Boolean {
    val state = model.workbench.value
    if (state.busy || state.queuedId != null) return false
    val source = SelectedDocument(file.uri, file.displayName)
    val conversion = ConvertOperation.fromKind(action.kind)
    if (conversion == null) return model.useSharedSource(action.kind, source)
    // ConvertWorkbench owns one activity-scoped model per tool. Use its same key and Hilt factory.
    val editor = ViewModelProvider(activity)[action.kind, ConvertModel::class.java]
    return editor.useSharedSource(conversion, source)
}
