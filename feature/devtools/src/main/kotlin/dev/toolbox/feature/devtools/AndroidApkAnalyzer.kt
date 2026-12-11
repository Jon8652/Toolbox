package dev.toolbox.feature.devtools

import android.content.Context
import android.content.pm.ApplicationInfo
import android.content.pm.PackageInfo
import android.content.pm.PackageManager
import android.content.res.Resources
import android.os.Build
import dev.toolbox.core.processing.APK_MAX_BYTES
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import java.io.File
import java.io.IOException
import java.security.MessageDigest
import java.util.zip.ZipException

class AndroidApkAnalyzer(context: Context) {
    private val packages = context.applicationContext.packageManager

    @Suppress("DEPRECATION")
    suspend fun analyze(input: File, output: File, onProgress: suspend (Int) -> Unit) = withContext(Dispatchers.IO) {
        val bytes = input.length()
        require(input.isFile && bytes in 1..APK_MAX_BYTES) { "Choose a nonempty APK smaller than 4 GiB." }
        require(input.canonicalFile != output.canonicalFile) { "Choose a separate destination for the report." }
        currentCoroutineContext().ensureActive()
        onProgress(0)
        val inventory = try {
            apkInventory(input)
        } catch (e: ZipException) {
            throw IOException("This file is not a readable APK archive.", e)
        }

        val hash = MessageDigest.getInstance("SHA-256")
        val buffer = ByteArray(128 * 1024)
        var processed = 0L
        var previous = 0
        input.inputStream().use { stream ->
            while (true) {
                currentCoroutineContext().ensureActive()
                val read = stream.read(buffer)
                if (read < 0) break
                processed += read
                require(processed <= bytes) { "The APK changed during analysis." }
                hash.update(buffer, 0, read)
                val percent = (processed * 80 / bytes).toInt()
                if (percent > previous) {
                    onProgress(percent)
                    previous = percent
                }
            }
        }
        require(processed == bytes) { "The APK changed during analysis." }
        currentCoroutineContext().ensureActive()
        val signerFlag = if (Build.VERSION.SDK_INT >= 28) PackageManager.GET_SIGNING_CERTIFICATES else PackageManager.GET_SIGNATURES
        val fields = PackageManager.GET_PERMISSIONS
        // Android can reject the certificate query for an otherwise readable unsigned APK.
        val info = archiveInfo(input, fields or signerFlag) ?: archiveInfo(input, fields)
            ?: throw IOException("Android could not read this package. Choose a standalone or base APK.")
        val app = requireNotNull(info.applicationInfo) { "The APK has no readable application metadata." }
        app.sourceDir = input.absolutePath
        app.publicSourceDir = input.absolutePath
        val signers = if (Build.VERSION.SDK_INT >= 28) info.signingInfo?.apkContentsSigners else info.signatures
        val certificates = signers.orEmpty().map {
            MessageDigest.getInstance("SHA-256").digest(it.toByteArray()).toHexString()
        }.distinct().sorted()
        val versionCode = if (Build.VERSION.SDK_INT >= 28) info.longVersionCode else info.versionCode.toLong()
        val permissions = info.requestedPermissions.orEmpty().distinct().sorted()

        onProgress(95)
        currentCoroutineContext().ensureActive()
        val report = buildString {
            appendLine("APK analysis")
            appendLine()
            appendLine("App name: ${field(archiveLabel(app) ?: "Unspecified")}")
            appendLine("Package: ${field(info.packageName)}")
            appendLine("Version name: ${field(info.versionName ?: "Unspecified")}")
            appendLine("Version code: $versionCode")
            appendLine("Minimum Android API: ${app.minSdkVersion}")
            appendLine("Target Android API: ${app.targetSdkVersion}")
            appendLine("File size: $bytes bytes")
            appendLine("File SHA-256: ${hash.digest().toHexString()}")
            appendLine("DEX files: ${inventory.dexFiles}")
            appendLine("Native libraries: ${inventory.nativeLibraries}")
            appendLine("Native architectures: ${inventory.architectures.take(64).joinToString().ifEmpty { "None" }}")
            if (inventory.architectures.size > 64) appendLine("Showing the first 64 architectures.")
            appendLine()
            appendLine("Signing certificate SHA-256")
            if (certificates.isEmpty()) appendLine("Unavailable from Android.")
            certificates.take(32).forEach { appendLine(it) }
            if (certificates.size > 32) appendLine("Showing 32 of ${certificates.size} certificates.")
            appendLine()
            appendLine("Requested permissions (${permissions.size})")
            if (permissions.isEmpty()) appendLine("None")
            permissions.take(256).forEach { appendLine(field(it)) }
            if (permissions.size > 256) appendLine("Showing 256 of ${permissions.size} permissions.")
        }
        output.writeText(report, Charsets.UTF_8)
        onProgress(100)
    }

    @Suppress("DEPRECATION")
    private fun archiveInfo(file: File, flags: Int): PackageInfo? =
        if (Build.VERSION.SDK_INT >= 33) packages.getPackageArchiveInfo(file.absolutePath, PackageManager.PackageInfoFlags.of(flags.toLong()))
        else packages.getPackageArchiveInfo(file.absolutePath, flags)

    private fun archiveLabel(app: ApplicationInfo): String? {
        app.nonLocalizedLabel?.let { return it.toString() }
        if (app.labelRes == 0) return null
        // Resolve against this archive even when a different version of the app is installed.
        return try {
            packages.getResourcesForApplication(app).getText(app.labelRes).toString()
        } catch (_: PackageManager.NameNotFoundException) {
            null
        } catch (_: Resources.NotFoundException) {
            null
        }
    }

    // APK-controlled labels and version strings occupy a single readable report line.
    private fun field(value: String): String = buildString {
        for (char in value.take(256)) {
            val displayControl = char.isISOControl() || char.category == CharCategory.FORMAT ||
                char.category == CharCategory.LINE_SEPARATOR || char.category == CharCategory.PARAGRAPH_SEPARATOR
            append(if (displayControl) ' ' else char)
        }
        if (value.length > 256) append('…')
    }
}
