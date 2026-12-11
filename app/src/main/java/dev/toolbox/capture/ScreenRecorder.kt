package dev.toolbox.capture

import android.app.Activity
import android.content.Context
import android.content.Intent
import android.graphics.Point
import android.hardware.display.DisplayManager
import android.hardware.display.VirtualDisplay
import android.media.MediaRecorder
import android.media.projection.MediaProjection
import android.media.projection.MediaProjectionManager
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.view.Display
import java.io.File
import kotlin.math.floor

internal class ScreenRecorder(
    private val context: Context,
    private val finished: () -> Unit,
    private val failed: () -> Unit,
) : CaptureEncoder {
    private var recorder: MediaRecorder? = null
    private var projection: MediaProjection? = null
    private var display: VirtualDisplay? = null
    private var running = false
    private val callback = object : MediaProjection.Callback() {
        override fun onStop() { if (running) finished() }
    }

    @Suppress("DEPRECATION")
    fun start(consent: Intent, file: File) {
        val manager = requireNotNull(context.getSystemService(MediaProjectionManager::class.java))
        val session = requireNotNull(manager.getMediaProjection(Activity.RESULT_OK, consent)) { "Screen capture consent has expired." }
        projection = session
        session.registerCallback(callback, Handler(Looper.getMainLooper()))
        val metrics = Point()
        val screen = context.getSystemService(DisplayManager::class.java)?.getDisplay(Display.DEFAULT_DISPLAY)
        requireNotNull(screen) { "This device has no active display." }.getRealSize(metrics)
        val (width, height) = recordingSize(metrics.x, metrics.y)
        val encoder = if (Build.VERSION.SDK_INT >= 31) MediaRecorder(context) else MediaRecorder()
        recorder = encoder
        encoder.setVideoSource(MediaRecorder.VideoSource.SURFACE)
        encoder.setOutputFormat(MediaRecorder.OutputFormat.MPEG_4)
        encoder.setVideoEncoder(MediaRecorder.VideoEncoder.H264)
        encoder.setVideoSize(width, height)
        encoder.setVideoFrameRate(30)
        encoder.setVideoEncodingBitRate(4_000_000)
        encoder.setMaxDuration(MAX_CAPTURE_MS)
        encoder.setMaxFileSize(MAX_CAPTURE_BYTES)
        encoder.setOutputFile(file.absolutePath)
        encoder.setOnInfoListener { _, what, _ ->
            if (running && (what == MediaRecorder.MEDIA_RECORDER_INFO_MAX_DURATION_REACHED ||
                    what == MediaRecorder.MEDIA_RECORDER_INFO_MAX_FILESIZE_REACHED)) finished()
        }
        encoder.setOnErrorListener { _, _, _ -> if (running) failed() }
        encoder.prepare()
        val surface = encoder.surface
        try {
            display = requireNotNull(session.createVirtualDisplay(
                "Toolbox screen recording", width, height, context.resources.displayMetrics.densityDpi,
                DisplayManager.VIRTUAL_DISPLAY_FLAG_AUTO_MIRROR, surface, null, null,
            )) { "The display cannot be recorded." }
        } finally { surface.release() }
        encoder.start()
        running = true
    }

    override fun close(finalize: Boolean) {
        val wasRunning = running
        running = false
        try {
            if (wasRunning && finalize) recorder?.stop()
        } finally {
            runCatching { display?.release() }
            runCatching { recorder?.release() }
            runCatching { projection?.unregisterCallback(callback) }
            runCatching { projection?.stop() }
            display = null
            recorder = null
            projection = null
        }
    }
}

internal fun recordingSize(width: Int, height: Int): Pair<Int, Int> {
    require(width > 0 && height > 0)
    val scale = minOf(1.0, 1280.0 / maxOf(width, height), 720.0 / minOf(width, height))
    fun even16(n: Int) = (floor(n * scale / 16).toInt() * 16).coerceAtLeast(16)
    return even16(width) to even16(height)
}
