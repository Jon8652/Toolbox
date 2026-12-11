package dev.toolbox.feature.devtools

import android.content.pm.PackageManager
import android.os.Build
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import dev.toolbox.core.processing.APK_MAX_BYTES
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File
import java.io.IOException
import java.io.RandomAccessFile
import java.nio.file.Files
import java.security.MessageDigest
import java.util.zip.ZipEntry
import java.util.zip.ZipFile
import java.util.zip.ZipOutputStream

@RunWith(AndroidJUnit4::class)
class AndroidApkAnalyzerTest {
    private val context get() = InstrumentationRegistry.getInstrumentation().context
    private val installedApk get() = File(context.applicationInfo.sourceDir)

    @Suppress("DEPRECATION")
    @Test fun signedApkReportMatchesInstalledPackageAndItsActualBytes() = runBlocking {
        val dir = Files.createTempDirectory(context.cacheDir.toPath(), "analyze-").toFile()
        try {
            val apk = installedApk.copyTo(File(dir, "selected.apk"))
            val out = File(dir, "report.txt")
            val flags = PackageManager.GET_PERMISSIONS or if (Build.VERSION.SDK_INT >= 28)
                PackageManager.GET_SIGNING_CERTIFICATES else PackageManager.GET_SIGNATURES
            val info = context.packageManager.getPackageInfo(context.packageName, flags)
            val app = requireNotNull(info.applicationInfo)
            val updates = mutableListOf<Int>()
            AndroidApkAnalyzer(context).analyze(apk, out) { updates += it }
            val report = out.readLines()
            assertTrue("Missing package ID", "Package: ${context.packageName}" in report)
            val version = if (Build.VERSION.SDK_INT >= 28) info.longVersionCode else info.versionCode.toLong()
            assertTrue("Version code: $version" in report)
            assertTrue("Minimum Android API: ${app.minSdkVersion}" in report)
            assertTrue("Target Android API: ${app.targetSdkVersion}" in report)
            assertTrue("File size: ${apk.length()} bytes" in report)
            val digest = MessageDigest.getInstance("SHA-256")
            java.security.DigestInputStream(apk.inputStream(), digest).use { input ->
                val block = ByteArray(8192)
                while (input.read(block) != -1) { /* read through EOF */ }
            }
            assertTrue("File SHA-256: ${digest.digest().toHexString()}" in report)
            val signers = if (Build.VERSION.SDK_INT >= 28) info.signingInfo?.apkContentsSigners else info.signatures
            assertFalse(signers.isNullOrEmpty())
            requireNotNull(signers).forEach {
                val fingerprint = MessageDigest.getInstance("SHA-256").digest(it.toByteArray()).toHexString()
                assertTrue("Missing signing certificate", fingerprint in report)
            }
            val permissions = info.requestedPermissions.orEmpty().distinct()
            assertTrue("Requested permissions (${permissions.size})" in report)
            assertTrue(report.containsAll(permissions))
            assertTrue(report.any { it.startsWith("DEX files: ") && it.substringAfter(": ").toInt() >= 1 })
            assertEquals(0, updates.first())
            assertEquals(100, updates.last())
            assertEquals(updates.distinct().sorted(), updates)
        } finally { dir.deleteRecursively() }
    }

    @Test fun unsignedArchiveYieldsMetadataWithoutClaimingASigner() = runBlocking {
        val dir = Files.createTempDirectory(context.cacheDir.toPath(), "unsigned-").toFile()
        try {
            val apk = File(dir, "without-certificates.apk")
            ZipFile(installedApk).use { original ->
                ZipOutputStream(apk.outputStream().buffered()).use { copy ->
                    for (name in listOf("AndroidManifest.xml", "resources.arsc")) {
                        val entry = original.getEntry(name) ?: continue
                        copy.putNextEntry(ZipEntry(name))
                        original.getInputStream(entry).use { it.copyTo(copy) }
                        copy.closeEntry()
                    }
                }
            }
            val out = File(dir, "report.txt")
            AndroidApkAnalyzer(context).analyze(apk, out) {}
            val report = out.readLines()
            assertTrue("Package: ${context.packageName}" in report)
            assertTrue("DEX files: 0" in report)
            assertTrue("Native architectures: None" in report)
            assertEquals("Unavailable from Android.", report[report.indexOf("Signing certificate SHA-256") + 1])
        } finally { dir.deleteRecursively() }
    }

    @Test fun invalidAndOversizedInputsFailWithoutWritingAReport() = runBlocking {
        val dir = Files.createTempDirectory(context.cacheDir.toPath(), "invalid-apk-").toFile()
        try {
            val source = File(dir, "invalid.apk")
            val out = File(dir, "report.txt")
            source.writeText("plain text")
            val analyzer = AndroidApkAnalyzer(context)
            assertTrue(runCatching { analyzer.analyze(source, out) {} }.exceptionOrNull() is IOException)
            ZipOutputStream(source.outputStream()).use {
                it.putNextEntry(ZipEntry("AndroidManifest.xml"))
                it.write("not a compiled manifest".toByteArray())
                it.closeEntry()
            }
            assertTrue(runCatching { analyzer.analyze(source, out) {} }.exceptionOrNull() is IOException)
            RandomAccessFile(source, "rw").use { it.setLength(APK_MAX_BYTES + 1) }
            assertTrue(runCatching { analyzer.analyze(source, out) {} }.exceptionOrNull() is IllegalArgumentException)
            assertFalse(out.exists())
        } finally { dir.deleteRecursively() }
    }

    @Test fun cancellationDuringHashingLeavesTheReportUnwritten() = runBlocking {
        val dir = Files.createTempDirectory(context.cacheDir.toPath(), "cancel-apk-").toFile()
        try {
            val out = File(dir, "report.txt")
            val failure = runCatching {
                AndroidApkAnalyzer(context).analyze(installedApk, out) { progress ->
                    if (progress > 0) throw CancellationException("Cancelled by test")
                }
            }.exceptionOrNull()
            assertTrue(failure is CancellationException)
            assertFalse(out.exists())
        } finally { dir.deleteRecursively() }
    }
}
