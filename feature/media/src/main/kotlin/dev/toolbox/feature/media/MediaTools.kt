package dev.toolbox.feature.media

import dev.toolbox.core.catalog.ToolEntry
import dev.toolbox.core.catalog.ToolGroup
import dev.toolbox.core.catalog.ToolStatus
import dev.toolbox.core.processing.ConvertOperation
import dev.toolbox.core.processing.ImageOperation
import dev.toolbox.core.processing.TextOperation
import dev.toolbox.core.processing.VideoOperation

const val MEDIA_BATCH_WATERMARK = "media_batch_watermark"
const val MEDIA_ANNOTATE_SCAN = "media_annotate_scan"

fun mediaTools(image: ToolGroup, video: ToolGroup, audio: ToolGroup): ToolGroup {
    // A native tool may have no route on this device. Reuse its status and explanation.
    fun ToolGroup.entry(title: String) = tools.single { it.title == title }
    return ToolGroup("media", "Advanced Media & Creation", listOf(
        image.entry(ImageOperation.SCAN.title),
        image.entry(ImageOperation.COLLAGE.title),
        video.entry(VideoOperation.MONTAGE.title),
        video.entry(TextOperation.SUBTITLES.title),
        video.entry(VideoOperation.BURN.title),
        audio.entry(ConvertOperation.AUDIO_TAGS.title),
        video.entry(VideoOperation.METADATA_EDIT.title),
        video.entry("Record the screen"),
        video.entry(VideoOperation.GIF.title),
        audio.entry(ConvertOperation.AUDIO_RINGTONE.title),
        ToolEntry("Batch watermark images", ToolStatus.AVAILABLE,
            "Apply a text watermark to a set of images and save the results together in a ZIP.", MEDIA_BATCH_WATERMARK),
        image.entry(ImageOperation.CONTACT_SHEET.title),
        video.entry(VideoOperation.STORYBOARD.title),
        video.entry(VideoOperation.SLIDESHOW.title),
        ToolEntry(ConvertOperation.PDF_PORTFOLIO.title, ToolStatus.AVAILABLE,
            "Embed the original files in a PDF with a readable index.", ConvertOperation.PDF_PORTFOLIO.kind),
        ToolEntry("Annotate scanned documents", ToolStatus.AVAILABLE,
            "Mark up a scanned PDF or prepare pages from photos.", MEDIA_ANNOTATE_SCAN),
    ))
}
