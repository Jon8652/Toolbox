package dev.toolbox

import android.Manifest
import android.content.ContentValues
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollToNode
import androidx.test.platform.app.InstrumentationRegistry
import androidx.test.uiautomator.UiDevice
import dev.toolbox.core.jobs.JobRecord
import java.io.OutputStream
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assert.assertEquals
import org.junit.Rule

abstract class DocumentWorkflowFixture {
    @get:Rule val compose = createAndroidComposeRule<MainActivity>()
    protected val instrumentation get() = InstrumentationRegistry.getInstrumentation()
    protected val context get() = instrumentation.targetContext
    protected val resolver get() = context.contentResolver
    protected val page = SemanticsMatcher.keyIsDefined(SemanticsActions.ScrollToIndex)
    protected val device get() = UiDevice.getInstance(instrumentation)

    protected fun choose(group: String, tool: String, sourceButton: String, name: String) {
        if (Build.VERSION.SDK_INT >= 33 && context.checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED) {
            instrumentation.uiAutomation.grantRuntimePermission(context.packageName, Manifest.permission.POST_NOTIFICATIONS)
        }
        click(group)
        click(tool)
        click(sourceButton)
        selectFromDownloads(device, name)
        compose.waitUntil(15_000) { compose.onAllNodes(hasText(name)).fetchSemanticsNodes().isNotEmpty() }
    }

    protected fun fixture(name: String, type: String, write: (OutputStream) -> Unit): Uri {
        val uri = requireNotNull(resolver.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, ContentValues().apply {
            put(MediaStore.MediaColumns.DISPLAY_NAME, name)
            put(MediaStore.MediaColumns.MIME_TYPE, type)
            put(MediaStore.MediaColumns.RELATIVE_PATH, Environment.DIRECTORY_DOWNLOADS + "/")
            put(MediaStore.MediaColumns.IS_PENDING, 1)
        }))
        try {
            requireNotNull(resolver.openOutputStream(uri)).use(write)
            resolver.update(uri, ContentValues().apply { put(MediaStore.MediaColumns.IS_PENDING, 0) }, null, null)
            return uri
        } catch (error: Throwable) {
            resolver.delete(uri, null, null)
            throw error
        }
    }

    protected fun save(label: String, name: String, kind: String): JobRecord {
        val repository = (context.applicationContext as ToolboxApplication).jobs
        val existing = runBlocking { repository.history.first().map { it.id }.toSet() }
        saveButton(label).assertIsEnabled().performClick()
        saveFromPicker(device, name)
        val record = runBlocking {
            withTimeout(45_000) {
                repository.history.first { rows -> rows.any { it.kind == kind && it.id !in existing && it.status in setOf("succeeded", "failed", "cancelled") } }
                    .first { it.kind == kind && it.id !in existing }
            }
        }
        assertEquals(record.error, "succeeded", record.status)
        return record
    }

    protected fun saveButton(label: String) = compose.onNodeWithText(label).also {
        compose.onNode(page).performScrollToNode(hasText(label))
    }

    protected fun click(label: String) {
        compose.onNode(page).performScrollToNode(hasText(label))
        compose.onNodeWithText(label).performClick()
    }
}
