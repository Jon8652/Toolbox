package dev.toolbox.capture

import dev.toolbox.core.processing.ProcessingLimits
import android.content.ClipData
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.pm.ActivityInfo
import android.content.pm.ApplicationInfo
import android.content.pm.PackageManager
import android.media.MediaExtractor
import android.media.MediaFormat
import android.net.Uri
import android.provider.MediaStore
import androidx.core.content.FileProvider
import dev.toolbox.core.jobs.JobSession
import java.io.File
import java.io.RandomAccessFile
import java.util.UUID

class CaptureFileProvider : FileProvider()

internal const val CAMERA_CAPTURE = "video_camera_record"
internal const val SCREEN_CAPTURE = "video_screen_record"
internal const val AUDIO_CAPTURE = "audio_record"
internal const val MAX_CAPTURE_BYTES = ProcessingLimits.CLASSIC_CONTAINER_BYTES
internal const val MAX_CAPTURE_MS = 5 * 60 * 1000
internal const val CAMERA_FLAGS = Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION

internal fun captureFile(context: Context, id: String, kind: String = CAMERA_CAPTURE): File {
    require(UUID.fromString(id).toString() == id) { "Invalid recording identifier." }
    if (kind == AUDIO_CAPTURE) {
        // Process recovery removes this session directory after a kill or permission revocation.
        // It also lives outside the system camera's FileProvider root.
        val directory = File(File(context.cacheDir, JobSession.DIRECTORY), JobSession.id)
        check(directory.isDirectory || directory.mkdirs()) { "Could not prepare private recording storage." }
        return File(directory, "$id.m4a")
    }
    val directory = File(context.cacheDir, "toolbox-captures")
    check(directory.isDirectory || directory.mkdirs()) { "Could not prepare private recording storage." }
    return File(directory, "$id.mp4")
}

internal fun newCapture(context: Context): String {
    val id = UUID.randomUUID().toString()
    val file = captureFile(context, id)
    val yesterday = System.currentTimeMillis() - 86_400_000
    file.parentFile?.listFiles()?.filter { it.isFile && it.name.endsWith(".mp4") && it.lastModified() < yesterday }?.forEach { it.delete() }
    check(file.createNewFile()) { "Could not prepare a recording file." }
    return id
}

internal fun cameraComponent(context: Context): ComponentName? {
    val intent = Intent(MediaStore.ACTION_VIDEO_CAPTURE)
    val pm = context.packageManager
    val candidates = pm.queryIntentActivities(intent, PackageManager.MATCH_DEFAULT_ONLY).map { it.activityInfo }
    val preferred = pm.resolveActivity(intent, PackageManager.MATCH_DEFAULT_ONLY)?.activityInfo
    return selectSystemCamera(candidates, preferred)
}

internal fun selectSystemCamera(candidates: List<ActivityInfo>, preferred: ActivityInfo?): ComponentName? {
    val systemApps = candidates.filter {
        it.exported && it.applicationInfo.flags and (ApplicationInfo.FLAG_SYSTEM or ApplicationInfo.FLAG_UPDATED_SYSTEM_APP) != 0
    }
    val handler = systemApps.firstOrNull { preferred != null && it.name == preferred.name && it.packageName == preferred.packageName }
        ?: systemApps.firstOrNull()
    return handler?.let { ComponentName(it.packageName, it.name) }
}

internal fun cameraUri(context: Context, id: String): Uri =
    FileProvider.getUriForFile(context, "${context.packageName}.camera-capture", captureFile(context, id))

internal fun cameraRequest(context: Context, id: String): Intent {
    val target = requireNotNull(cameraComponent(context)) { "This device has no system video camera app." }
    val uri = cameraUri(context, id)
    return Intent(MediaStore.ACTION_VIDEO_CAPTURE).apply {
        component = target
        putExtra(MediaStore.EXTRA_OUTPUT, uri)
        putExtra(MediaStore.EXTRA_VIDEO_QUALITY, 1)
        putExtra(MediaStore.EXTRA_DURATION_LIMIT, MAX_CAPTURE_MS / 1000)
        putExtra(MediaStore.EXTRA_SIZE_LIMIT, MAX_CAPTURE_BYTES)
        addFlags(CAMERA_FLAGS)
        clipData = ClipData.newRawUri("Recording", uri)
    }
}

/** Inspect the returned private file. A camera can ignore its requested output format or limits. */
internal fun validateRecording(file: File, kind: String = CAMERA_CAPTURE) {
    require(file.isFile && file.length() in 16..MAX_CAPTURE_BYTES) { "The recording is empty or reaches 4 GiB." }
    RandomAccessFile(file, "r").use { source ->
        source.seek(4)
        val bytes = ByteArray(4)
        source.readFully(bytes)
        require(bytes.decodeToString() == "ftyp") { "The recording is not an MP4 container." }
        source.readFully(bytes)
        val brand = bytes.decodeToString()
        require(brand in setOf("isom","iso2","iso3","iso4","iso5","iso6","iso7","iso8","iso9","mp41","mp42","avc1","M4V ") ||
            kind == AUDIO_CAPTURE && brand == "M4A ") {
            "The recording uses an unsupported MP4 container."
        }
    }
    val extractor = MediaExtractor()
    try {
        extractor.setDataSource(file.path)
        val track = if (kind == AUDIO_CAPTURE) {
            require(extractor.trackCount == 1 && extractor.getTrackFormat(0).getString(MediaFormat.KEY_MIME) == MediaFormat.MIMETYPE_AUDIO_AAC) {
                "The recorder did not produce an AAC audio track."
            }
            0
        } else {
            requireNotNull((0 until extractor.trackCount).firstOrNull {
                extractor.getTrackFormat(it).getString(MediaFormat.KEY_MIME)?.startsWith("video/") == true
            }) { "The recording has no video track." }
        }
        val format = extractor.getTrackFormat(track)
        require(format.containsKey(MediaFormat.KEY_DURATION) &&
            format.getLong(MediaFormat.KEY_DURATION) in 1..(MAX_CAPTURE_MS + 1000L) * 1000) { "The recording exceeds five minutes or has no duration." }
        extractor.selectTrack(track)
        require(extractor.sampleTime >= 0) { "The recording contains no media samples." }
    } finally { extractor.release() }
}
