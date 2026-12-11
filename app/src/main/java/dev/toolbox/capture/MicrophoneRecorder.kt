package dev.toolbox.capture

import android.annotation.SuppressLint
import android.content.Context
import android.media.MediaRecorder
import android.os.Build
import java.io.File

internal interface CaptureEncoder {
    fun close(finalize: Boolean)
}

internal class MicrophoneRecorder(
    context: Context,
    private val finished: () -> Unit,
    private val failed: () -> Unit,
) : CaptureEncoder {
    @Suppress("DEPRECATION")
    private val recorder = if (Build.VERSION.SDK_INT >= 31) MediaRecorder(context) else MediaRecorder()
    private var running = false

    @SuppressLint("MissingPermission") // RecordingService.start checks the runtime grant before launching.
    fun start(file: File) {
        recorder.apply {
            setAudioSource(MediaRecorder.AudioSource.MIC)
            setOutputFormat(MediaRecorder.OutputFormat.MPEG_4)
            setAudioEncoder(MediaRecorder.AudioEncoder.AAC)
            setAudioChannels(1)
            setAudioSamplingRate(44_100)
            setAudioEncodingBitRate(96_000)
            setMaxDuration(MAX_CAPTURE_MS)
            setMaxFileSize(MAX_CAPTURE_BYTES)
            setOutputFile(file.absolutePath)
            setOnInfoListener { _, what, _ ->
                if (running && (what == MediaRecorder.MEDIA_RECORDER_INFO_MAX_DURATION_REACHED ||
                        what == MediaRecorder.MEDIA_RECORDER_INFO_MAX_FILESIZE_REACHED)) finished()
            }
            setOnErrorListener { _, _, _ -> if (running) failed() }
            prepare()
            start()
        }
        running = true
    }

    override fun close(finalize: Boolean) {
        val wasRunning = running
        running = false
        try {
            if (wasRunning && finalize) recorder.stop()
        } finally {
            recorder.release()
        }
    }
}
