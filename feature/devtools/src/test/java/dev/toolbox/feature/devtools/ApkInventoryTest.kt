package dev.toolbox.feature.devtools

import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

class ApkInventoryTest {
    @get:Rule val folder = TemporaryFolder()

    private fun zip(vararg names: String): File = folder.newFile().also { file ->
        ZipOutputStream(file.outputStream()).use { archive ->
            for (name in names) {
                archive.putNextEntry(ZipEntry(name))
                archive.write(1)
                archive.closeEntry()
            }
        }
    }

    @Test fun countsOnlyRootDexAndDirectNativeLibrariesByArchitecture() = runBlocking {
        val apk = zip("AndroidManifest.xml", "classes.dex", "classes2.dex", "classes10.dex",
            "classes1.dex", "classes01.dex", "assets/classes3.dex", "lib/x86_64/liba.so",
            "lib/arm64-v8a/libb.so", "lib/arm64-v8a/libc.so", "assets/lib/x86/ignored.so",
            "lib/x86/liba.so.txt", "lib/x86/sub/libnested.so")
        assertEquals(ApkInventory(3, 3, setOf("arm64-v8a", "x86_64")), apkInventory(apk))
    }

    @Test fun plainZipAndEmptyManifestAreRejected() = runBlocking {
        val plainZip = zip("README.txt")
        assertTrue(runCatching { apkInventory(plainZip) }.exceptionOrNull() is IllegalArgumentException)
        ZipOutputStream(plainZip.outputStream()).use { it.putNextEntry(ZipEntry("AndroidManifest.xml")) }
        assertTrue(runCatching { apkInventory(plainZip) }.exceptionOrNull() is IllegalArgumentException)
    }
}
