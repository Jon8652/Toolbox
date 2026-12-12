package dev.toolbox

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.BitmapFactory
import android.net.Uri
import android.os.Build
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createEmptyComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollToNode
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import androidx.test.runner.lifecycle.ActivityLifecycleMonitorRegistry
import androidx.test.runner.lifecycle.Stage
import androidx.test.uiautomator.UiDevice
import dev.toolbox.feature.security.LockMethod
import dev.toolbox.security.AppLockStore
import java.util.UUID
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.After
import org.junit.Assert.*
import org.junit.Assume.assumeTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

internal fun sendSharedFixtures(
    device: UiDevice, action: String, names: List<String>, clipOnly: Boolean = false, denyRead: Boolean = false,
) {
    val result = device.executeShellCommand(
        "am start -W -n dev.toolbox.test/dev.toolbox.ShareFixtureSender -a $action" +
            " --es fixture ${names.joinToString(",")} --ez clipOnly $clipOnly --ez denyRead $denyRead",
    )
    check(!result.contains("Error")) { result }
}

@RunWith(AndroidJUnit4::class)
class SharedFileWorkflowTest {
    // Start through another app, without a launcher Activity already on screen.
    @get:Rule val compose = createEmptyComposeRule()
    private val instrumentation get() = InstrumentationRegistry.getInstrumentation()
    private val context get() = instrumentation.targetContext
    private val device get() = UiDevice.getInstance(instrumentation)
    private val sheet = "shared-file-sheet"
    private val page = SemanticsMatcher.keyIsDefined(SemanticsActions.ScrollToIndex)

    private fun send(name: String, view: Boolean = false, clipOnly: Boolean = false, denyRead: Boolean = false) {
        val action = if (view) Intent.ACTION_VIEW else Intent.ACTION_SEND
        sendSharedFixtures(device, action, listOf(name), clipOnly, denyRead)
    }

    private fun waitFor(matcher: SemanticsMatcher) = compose.waitUntil(20_000) {
        compose.onAllNodes(matcher).fetchSemanticsNodes().isNotEmpty()
    }

    private fun inSheet(text: String) = hasAnyAncestor(hasTestTag(sheet)) and hasText(text)

    private fun choose(label: String, file: String) {
        waitFor(inSheet(file))
        compose.onNode(inSheet(label)).performClick()
        compose.waitUntil(15_000) { compose.onAllNodes(hasTestTag(sheet)).fetchSemanticsNodes().isEmpty() }
        compose.waitUntil(15_000) {
            runCatching { compose.onNode(page).performScrollToNode(hasText(file)) }.isSuccess
        }
        compose.onNodeWithText(file).assertExists()
    }

    private fun resumed(): MainActivity? {
        var activity: MainActivity? = null
        instrumentation.runOnMainSync {
            activity = ActivityLifecycleMonitorRegistry.getInstance().getActivitiesInStage(Stage.RESUMED)
                .filterIsInstance<MainActivity>().singleOrNull()
        }
        return activity
    }

    @After fun finishTestActivities() {
        instrumentation.runOnMainSync {
            val monitor = ActivityLifecycleMonitorRegistry.getInstance()
            listOf(Stage.RESUMED, Stage.PAUSED, Stage.STOPPED).flatMap(monitor::getActivitiesInStage)
                .filterIsInstance<MainActivity>().distinct().forEach { it.finishAndRemoveTask() }
        }
        instrumentation.waitForIdleSync()
    }

    @Test fun androidResolvesBothActionsForIndividualMediaFilesAndPdfs() {
        val file = Uri.parse("content://dev.toolbox.test.offline.documents/document/example")
        fun offered(intent: Intent): Boolean = context.packageManager.queryIntentActivities(
            intent.setPackage(context.packageName), PackageManager.MATCH_DEFAULT_ONLY,
        ).any { it.activityInfo.name == MainActivity::class.java.name }
        for (mime in listOf("image/jpeg", "application/pdf", "video/mp4", "audio/mpeg")) {
            assertTrue("Share $mime", offered(Intent(Intent.ACTION_SEND).setType(mime)))
            assertTrue("Open $mime", offered(Intent(Intent.ACTION_VIEW).setDataAndType(file, mime)))
        }
        assertFalse(offered(Intent(Intent.ACTION_SEND).setType("text/plain")))
        for (mime in listOf("application/pdf", "image/jpeg", "image/*", "video/*", "video/mp4", "video/x-matroska",
            "audio/*", "audio/mpeg", "application/ogg")) {
            assertTrue("Share multiple $mime", offered(Intent(Intent.ACTION_SEND_MULTIPLE).setType(mime)))
        }
        for (mime in listOf("text/plain", "application/zip", "application/octet-stream")) {
            assertFalse("Share multiple $mime", offered(Intent(Intent.ACTION_SEND_MULTIPLE).setType(mime)))
        }
        assertFalse(offered(Intent(Intent.ACTION_VIEW).setDataAndType(Uri.parse("https://example.org/file.pdf"), "application/pdf")))
    }

    @Test fun temporaryClipDataPhotoOpensCompressAndProducesARealJpeg() {
        if (Build.VERSION.SDK_INT >= 33) {
            instrumentation.uiAutomation.grantRuntimePermission(context.packageName, Manifest.permission.POST_NOTIFICATIONS)
        }
        val history = (context.applicationContext as ToolboxApplication).jobs.history
        val previous = runBlocking { history.first().map { it.id }.toSet() }
        val image = "Picker-sample.png"
        send(image, clipOnly = true)
        waitFor(inSheet("What do you want to do?"))
        compose.onNode(inSheet("Trim video")).assertDoesNotExist()
        choose("Compress image", image)
        val label = "Save compressed JPEG…"
        compose.onNode(page).performScrollToNode(hasText(label))
        compose.onNodeWithText(label).assertIsEnabled().performClick()
        saveFromPicker(device, "Shared-${UUID.randomUUID()}.jpg")
        val job = runBlocking {
            withTimeout(45_000) { history.first { rows ->
                rows.any { it.kind == "image" && it.id !in previous && it.status in setOf("succeeded", "failed", "cancelled") }
            }.first { it.kind == "image" && it.id !in previous } }
        }
        val output = Uri.parse(job.output)
        try {
            assertEquals(job.error, "succeeded", job.status)
            val input = Uri.parse(org.json.JSONArray(job.inputsJson).getString(0))
            assertEquals("dev.toolbox.test.offline.documents", input.authority)
            assertFalse(context.contentResolver.persistedUriPermissions.any { it.uri == input })
            val info = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            context.contentResolver.openInputStream(output)!!.use { BitmapFactory.decodeStream(it, null, info) }
            assertEquals("image/jpeg", info.outMimeType)
            assertEquals(48, info.outWidth)
            assertEquals(32, info.outHeight)
        } finally { deleteTestOutput(context.contentResolver, output) }
    }

    @Test fun newShareUpdatesTheSameActivityAndDismissalKeepsTheCurrentEditor() {
        send("levels.wav")
        choose("Trim audio", "levels.wav")
        val activity = requireNotNull(resumed())
        send("convert-blue.mp4", view = true)
        waitFor(inSheet("Trim video"))
        assertSame(activity, resumed())
        device.pressBack()
        compose.waitUntil(10_000) { compose.onAllNodes(hasTestTag(sheet)).fetchSemanticsNodes().isEmpty() }
        compose.onNodeWithText("levels.wav").assertExists()
        send("convert-blue.mp4")
        choose("Trim video", "convert-blue.mp4")
        send("Picker-sample.png")
        choose("Convert to PDF", "Picker-sample.png")
        compose.onNodeWithText("convert-blue.mp4").assertDoesNotExist()
    }

    @Test fun openingAPdfWaitsForUnlockAndSurvivesActivityRecreation() {
        val lock = AppLockStore(context)
        assumeTrue("This test requires a profile without a Toolbox lock", lock.config() == null)
        val pin = "419573"
        lock.save(null, charArrayOf(), LockMethod.PIN, pin.toCharArray(), false)
        try {
            send("Picker-sample.pdf", view = true)
            waitFor(hasText("Toolbox is locked"))
            compose.onNodeWithTag(sheet).assertDoesNotExist()
            compose.onNodeWithText("Picker-sample.pdf").assertDoesNotExist()
            pin.forEach { compose.onNodeWithText(it.toString()).performClick() }
            compose.onNodeWithText("Unlock").performClick()
            waitFor(inSheet("Sign PDF"))
            val activity = requireNotNull(resumed())
            instrumentation.runOnMainSync { activity.recreate() }
            compose.waitUntil(15_000) { resumed()?.let { it !== activity } == true }
            choose("Sign PDF", "Picker-sample.pdf")
        } finally { lock.disable(requireNotNull(lock.config()).id, pin.toCharArray()) }
    }

    @Test fun blurOpensAtItsRadiusControlAndAnotherShareReplacesThePdfConversionSelection() {
        val original = "Picker-sample.png"
        val replacement = "Shared-second.png"
        send(original)
        choose("Blur image", original)
        val blur = "Blur radius (px) · 3"
        compose.onNode(page).performScrollToNode(hasText(blur))
        compose.onNodeWithText(blur).assertExists()

        send(original)
        choose("Convert to PDF", original)
        send(replacement)
        choose("Convert to PDF", replacement)
        // Images to PDF normally supports many source images. A new share starts its own document.
        compose.onNodeWithText(original).assertDoesNotExist()
    }

    @Test fun openWithoutAReadGrantShowsARecoverableError() {
        send("Picker-sample.pdf", view = true, denyRead = true)
        waitFor(hasText("Share the file again and allow Toolbox to read it."))
        compose.onNodeWithTag(sheet).assertDoesNotExist()
        compose.onNodeWithText("Dismiss").performClick()
        compose.onNodeWithText("Picker-sample.pdf").assertDoesNotExist()
        send("Picker-sample.pdf")
        choose("Sign PDF", "Picker-sample.pdf")
    }
}
