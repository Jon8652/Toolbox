package dev.toolbox

import android.Manifest
import android.content.ContentValues
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.provider.DocumentsContract
import android.provider.MediaStore
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.filters.SdkSuppress
import androidx.test.platform.app.InstrumentationRegistry
import androidx.test.uiautomator.By
import androidx.test.uiautomator.UiDevice
import androidx.test.uiautomator.Until
import dev.toolbox.core.catalog.ToolCatalog
import dev.toolbox.core.jobs.JobRecord
import dev.toolbox.core.processing.APK_ANALYZE
import dev.toolbox.core.processing.APK_EXTRACT
import java.io.File
import java.io.InputStream
import java.io.OutputStream
import java.security.MessageDigest
import java.util.UUID
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.json.JSONArray
import org.junit.Assert.*
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
@SdkSuppress(minSdkVersion = 29)
class ApkWorkflowTest {
    @get:Rule val compose = createAndroidComposeRule<MainActivity>()
    private val instrumentation get() = InstrumentationRegistry.getInstrumentation()
    private val context get() = instrumentation.targetContext
    private val jobs get() = (context.applicationContext as ToolboxApplication).jobs
    private val resolver get() = context.contentResolver
    private val device get() = UiDevice.getInstance(instrumentation)
    private val page = SemanticsMatcher.keyIsDefined(SemanticsActions.ScrollToIndex)
    private val token = UUID.randomUUID().toString().take(8)

    @Before fun allowNotifications() {
        if (Build.VERSION.SDK_INT >= 33 && context.checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED)
            instrumentation.uiAutomation.grantRuntimePermission(context.packageName, Manifest.permission.POST_NOTIFICATIONS)
    }

    private fun click(label: String) {
        compose.onNode(page).performScrollToNode(hasText(label))
        compose.onNodeWithText(label).performClick()
    }

    private fun openTool(tool: String) {
        val category = ToolCatalog.groups.single { group -> group.tools.any { it.kind == APK_ANALYZE } }
        assertEquals(listOf(APK_ANALYZE, APK_EXTRACT), category.tools.map { it.kind })
        click(category.title)
        click(tool)
    }

    private fun createSource(name: String, write: (OutputStream) -> Unit): Uri {
        val doc = requireNotNull(resolver.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, ContentValues().apply {
            put(MediaStore.MediaColumns.DISPLAY_NAME, name)
            put(MediaStore.MediaColumns.RELATIVE_PATH, Environment.DIRECTORY_DOWNLOADS + "/")
            put(MediaStore.MediaColumns.MIME_TYPE, "application/vnd.android.package-archive")
            put(MediaStore.MediaColumns.IS_PENDING, 1)
        }))
        try {
            requireNotNull(resolver.openOutputStream(doc)).use(write)
            resolver.update(doc, ContentValues().apply { put(MediaStore.MediaColumns.IS_PENDING, 0) }, null, null)
            return doc
        } catch (e: Throwable) {
            resolver.delete(doc, null, null)
            throw e
        }
    }

    private fun saveDocument(button: String, name: String) {
        click(button)
        val filename = requireNotNull(device.wait(Until.findObject(By.clazz("android.widget.EditText")), 15_000))
        filename.text = name
        requireNotNull(device.wait(Until.findObject(By.res("android", "button1")), 10_000)).click()
        assertTrue(device.wait(Until.hasObject(By.pkg(context.packageName)), 15_000))
        device.waitForIdle()
    }

    private fun terminal(kind: String, before: Set<String>): JobRecord = runBlocking {
        withTimeout(90_000) {
            jobs.history.first { list ->
                list.any { it.kind == kind && it.id !in before && it.status in setOf("failed", "succeeded", "cancelled") }
            }.single { it.kind == kind && it.id !in before }
        }
    }

    private fun startIds() = runBlocking { jobs.history.first().map { it.id }.toSet() }

    private fun checksum(input: InputStream): String = input.use { stream ->
        val digest = MessageDigest.getInstance("SHA-256")
        val bytes = ByteArray(65536)
        while (true) {
            val n = stream.read(bytes)
            if (n < 0) break
            digest.update(bytes, 0, n)
        }
        digest.digest().joinToString("") { "%02x".format(it) }
    }

    private fun openFiles() {
        compose.onNodeWithText("Tools").performClick()
        click("Files")
        click("Files used by Toolbox")
    }

    private fun showsFile(name: String, role: String) {
        val search = hasSetTextAction() and hasText("Search file names")
        compose.onNode(page).performScrollToNode(search)
        compose.onNode(search).performTextReplacement(name)
        click(role)
        compose.waitUntil(15_000) {
            runCatching { compose.onNode(page).performScrollToNode(hasText(name)) }.isSuccess
        }
    }

    @Test fun analyzesRealApkThroughSafAndReadsTheSavedReport() {
        val sourceName = "Inspect-$token.apk"
        val outputName = "Inspect-$token.txt"
        val installed = instrumentation.context
        val apk = File(installed.applicationInfo.sourceDir)
        val source = createSource(sourceName) { out -> apk.inputStream().use { it.copyTo(out) } }
        var output: Uri? = null
        try {
            openTool("APK analyzer")
            click("Choose APK…")
            selectFromDownloads(device, sourceName)
            compose.waitUntil(15_000) { compose.onAllNodesWithText(sourceName).fetchSemanticsNodes().isNotEmpty() }
            compose.activityRule.scenario.recreate()
            val before = startIds()
            saveDocument("Save analysis report…", outputName)
            val record = terminal(APK_ANALYZE, before)
            output = Uri.parse(record.output)
            assertEquals(record.error, "succeeded", record.status)
            assertEquals(1, JSONArray(record.inputsJson).length())
            val report = requireNotNull(resolver.openInputStream(output)).bufferedReader().use { it.readText() }
            assertTrue("Package: ${installed.packageName}" in report)
            val fileHash = "File SHA-256: ${checksum(apk.inputStream())}"
            assertTrue(fileHash in report)
            assertTrue("Signing certificate SHA-256" in report)
            click("Read report")
            compose.waitUntil(15_000) { compose.onAllNodesWithText("Package: ${installed.packageName}", substring = true).fetchSemanticsNodes().isNotEmpty() }
            compose.onNodeWithText("Close").performClick()
            compose.onNodeWithText("History").performClick()
            compose.waitUntil(15_000) {
                runCatching { compose.onNode(page).performScrollToNode(hasText(outputName, substring = true)) }.isSuccess
            }
            compose.onNode(page).performScrollToNode(hasText("Read report"))
            compose.onAllNodesWithText("Read report").onFirst().performClick()
            compose.waitUntil(15_000) { compose.onAllNodesWithText(fileHash, substring = true).fetchSemanticsNodes().isNotEmpty() }
            compose.onNodeWithText("Close").performClick()
            openFiles()
            showsFile(sourceName, "Sources")
            showsFile(outputName, "Outputs")
        } finally {
            output?.let { deleteTestOutput(resolver, it) }
            resolver.delete(source, null, null)
        }
    }

    @Test fun extractsTheSelectedInstalledApkByteForByteWithoutFileInputs() {
        val name = "Export-$token.apk"
        var output: Uri? = null
        try {
            openTool("APK extractor")
            val search = hasSetTextAction() and hasText("Search apps")
            compose.onNode(page).performScrollToNode(search)
            compose.onNode(search).performTextReplacement(context.packageName)
            val app = hasClickAction() and hasText(context.packageName) and !hasSetTextAction()
            compose.waitUntil(15_000) { runCatching { compose.onNode(page).performScrollToNode(app) }.isSuccess }
            compose.onNode(app).performClick()
            compose.activityRule.scenario.recreate()
            val before = startIds()
            saveDocument("Save APK…", name)
            val record = terminal(APK_EXTRACT, before)
            output = Uri.parse(record.output)
            assertEquals(record.error, "succeeded", record.status)
            assertEquals(0, JSONArray(record.inputsJson).length())
            assertEquals(checksum(File(context.applicationInfo.sourceDir).inputStream()),
                checksum(requireNotNull(resolver.openInputStream(output))))
            openFiles()
            showsFile(name, "Outputs")
        } finally {
            output?.let { deleteTestOutput(resolver, it) }
        }
    }

    @Test fun malformedApkFailsWithoutPublishingAReport() {
        val name = "Malformed-$token.apk"
        val source = createSource(name) { it.write("ordinary text".toByteArray()) }
        var output: Uri? = null
        try {
            openTool("APK analyzer")
            click("Choose APK…")
            selectFromDownloads(device, name)
            compose.waitUntil(15_000) { compose.onAllNodesWithText(name).fetchSemanticsNodes().isNotEmpty() }
            val before = startIds()
            saveDocument("Save analysis report…", "Invalid-$token.txt")
            val record = terminal(APK_ANALYZE, before)
            output = Uri.parse(record.output)
            assertEquals("failed", record.status)
            assertFalse(record.error.isNullOrBlank())
            assertEquals(-1, requireNotNull(resolver.openInputStream(output)).use { it.read() })
            compose.onAllNodesWithText("Read report").assertCountEquals(0)
        } finally {
            output?.let { DocumentsContract.deleteDocument(resolver, it) }
            resolver.delete(source, null, null)
        }
    }
}

