package dev.toolbox.feature.devtools

import dev.toolbox.core.processing.APK_MAX_BYTES
import dev.toolbox.core.processing.ApkSource
import java.io.File
import java.io.RandomAccessFile
import java.util.zip.ZipFile
import kotlinx.coroutines.cancel
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class InstalledApkExportTest {
    @get:Rule val temp = TemporaryFolder()
    private val single = ApkSource("test.tool", "Test app", 4L, 170L, emptyList())

    private fun part(name: String, seed: Int): File = temp.newFile(name).also { file ->
        file.writeBytes(ByteArray(150_000 + seed) { (it * 11 + seed).toByte() })
    }

    @Test fun singleExportIsByteIdenticalAndOnlyReportsIncreasingProgress() = runBlocking {
        val original = part("original.apk", 1)
        val output = temp.newFile()
        val progress = mutableListOf<Int>()
        val seen = InstalledApks(single.copy(label = "Translated label"), listOf(original))
        exportInstalledApk(single, output, { seen }) { progress += it }
        assertArrayEquals(original.readBytes(), output.readBytes())
        assertEquals(0, progress.first())
        assertEquals(100, progress.last())
        assertTrue(progress.zipWithNext().all { (a, b) -> a < b })
    }

    @Test fun splitExportContainsTheExactBaseAndEveryNamedSplitInOrder() = runBlocking {
        val app = single.copy(splitNames = listOf("config.en", "feature.maps"))
        val parts = listOf(part("base.apk", 1), part("lang.apk", 2), part("feature.apk", 3))
        val output = temp.newFile()
        exportInstalledApk(app, output, { InstalledApks(app, parts) }) {}
        ZipFile(output).use { zip ->
            val entries = zip.entries().toList()
            assertEquals(listOf("base.apk", "split-1.apk", "split-2.apk"), entries.map { it.name })
            entries.zip(parts).forEach { (entry, original) ->
                assertArrayEquals(original.readBytes(), zip.getInputStream(entry).use { it.readBytes() })
            }
        }
    }

    @Test fun changeOrRemovalDuringExportKeepsPreviousDestination() {
        val original = part("source.apk", 4)
        val initial = InstalledApks(single, listOf(original))
        val output = temp.newFile().also { it.writeText("previous result") }
        val changed = listOf(null, initial.copy(source = single.copy(lastUpdateTime = 171L)),
            initial.copy(source = single.copy(versionCode = 5)), initial.copy(files = listOf(File(temp.root, "reinstalled.apk"))),
            initial.copy(source = single.copy(splitNames = listOf("config.en"))))
        for (replacement in changed) {
            var current: InstalledApks? = initial
            assertThrows(IllegalArgumentException::class.java) {
                runBlocking { exportInstalledApk(single, output, { current }) { if (it > 0) current = replacement } }
            }
            assertEquals("previous result", output.readText())
            assertFalse(temp.root.listFiles()!!.any { it.extension == "partial" })
        }
    }

    @Test fun cancellationMidStreamCleansUpEveryPartialOutput() = runBlocking {
        val source = part("source.apk", 5)
        val second = part("feature.apk", 8)
        val output = temp.newFile().also { it.writeText("keep") }
        for (files in listOf(listOf(source), listOf(source, second))) {
            val app = single.copy(splitNames = if (files.size > 1) listOf("config.en") else emptyList())
            val job = launch {
                exportInstalledApk(app, output, { InstalledApks(app, files) }) {
                    if (it in 1..99) currentCoroutineContext().cancel()
                }
            }
            job.join()
            assertTrue(job.isCancelled)
            assertEquals("keep", output.readText())
            assertFalse(temp.root.listFiles()!!.any { it.extension == "partial" })
        }
    }

    @Test fun rejectsMissingComponentsAndOversizedCombinedInputBeforeWriting() {
        val source = part("source.apk", 2)
        val oversized = temp.newFile("large.apk")
        RandomAccessFile(oversized, "rw").use { it.setLength(APK_MAX_BYTES) }
        val app = single.copy(splitNames = listOf("extra"))
        val output = File(temp.root, "result.zip")
        for (parts in listOf(listOf(source), listOf(source, File(temp.root, "missing.apk")), listOf(source, oversized))) {
            assertThrows(IllegalArgumentException::class.java) {
                runBlocking { exportInstalledApk(app, output, { InstalledApks(app, parts) }) {} }
            }
            assertFalse(output.exists())
        }
    }
}
