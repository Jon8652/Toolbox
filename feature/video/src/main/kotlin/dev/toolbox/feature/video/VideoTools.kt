package dev.toolbox.feature.video

import dev.toolbox.core.media.nativeMediaUnavailableReason
import dev.toolbox.core.catalog.ToolEntry
import dev.toolbox.core.catalog.ToolGroup
import dev.toolbox.core.catalog.ToolStatus
import dev.toolbox.core.processing.VideoOperation

fun videoUnavailableReason(): String? = nativeMediaUnavailableReason()

private fun entry(operation: VideoOperation, description: String): ToolEntry {
    val reason = videoUnavailableReason()
    return ToolEntry(operation.title, if (reason == null) ToolStatus.AVAILABLE else ToolStatus.UNSUPPORTED,
        reason ?: description, operation.kind.takeIf { reason == null })
}

val VideoOperation.description: String get() = when (this) {
    VideoOperation.MUTE -> "Keep the original H.264, HEVC or MPEG-4 Part 2 picture and timing. Remove audio and extra tracks."
    VideoOperation.EXTRACT_AUDIO -> "Copy the original AAC audio from an MP4 to an M4A file."
    VideoOperation.TRIM -> "Export the interval between two times in milliseconds."
    VideoOperation.SPLIT -> "Divide a video into sequential clips and save them in a ZIP."
    VideoOperation.MERGE -> "Join clips in your chosen order. Later clips fit the first clip’s display size."
    VideoOperation.CROP -> "Keep a rectangle in displayed video coordinates."
    VideoOperation.ROTATE_FLIP -> "Rotate or mirror the displayed picture."
    VideoOperation.COMPRESS -> "Choose a video bitrate. Large phone videos fit within 1920 × 1080 in their display orientation. The first AAC soundtrack is kept."
    VideoOperation.CONVERT -> "Export MPEG-4 Part 2 video in an MP4 or Matroska container."
    VideoOperation.RESOLUTION -> "Set the output width and height in pixels."
    VideoOperation.UPSCALE -> "Double the displayed width and height using Lanczos resampling. Re-encoding long videos can take several minutes."
    VideoOperation.BITRATE -> "Set the encoder’s target video bitrate in kilobits per second."
    VideoOperation.FRAME_RATE -> "Write a constant frame rate, dropping or duplicating frames."
    VideoOperation.GIF -> "Make a silent animation with a chosen width and frame rate."
    VideoOperation.AUDIO_TRACK -> "Replace or mix the original soundtrack with local AAC audio."
    VideoOperation.SPEED -> "Change playback speed for the picture and soundtrack together."
    VideoOperation.FRAMES -> "Export sampled frames as numbered PNG files in a ZIP."
    VideoOperation.WATERMARK -> "Place a transparent PNG over the video at a chosen position."
    VideoOperation.BATCH -> "Convert selected videos with common settings and save numbered files in a ZIP."
    VideoOperation.MONTAGE -> "Join the opening excerpt of each selected video in order."
    VideoOperation.STORYBOARD -> "Sample evenly spaced frames across a video and save a timestamped grid."
    VideoOperation.SLIDESHOW -> "Arrange photos in order, choose a duration for each slide and export a silent MP4."
    VideoOperation.BURN -> "Render a local SRT or WebVTT file as visible captions in the video."
    VideoOperation.METADATA_VIEW -> "Export an MP4’s track properties and text tags."
    VideoOperation.METADATA_EDIT -> "Set or clear the title, artist, album and comment tags in a new MP4."
}

val videoTools = ToolGroup(
    id = "video",
    title = "Video",
    tools = VideoOperation.entries.map { op ->
        if (!op.requiresNativeMedia)
            ToolEntry(op.title, ToolStatus.AVAILABLE, op.description, op.kind)
        else entry(op, op.description)
    } + listOf(
        ToolEntry("Create or edit subtitles", ToolStatus.AVAILABLE, "Write plain-text cues and save SRT or WebVTT.", "video_subtitles"),
        ToolEntry("Record camera video", ToolStatus.AVAILABLE, "Record with the system camera and save a local copy.", "video_camera_record"),
        ToolEntry("Record the screen", ToolStatus.AVAILABLE, "Choose a screen or app and record it to a local MP4.", "video_screen_record"),
    ),
)
