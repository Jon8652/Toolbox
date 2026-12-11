package dev.toolbox.feature.devtools

import android.content.Context
import android.content.Intent
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import java.io.File
import java.io.InputStream
import java.security.MessageDigest
import java.util.zip.ZipFile
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class AndroidApkExtractorTest {
    private val context: Context get() = InstrumentationRegistry.getInstrumentation().targetContext

    private fun digest(input: InputStream): ByteArray = input.use {
        val hash = MessageDigest.getInstance("SHA-256")
        val buffer = ByteArray(64 * 1024)
        while (true) {
            val count = it.read(buffer)
            if (count < 0) break
            hash.update(buffer, 0, count)
        }
        hash.digest()
    }

    @Suppress("DEPRECATION")
    @Test fun visiblePackagesAndExportMatchAndroidsInstalledBytes() = runBlocking {
        val extractor = AndroidApkExtractor(context)
        val apps = extractor.apps()
        val launcher = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER)
        val visible = context.packageManager.queryIntentActivities(launcher, 0).map { it.activityInfo.packageName }.toSet()
        assertEquals(apps.size, apps.map { it.packageName }.distinct().size)
        assertTrue(apps.all { it.packageName == context.packageName || it.packageName in visible })
        // The same test can verify a host-provisioned split installation on a test device.
        val selectedPackage = InstrumentationRegistry.getArguments().getString("apkFixture") ?: context.packageName
        val selected = apps.single { it.packageName == selectedPackage }
        val info = context.packageManager.getApplicationInfo(selectedPackage, 0)
        assertEquals(info.splitNames.orEmpty().toList(), selected.splitNames)
        val expected = listOf(File(info.sourceDir)) + info.splitSourceDirs.orEmpty().map(::File)
        val output = File.createTempFile("extracted-", if (selected.isSplit) ".zip" else ".apk", context.cacheDir)
        try {
            val progress = mutableListOf<Int>()
            extractor.extract(selected, output) { progress += it }
            if (selected.isSplit) {
                ZipFile(output).use { zip ->
                    val entries = zip.entries().toList()
                    assertEquals(expected.size, entries.size)
                    entries.zip(expected).forEachIndexed { i, (entry, apk) ->
                        assertEquals(if (i == 0) "base.apk" else "split-$i.apk", entry.name)
                        assertArrayEquals(digest(apk.inputStream()), digest(zip.getInputStream(entry)))
                    }
                }
            } else {
                assertArrayEquals(digest(expected.single().inputStream()), digest(output.inputStream()))
            }
            assertEquals(0, progress.first())
            assertEquals(100, progress.last())
        } finally { output.delete() }
    }

    @Test fun rejectsStaleSelectionAndPackagesOutsideTheLauncherList() {
        val engine = AndroidApkExtractor(context)
        val own = runBlocking { engine.apps().single { it.packageName == context.packageName } }
        val output = File.createTempFile("stale-selection-", ".apk", context.cacheDir)
        try {
            output.writeText("keep")
            for (selection in listOf(own.copy(versionCode = own.versionCode + 1),
                    own.copy(splitNames = own.splitNames + "other"), own.copy(packageName = "android"))) {
                assertThrows(IllegalArgumentException::class.java) { runBlocking { engine.extract(selection, output) {} } }
                assertEquals("keep", output.readText())
            }
        } finally { output.delete() }
    }
}
