package dev.toolbox.core.processing

import java.io.File

enum class VideoOperation(val kind: String, val title: String, val mime: String, val fileName: String) {
    MUTE("video_mute", "Mute video", "video/mp4", "muted.mp4"),
    EXTRACT_AUDIO("video_extract_audio", "Extract video audio", "audio/mp4", "audio.m4a"),
    TRIM("video_trim", "Trim video", "video/mp4", "trimmed.mp4"),
    SPLIT("video_split", "Split video", "application/zip", "clips.zip"),
    MERGE("video_merge", "Merge videos", "video/mp4", "merged.mp4"),
    CROP("video_crop", "Crop video", "video/mp4", "cropped.mp4"),
    ROTATE_FLIP("video_rotate_flip", "Rotate or flip video", "video/mp4", "transformed.mp4"),
    COMPRESS("video_compress", "Compress video", "video/mp4", "compressed.mp4"),
    CONVERT("video_convert", "Convert video format", "video/mp4", "converted.mp4"),
    RESOLUTION("video_resolution", "Change video resolution", "video/mp4", "resized.mp4"),
    UPSCALE("video_upscale", "Upscale video", "video/mp4", "upscaled.mp4"),
    BITRATE("video_bitrate", "Change video bitrate", "video/mp4", "bitrate.mp4"),
    FRAME_RATE("video_frame_rate", "Change frame rate", "video/mp4", "rate.mp4"),
    GIF("video_gif", "Make a GIF", "image/gif", "animation.gif"),
    AUDIO_TRACK("video_audio_track", "Add or replace audio", "video/mp4", "soundtrack.mp4"),
    SPEED("video_speed", "Change playback speed", "video/mp4", "speed.mp4"),
    FRAMES("video_frames", "Extract video frames", "application/zip", "frames.zip"),
    WATERMARK("video_watermark", "Watermark video", "video/mp4", "watermarked.mp4"),
    BATCH("video_batch", "Batch convert videos", "application/zip", "converted-videos.zip"),
    MONTAGE("video_montage", "Create a montage", "video/mp4", "montage.mp4"),
    STORYBOARD("video_storyboard", "Create a storyboard", "image/png", "storyboard.png"),
    SLIDESHOW("video_slideshow", "Create a slideshow", "video/mp4", "slideshow.mp4"),
    BURN("video_burn", "Burn in subtitles", "video/mp4", "captioned.mp4"),
    METADATA_VIEW("video_metadata_view", "View video metadata", "text/plain", "video-properties.txt"),
    METADATA_EDIT("video_metadata_edit", "Edit video metadata", "video/mp4", "tagged.mp4");

    val hasAttachment get() = this in setOf(AUDIO_TRACK, WATERMARK, BURN)
    val minSources get() = if (this in setOf(MERGE, MONTAGE, SLIDESHOW)) 2 else 1
    val maxSources get() = when (this) {
        SLIDESHOW -> 16
        MERGE, MONTAGE, BATCH -> 8
        else -> 1
    }
    val requiresNativeMedia get() = this !in setOf(METADATA_VIEW, METADATA_EDIT, STORYBOARD)

    companion object {
        fun fromKind(kind: String): VideoOperation? = entries.firstOrNull { it.kind == kind }
    }
}

data class VideoOptions(
    val operation: VideoOperation,
    val startMs: Long = 0, val endMs: Long = 1000, val splitMs: Long = 1000,
    val width: Int = if (operation == VideoOperation.SLIDESHOW) 1280 else 320,
    val height: Int = if (operation == VideoOperation.SLIDESHOW) 720 else 240,
    val x: Int = 0, val y: Int = 0,
    val bitrateKbps: Int = 1200, val fps: Int = 12, val speed: Double = 1.0,
    val mode: String = when (operation) {
        VideoOperation.ROTATE_FLIP -> "clockwise"
        VideoOperation.AUDIO_TRACK -> "replace"
        VideoOperation.CONVERT, VideoOperation.BATCH -> "mp4"
        else -> ""
    },
    val text: String = "",
    val frameCount: Int = 6, val columns: Int = 3, val slideSeconds: Int = 2,
) {
    val outputName get() = if (operation == VideoOperation.CONVERT && mode == "mkv") "converted.mkv" else operation.fileName
    val outputMime get() = if (operation == VideoOperation.CONVERT && mode == "mkv") "video/x-matroska" else operation.mime

    fun validate() {
        require(text.length <= 2048 && (operation == VideoOperation.METADATA_EDIT || text.isEmpty())) { "Metadata input exceeds its limit." }
        require(mode.length <= 20 && speed.isFinite()) { "Invalid video settings." }
        when (operation) {
            VideoOperation.TRIM -> require(startMs >= 0 && endMs > startMs && endMs <= 1_800_000) { "Enter a valid start and end in milliseconds (up to 30 minutes)." }
            VideoOperation.SPLIT -> require(splitMs in 1..1_800_000) { "Enter a positive clip length in milliseconds." }
            VideoOperation.MONTAGE -> require(endMs in 1..1_800_000) { "Choose a positive excerpt length." }
            VideoOperation.STORYBOARD -> require(frameCount in 2..12 && columns in 1..minOf(4, frameCount)) {
                "Choose 2–12 frames and 1–4 columns, with at least one frame per column."
            }
            VideoOperation.SLIDESHOW -> {
                require(width in 32..1920 && height in 32..1920 && width % 2 == 0 && height % 2 == 0 &&
                    width.toLong() * height <= 2_100_000) { "Choose even slide dimensions from 32–1,920 px, within 2.1 MP." }
                require(slideSeconds in 1..10) { "Show each slide for 1–10 seconds." }
            }
            VideoOperation.CROP, VideoOperation.RESOLUTION -> require(width in 2..2048 && height in 2..2048 &&
                width % 2 == 0 && height % 2 == 0 && width.toLong() * height <= 2_100_000 &&
                (operation != VideoOperation.CROP || x >= 0 && y >= 0)) { "Enter even dimensions from 2–2,048 within 2.1 MP and nonnegative crop offsets." }
            VideoOperation.COMPRESS, VideoOperation.BITRATE -> require(bitrateKbps in 64..20_000) { "Choose a bitrate from 64 to 20,000 kb/s." }
            VideoOperation.FRAME_RATE -> require(fps in 1..60) { "Choose 1–60 frames per second." }
            VideoOperation.GIF, VideoOperation.FRAMES -> require(width in 2..2048 && fps in 1..30) { "Choose a width from 2–2,048 and 1–30 frames per second." }
            VideoOperation.ROTATE_FLIP -> require(mode in listOf("clockwise","counterclockwise","180","horizontal","vertical")) { "Choose a rotation or mirror direction." }
            VideoOperation.AUDIO_TRACK -> require(mode in listOf("replace","mix")) { "Choose replace or mix." }
            VideoOperation.CONVERT, VideoOperation.BATCH -> require(mode in listOf("mp4","mkv")) { "Choose MP4 or Matroska." }
            VideoOperation.SPEED -> require(speed in 0.25..4.0) { "Choose a speed between 0.25× and 4×." }
            VideoOperation.WATERMARK -> require(x >= 0 && y >= 0) { "Choose nonnegative watermark offsets." }
            VideoOperation.METADATA_EDIT -> parseVideoTags(text)
            else -> Unit
        }
    }
}

fun parseVideoTags(value: String): Map<String, String> {
    val tags = linkedMapOf<String, String>()
    require(value.length <= 2048) { "Metadata is limited to 2,048 characters." }
    value.lineSequence().filter { it.isNotBlank() }.forEach { line ->
        val key = line.substringBefore('=').trim().lowercase(java.util.Locale.ROOT)
        require('=' in line && key in setOf("title","artist","album","comment") && key !in tags) {
            "Enter one title, artist, album or comment assignment per line."
        }
        val content = line.substringAfter('=')
        require(content.length <= 512 && content.none(Char::isISOControl)) { "Each value may contain up to 512 printable characters." }
        tags[key] = content
    }
    require(tags.isNotEmpty()) { "Enter at least one tag, for example title=My video." }
    return tags
}

fun interface VideoProcessor {
    suspend fun process(
        operation: VideoOperation,
        input: File,
        output: File,
        progress: suspend (Int) -> Unit,
    )
    suspend fun processInputs(options: VideoOptions, inputs: List<File>, output: File, progress: suspend (Int) -> Unit) {
        process(options.operation, inputs.single(), output, progress)
    }
}
