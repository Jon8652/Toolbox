package dev.toolbox.feature.devtools

import dev.toolbox.core.processing.APK_MAX_BYTES
import dev.toolbox.core.processing.ApkSource
import java.io.File
import java.io.IOException
import java.io.OutputStream
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import java.util.zip.Deflater
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive

internal data class InstalledApks(val source: ApkSource, val files: List<File>)

private const val CHANGED = "The installation changed or became unavailable. Select the app again."

/** Work in the job's private directory until all components and the installation identity have been checked. */
internal suspend fun exportInstalledApk(
    selected: ApkSource,
    output: File,
    resolve: () -> InstalledApks?,
    onProgress: suspend (Int) -> Unit,
) {
    fun current(): InstalledApks {
        val installed = requireNotNull(resolve()) { CHANGED }
        // A translated app label is presentation data and can change independently of the installed binary.
        require(installed.source.copy(label = selected.label) == selected &&
            installed.files.size == 1 + selected.splitNames.size) { CHANGED }
        return installed
    }

    val installation = current()
    var total = 0L
    val sizes = installation.files.map { file ->
        require(file.isFile && file.canRead()) { "Android did not make every APK file readable." }
        val size = file.length()
        require(size > 0) { "An installed APK file is empty or unavailable." }
        require(size <= APK_MAX_BYTES - total) { "The installed APK files must total less than 4 GiB." }
        total += size
        size
    }
    currentCoroutineContext().ensureActive()
    onProgress(0)
    val working = File.createTempFile("apk-export-", ".partial", output.absoluteFile.parentFile)
    try {
        val buffer = ByteArray(64 * 1024)
        var copied = 0L
        var lastPercent = 0
        suspend fun writePart(index: Int, destination: OutputStream) {
            var partBytes = 0L
            installation.files[index].inputStream().use { input ->
                while (true) {
                    currentCoroutineContext().ensureActive()
                    val read = input.read(buffer)
                    if (read < 0) break
                    partBytes += read
                    if (partBytes > sizes[index]) throw IOException(CHANGED)
                    destination.write(buffer, 0, read)
                    copied += read
                    val percent = (copied * 99 / total).toInt()
                    if (percent > lastPercent) {
                        onProgress(percent)
                        lastPercent = percent
                    }
                }
            }
            if (partBytes != sizes[index]) throw IOException(CHANGED)
        }
        working.outputStream().buffered().use { stream ->
            if (selected.isSplit) {
                ZipOutputStream(stream).use { zip ->
                    zip.setLevel(Deflater.NO_COMPRESSION)
                    installation.files.indices.forEach { index ->
                        // Fixed names keep ZIP paths portable. Each signed APK retains its manifest split name.
                        zip.putNextEntry(ZipEntry(if (index == 0) "base.apk" else "split-$index.apk"))
                        writePart(index, zip)
                        zip.closeEntry()
                    }
                }
            } else {
                writePart(0, stream)
            }
        }
        require(current().files == installation.files) { CHANGED }
        onProgress(100)
        currentCoroutineContext().ensureActive()
        Files.move(working.toPath(), output.toPath(), StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING)
    } finally {
        Files.deleteIfExists(working.toPath())
    }
}
