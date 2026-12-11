package dev.toolbox.feature.devtools

import dev.toolbox.core.processing.APK_MAX_BYTES
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import java.io.File
import java.util.zip.ZipFile

internal data class ApkInventory(val dexFiles: Int, val nativeLibraries: Int, val architectures: Set<String>)

private val dexName = Regex("""classes(?:[2-9]|[1-9][0-9]+)?\.dex""")
private val nativeName = Regex("""lib/([A-Za-z0-9_-]{1,40})/[^/]+\.so""")

/** Inspect the central directory without decompressing payloads or writing archive entries to disk. */
internal suspend fun apkInventory(input: File): ApkInventory = ZipFile(input).use { zip ->
    require(zip.size() <= 60_000) { "This APK exceeds the 60,000-entry analysis limit." }
    val manifest = zip.getEntry("AndroidManifest.xml")
    require(manifest != null && manifest.size in 1..4L * 1024 * 1024) {
        "Choose an APK containing an Android manifest of up to 4 MiB."
    }
    require((zip.getEntry("resources.arsc")?.size ?: 0) <= 64L * 1024 * 1024) {
        "The APK resource table exceeds 64 MiB."
    }
    val context = currentCoroutineContext()
    val architectures = sortedSetOf<String>()
    var dex = 0
    var libraries = 0
    var expandedBytes = 0L
    for (entry in zip.entries()) {
        context.ensureActive()
        require(entry.size in 0..(APK_MAX_BYTES - expandedBytes)) {
            "The expanded APK contents must total less than 4 GiB."
        }
        expandedBytes += entry.size
        if (entry.isDirectory) continue
        if (dexName.matches(entry.name)) dex++
        val library = nativeName.matchEntire(entry.name)
        if (library != null) {
            architectures += library.groupValues[1]
            libraries++
        }
    }
    ApkInventory(dex, libraries, architectures)
}
