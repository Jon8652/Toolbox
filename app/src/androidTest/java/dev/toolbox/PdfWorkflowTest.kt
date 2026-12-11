package dev.toolbox

import android.Manifest
import android.content.ContentValues
import android.content.pm.PackageManager
import android.graphics.pdf.PdfDocument
import android.graphics.pdf.PdfRenderer
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.os.ParcelFileDescriptor
import android.provider.MediaStore
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.test.performTextReplacement
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.filters.SdkSuppress
import androidx.test.platform.app.InstrumentationRegistry
import androidx.test.uiautomator.By
import androidx.test.uiautomator.UiDevice
import androidx.test.uiautomator.Until
import dev.toolbox.core.processing.PdfOperation
import java.io.File
import java.util.UUID
import java.util.zip.ZipInputStream
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
@SdkSuppress(minSdkVersion = 29)
class PdfWorkflowTest {
    @get:Rule val compose = createAndroidComposeRule<MainActivity>()
    private val page = SemanticsMatcher.keyIsDefined(SemanticsActions.ScrollToIndex)

    @Test
    fun splitGroupsAreValidatedRestoredAndWrittenInOrderThroughSystemPickers() {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val context = instrumentation.targetContext
        val resolver = context.contentResolver
        if (Build.VERSION.SDK_INT >= 33 &&
            context.checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
        ) instrumentation.uiAutomation.grantRuntimePermission(context.packageName, Manifest.permission.POST_NOTIFICATIONS)
        val repository = (context.applicationContext as ToolboxApplication).jobs
        val existing = runBlocking { repository.history.first().map { it.id }.toSet() }
        val token = UUID.randomUUID().toString().take(8)
        val sourceName = "Toolbox-$token.pdf"
        val outputName = "Toolbox-$token.zip"
        val source = requireNotNull(resolver.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, ContentValues().apply {
            put(MediaStore.MediaColumns.DISPLAY_NAME, sourceName)
            put(MediaStore.MediaColumns.MIME_TYPE, "application/pdf")
            put(MediaStore.MediaColumns.RELATIVE_PATH, Environment.DIRECTORY_DOWNLOADS + "/")
            put(MediaStore.MediaColumns.IS_PENDING, 1)
        }))
        var output: Uri? = null
        try {
            val document = PdfDocument()
            try {
                for (pageNumber in 1..3) {
                    val info = PdfDocument.PageInfo.Builder(200, 100 + pageNumber, pageNumber).create()
                    document.finishPage(document.startPage(info))
                }
                requireNotNull(resolver.openOutputStream(source)).use(document::writeTo)
            } finally {
                document.close()
            }
            resolver.update(source, ContentValues().apply { put(MediaStore.MediaColumns.IS_PENDING, 0) }, null, null)

            clickInPage("All PDF tools")
            clickInPage(PdfOperation.SPLIT_RANGES.title)
            clickInPage("Choose PDF")
            val device = UiDevice.getInstance(instrumentation)
            selectFromDownloads(device, sourceName)
            compose.waitUntil(15_000) {
                compose.onAllNodes(hasText(sourceName)).fetchSemanticsNodes().isNotEmpty()
            }

            setGroups("3;3")
            compose.onNode(page).performScrollToNode(hasText("A page can appear in only one split group."))
            compose.onNode(page).performScrollToNode(hasText("Save ZIP…"))
            compose.onNodeWithText("Save ZIP…").assertIsNotEnabled()
            setGroups("3;1-2")
            compose.activityRule.scenario.recreate()
            compose.onNode(page).performScrollToNode(hasSetTextAction())
            compose.onNode(hasSetTextAction()).assertTextContains("3;1-2")
            compose.onNode(page).performScrollToNode(hasText("Save ZIP…"))
            compose.onNodeWithText("Save ZIP…").assertIsEnabled().performClick()

            val name = requireNotNull(device.wait(Until.findObject(By.clazz("android.widget.EditText")), 10_000))
            name.text = outputName
            requireNotNull(device.wait(Until.findObject(By.res("android", "button1")), 10_000)).click()
            val record = runBlocking {
                withTimeout(45_000) {
                    repository.history.first { rows -> rows.any {
                        it.id !in existing && it.kind == PdfOperation.SPLIT_RANGES.kind &&
                            it.status in setOf("succeeded", "failed", "cancelled")
                    } }.first { it.id !in existing && it.kind == PdfOperation.SPLIT_RANGES.kind }
                }
            }
            output = Uri.parse(record.output)
            assertEquals(record.error, "succeeded", record.status)
            compose.waitUntil(15_000) {
                compose.onAllNodes(hasText("Destination · $outputName")).fetchSemanticsNodes().isNotEmpty()
            }
            val pagesByPart = mutableListOf<List<Int>>()
            ZipInputStream(requireNotNull(resolver.openInputStream(output))).use { zip ->
                var entry = zip.nextEntry
                while (entry != null) {
                    assertTrue(entry.name.endsWith(".pdf"))
                    val part = File.createTempFile("split-verify-", ".pdf", context.cacheDir)
                    try {
                        part.outputStream().use { zip.copyTo(it) }
                        ParcelFileDescriptor.open(part, ParcelFileDescriptor.MODE_READ_ONLY).use { fd ->
                            val renderer = PdfRenderer(fd)
                            try {
                                pagesByPart.add(List(renderer.pageCount) { index ->
                                    val rendered = renderer.openPage(index)
                                    try { rendered.height } finally { rendered.close() }
                                })
                            } finally { renderer.close() }
                        }
                    } finally { part.delete() }
                    entry = zip.nextEntry
                }
            }
            assertEquals(listOf(listOf(103), listOf(101, 102)), pagesByPart)
        } finally {
            output?.let { deleteTestOutput(resolver, it) }
            resolver.delete(source, null, null)
        }
    }

    private fun clickInPage(label: String) {
        compose.onNode(page).performScrollToNode(hasText(label))
        compose.onNodeWithText(label).performClick()
    }

    private fun setGroups(value: String) {
        compose.onNode(page).performScrollToNode(hasSetTextAction())
        compose.onNode(hasSetTextAction()).performTextReplacement(value)
    }
}
