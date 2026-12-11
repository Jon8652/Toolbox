package dev.toolbox

import android.Manifest
import android.content.ContentValues
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.Environment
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
import dev.toolbox.core.jobs.JobRecord
import dev.toolbox.core.processing.ConvertOperation
import java.util.UUID
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assert.*
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
@SdkSuppress(minSdkVersion = 29)
class AudioWorkflowTest {
    @get:Rule val compose = createAndroidComposeRule<MainActivity>()
    private val instrumentation get() = InstrumentationRegistry.getInstrumentation()
    private val context get() = instrumentation.targetContext
    private val resolver get() = context.contentResolver
    private val device get() = UiDevice.getInstance(instrumentation)
    private val jobs get() = (context.applicationContext as ToolboxApplication).jobs
    private val page = SemanticsMatcher.keyIsDefined(SemanticsActions.ScrollToIndex)
    private val token = UUID.randomUUID().toString().take(8)

    @Before fun notifications() {
        if (Build.VERSION.SDK_INT >= 33 && context.checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED)
            instrumentation.uiAutomation.grantRuntimePermission(context.packageName, Manifest.permission.POST_NOTIFICATIONS)
    }

    private fun click(text: String) {
        compose.onNode(page).performScrollToNode(hasText(text))
        compose.onNodeWithText(text).performClick()
    }

    private fun workflow(op: ConvertOperation, edit: () -> Unit = {}, verify: (JobRecord, Uri) -> Unit) {
        val name = "Recording-$token.mp3"
        val source = requireNotNull(resolver.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, ContentValues().apply {
            put(MediaStore.MediaColumns.DISPLAY_NAME, name)
            put(MediaStore.MediaColumns.MIME_TYPE, "audio/mpeg")
            put(MediaStore.MediaColumns.RELATIVE_PATH, Environment.DIRECTORY_DOWNLOADS + "/")
            put(MediaStore.MediaColumns.IS_PENDING, 1)
        }))
        var saved: Uri? = null
        try {
            instrumentation.context.assets.open("levels.mp3").use { input -> resolver.openOutputStream(source)!!.use(input::copyTo) }
            resolver.update(source, ContentValues().apply { put(MediaStore.MediaColumns.IS_PENDING, 0) }, null, null)
            val before = runBlocking { jobs.history.first().map { it.id }.toSet() }
            click("Audio")
            click(op.title)
            click("Choose files…")
            selectFromDownloads(device, name)
            compose.onNode(page).performScrollToNode(hasText(name))
            edit()
            click("Save as…")
            requireNotNull(device.wait(Until.findObject(By.clazz("android.widget.EditText")), 10_000)).text = "Audio-$token.${op.extension}"
            requireNotNull(device.wait(Until.findObject(By.res("android","button1")), 10_000)).click()
            val result = runBlocking {
                withTimeout(60_000) {
                    jobs.history.first { rows -> rows.any { it.kind == op.kind && it.id !in before &&
                        it.status in setOf("failed","cancelled","succeeded") } }.first { it.kind == op.kind && it.id !in before }
                }
            }
            saved = Uri.parse(result.output)
            assertEquals(result.error,"succeeded",result.status)
            assertEquals(100,result.progress)
            verify(result, saved)
        } finally {
            saved?.let { deleteTestOutput(resolver, it) }
            resolver.delete(source,null,null)
        }
    }

    @Test fun manualTimestampUsesPlayerPositionAndExportsOnlyTypedText() {
        workflow(ConvertOperation.AUDIO_NOTES, edit = {
            compose.onNode(page).performScrollToNode(hasText("Insert timestamp"))
            compose.waitUntil(8_000) { compose.onAllNodes(hasText("Insert timestamp") and isEnabled()).fetchSemanticsNodes().isNotEmpty() }
            compose.onNodeWithText("Insert timestamp").performClick()
            val draft = hasSetTextAction() and hasText("0 | ")
            compose.onNode(page).performScrollToNode(draft)
            compose.onNode(draft).performTextReplacement("0 | Résumé privé\n500 | 東京")
        }) { record, uri ->
            assertNull(record.optionsJson)
            val text = resolver.openInputStream(uri)!!.bufferedReader().use { it.readText() }
            assertEquals("00:00:00.000\tRésumé privé\n00:00:00.500\t東京\n", text)
        }
    }

    @Test fun savedWaveformOpensInWorkbench() {
        workflow(ConvertOperation.AUDIO_WAVEFORM) { _, uri ->
            val image = requireNotNull(resolver.openInputStream(uri)).use { android.graphics.BitmapFactory.decodeStream(it) }
            assertEquals(1200, image.width)
            image.recycle()
            compose.onNode(page).performScrollToNode(hasText("Submitted jobs"))
            val preview = hasContentDescription("Waveform with per-channel amplitude and elapsed time")
            compose.waitUntil(8_000) { compose.onAllNodes(preview).fetchSemanticsNodes().isNotEmpty() }
            compose.onNode(page).performScrollToNode(preview)
            compose.onNode(preview).assertIsDisplayed()
        }
    }
}
