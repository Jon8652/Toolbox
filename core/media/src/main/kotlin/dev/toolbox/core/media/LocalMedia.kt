package dev.toolbox.core.media

import android.os.Build
import android.os.Process
import com.arthenica.ffmpegkit.FFmpegKit
import com.arthenica.ffmpegkit.FFmpegKitConfig
import com.arthenica.ffmpegkit.FFmpegSession
import com.arthenica.ffmpegkit.LogRedirectionStrategy
import com.arthenica.ffmpegkit.ReturnCode
import java.io.IOException
import java.util.concurrent.atomic.AtomicLong
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import kotlin.math.roundToInt

fun nativeMediaUnavailableReason(): String? =
    if (Process.is64Bit() && Build.SUPPORTED_64_BIT_ABIS.any { it == "arm64-v8a" || it == "x86_64" }) null
    else "This FFmpeg build supports 64-bit ARM and x86 devices."

/** Callers generate fixed operations with local, format-specific inputs and monitor private output size. */
suspend fun runLocalMediaCommand(
    arguments: List<String>,
    durationMs: Long,
    checkSize: () -> Unit = {},
    progress: suspend (Int) -> Unit,
) {
    currentCoroutineContext().ensureActive()
    progress(0)
    val prefix = listOf("-nostdin", "-hide_banner", "-loglevel", "error", "-nostats", "-xerror", "-y",
        "-max_alloc", "67108864", "-filter_threads", "1", "-filter_complex_threads", "1")
    val timestamp = AtomicLong()
    val result = CompletableDeferred<Boolean>()
    val session = try {
        FFmpegSession.create((prefix + arguments).toTypedArray(),
            { result.complete(ReturnCode.isSuccess(it.returnCode)) }, null,
            { timestamp.set(it.time.toLong()) }, LogRedirectionStrategy.NEVER_PRINT_LOGS)
            .also(FFmpegKitConfig::asyncFFmpegExecute)
    } catch (error: LinkageError) {
        throw IOException("FFmpeg could not load on this device.", error)
    }
    try {
        var last = 0
        while (!result.isCompleted) {
            currentCoroutineContext().ensureActive()
            checkSize()
            val percent = (timestamp.get().toDouble() * 100 / durationMs.coerceAtLeast(1)).roundToInt().coerceIn(0, 99)
            if (percent > last) { progress(percent); last = percent }
            withTimeoutOrNull(150L) { result.await() }
        }
        checkSize()
        if (!result.await()) throw IOException("FFmpeg could not complete the media operation. Check the media and selected settings.")
        currentCoroutineContext().ensureActive()
        progress(100)
    } finally {
        if (!result.isCompleted) withContext(NonCancellable) {
            while (!result.isCompleted) {
                FFmpegKit.cancel(session.sessionId)
                withTimeoutOrNull(100L) { result.await() }
            }
        }
    }
}
