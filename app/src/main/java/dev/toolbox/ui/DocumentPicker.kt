package dev.toolbox.ui

import android.app.Activity
import android.content.Context
import android.content.Intent
import android.net.Uri
import androidx.activity.result.contract.ActivityResultContract
import dev.toolbox.core.processing.PdfOperation
import dev.toolbox.core.processing.ImageOperation
import dev.toolbox.core.processing.VideoOperation
import dev.toolbox.core.processing.VideoOptions
import dev.toolbox.core.processing.ImageOptions

data class DocumentSelection(val uris: List<Uri>, val flags: Int)

internal class DocumentPicker(
    private val create: Boolean,
    private val imageOutput: ImageOptions? = null,
    private val videoOutput: VideoOptions? = null,
) : ActivityResultContract<String, DocumentSelection?>() {
    override fun createIntent(context: Context, input: String): Intent {
        val operation = PdfOperation.fromKind(input)
        val imageOperation = ImageOperation.fromKind(input)
        val video = VideoOperation.fromKind(input)
        val attachmentTypes = when (input) {
            "video_png_attachment" -> arrayOf("image/png")
            "video_audio_attachment" -> arrayOf("audio/mp4", "audio/aac","audio/x-aac","audio/x-m4a")
            "video_subtitle_attachment" -> emptyArray<String>()
            else -> null
        }
        require(input == "pdf" || input == "image" || operation != null || imageOperation != null || video != null || attachmentTypes != null && !create) { "Unknown document tool." }
        require(videoOutput == null || videoOutput.operation == video)
        require(imageOutput == null || imageOutput.operation == imageOperation) { "Invalid output settings for this tool." }
        val merge = input == "pdf"
        val action = if (create) Intent.ACTION_CREATE_DOCUMENT else Intent.ACTION_OPEN_DOCUMENT
        return Intent(action).apply {
            addCategory(Intent.CATEGORY_OPENABLE)
            putExtra(Intent.EXTRA_LOCAL_ONLY, true)
            addFlags(Intent.FLAG_GRANT_PERSISTABLE_URI_PERMISSION or Intent.FLAG_GRANT_READ_URI_PERMISSION)
            type = when {
                attachmentTypes != null -> attachmentTypes.singleOrNull() ?: "*/*"
                !create && video == VideoOperation.SLIDESHOW -> "image/*"
                video != null -> if (create) videoOutput?.outputMime ?: video.mime else if (video in mp4Only) "video/mp4" else "video/*"
                create && operation != null -> operation.mime
                create && imageOperation != null -> imageOutput?.outputMime() ?: imageOperation.mime
                merge || operation != null -> "application/pdf"
                create -> "image/jpeg"
                else -> "image/*"
            }
            if (create) {
                addFlags(Intent.FLAG_GRANT_WRITE_URI_PERMISSION)
                val name = videoOutput?.outputName ?: video?.fileName ?: operation?.fileName ?: imageOutput?.outputName() ?: imageOperation?.fileName
                    ?: if (merge) "merged.pdf" else "compressed.jpg"
                putExtra(Intent.EXTRA_TITLE, name)
            } else {
                if (merge || (imageOperation?.maxInputs ?: 1) > 1 || (video?.maxSources ?: 1) > 1) putExtra(Intent.EXTRA_ALLOW_MULTIPLE, true)
                val types = when {
                    attachmentTypes != null -> attachmentTypes.takeIf { it.isNotEmpty() }
                    input == "image" -> arrayOf("image/jpeg", "image/png")
                    imageOperation == ImageOperation.EXIF_EDIT -> arrayOf("image/jpeg", "image/png", "image/webp")
                    imageOperation != null || video == VideoOperation.SLIDESHOW -> arrayOf("image/jpeg", "image/png", "image/webp", "image/gif", "image/bmp", "image/x-ms-bmp", "image/tiff", "image/heic", "image/heif")
                    video != null && video !in mp4Only -> arrayOf("video/mp4", "video/x-matroska")
                    else -> null
                }
                if (types != null) putExtra(Intent.EXTRA_MIME_TYPES, types)
            }
        }
    }

    private val mp4Only = setOf(VideoOperation.MUTE, VideoOperation.EXTRACT_AUDIO, VideoOperation.METADATA_VIEW, VideoOperation.METADATA_EDIT)

    override fun parseResult(resultCode: Int, intent: Intent?): DocumentSelection? {
        if (resultCode != Activity.RESULT_OK || intent == null) return null
        val uris = buildList<Uri> {
            intent.clipData?.let { items ->
                repeat(items.itemCount) { items.getItemAt(it).uri?.let(::add) }
            }
            intent.data?.let(::add)
        }.distinct()
        return if (uris.isEmpty()) null else DocumentSelection(uris, intent.flags)
    }
}
