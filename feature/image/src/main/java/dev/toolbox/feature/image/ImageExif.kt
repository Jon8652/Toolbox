package dev.toolbox.feature.image

import androidx.exifinterface.media.ExifInterface
import dev.toolbox.core.processing.ImageOperation
import dev.toolbox.core.processing.ImageOptions
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import java.io.File
import java.time.LocalDateTime
import java.time.format.DateTimeFormatter
import java.time.format.ResolverStyle
import java.util.Locale

private val editableTags = listOf(
    ExifInterface.TAG_ARTIST, ExifInterface.TAG_COPYRIGHT, ExifInterface.TAG_IMAGE_DESCRIPTION,
    ExifInterface.TAG_MAKE, ExifInterface.TAG_MODEL, ExifInterface.TAG_DATETIME_ORIGINAL,
)
private val reportTags = editableTags + listOf(
    ExifInterface.TAG_ORIENTATION, ExifInterface.TAG_DATETIME, ExifInterface.TAG_SOFTWARE,
    ExifInterface.TAG_EXPOSURE_TIME, ExifInterface.TAG_F_NUMBER, ExifInterface.TAG_PHOTOGRAPHIC_SENSITIVITY,
    ExifInterface.TAG_FOCAL_LENGTH, ExifInterface.TAG_FLASH, ExifInterface.TAG_WHITE_BALANCE,
    ExifInterface.TAG_GPS_LATITUDE_REF, ExifInterface.TAG_GPS_LATITUDE, ExifInterface.TAG_GPS_LONGITUDE_REF,
    ExifInterface.TAG_GPS_LONGITUDE, ExifInterface.TAG_GPS_ALTITUDE, ExifInterface.TAG_GPS_DATESTAMP,
)
private val exifDate = DateTimeFormatter.ofPattern("uuuu:MM:dd HH:mm:ss", Locale.ROOT).withResolverStyle(ResolverStyle.STRICT)

internal suspend fun processExif(options: ImageOptions, input: File, output: File, progress: suspend (Int) -> Unit) {
    val format = stillFormat(input)
    progress(10)
    if (options.operation == ImageOperation.EXIF_VIEW) {
        if (format == "tiff" || format == "heic") decodeStill(input, true, 1).recycle()
        val exif = if (format in setOf("gif", "bmp")) null else ExifInterface(input)
        output.bufferedWriter(Charsets.UTF_8).use { writer ->
            writer.appendLine("Format\t${format.uppercase(Locale.ROOT)}")
            var found = false
            for ((index, tag) in reportTags.withIndex()) {
                currentCoroutineContext().ensureActive()
                exif?.getAttribute(tag)?.let { value ->
                    writer.appendLine("$tag\t${value.take(1024).replace(Regex("[\\p{Cntrl}]"), " ")}")
                    found = true
                }
                progress(20 + 75 * (index + 1) / reportTags.size)
            }
            if (!found) writer.appendLine("No supported EXIF fields found.")
        }
        return
    }
    require(format == options.format && format in setOf("jpeg", "png", "webp")) { "Select the source's JPEG, PNG or WebP format." }
    if (format == "webp") {
        // ExifInterface reconstructs the WebP container in a growing ByteArrayOutputStream.
        // Allow room for old/new backing arrays, metadata, output copying and concurrent UI work.
        val runtime = Runtime.getRuntime()
        val headroom = runtime.maxMemory() - (runtime.totalMemory() - runtime.freeMemory())
        val budget = (headroom - 8L * 1024 * 1024).coerceAtLeast(0) / 6
        require(input.length() <= budget) { "This WebP exceeds the memory available for EXIF editing on this device." }
    }
    val fields = mutableMapOf<String, String?>()
    for (line in options.value.lineSequence().filter { it.isNotBlank() }) {
        val tag = line.substringBefore('=').trim()
        val raw = line.substringAfter('=', "")
        require('=' in line && tag in editableTags && tag !in fields) { "Enter one supported Tag=value assignment per field." }
        require(raw.length <= 1024 && raw.all { it.code in 32..126 }) { "EXIF text fields accept up to 1,024 printable ASCII characters." }
        if (tag == ExifInterface.TAG_DATETIME_ORIGINAL && raw.isNotEmpty()) {
            require(runCatching { LocalDateTime.parse(raw, exifDate) }.isSuccess) { "Enter DateTimeOriginal as YYYY:MM:DD HH:MM:SS." }
        }
        fields[tag] = raw.ifEmpty { null }
    }
    require(fields.isNotEmpty()) { "Enter one or more EXIF fields." }
    val job = currentCoroutineContext()
    input.inputStream().use { source ->
        output.outputStream().buffered().use { target ->
            val buffer = ByteArray(64 * 1024)
            var copied = 0L
            while (true) {
                job.ensureActive()
                val n = source.read(buffer)
                if (n < 0) break
                target.write(buffer, 0, n)
                copied += n
                progress(10 + (70 * copied / input.length()).toInt())
            }
        }
    }
    ExifInterface(output).apply {
        fields.forEach { (tag, value) -> setAttribute(tag, value) }
        job.ensureActive()
        saveAttributes()
    }
    // The EXIF framework can decline an unsupported field without throwing. Verify the values before publishing.
    val saved = ExifInterface(output)
    require(fields.all { (tag, value) -> saved.getAttribute(tag) == value }) { "The EXIF library could not preserve the requested tag values." }
}
