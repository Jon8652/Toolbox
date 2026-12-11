package dev.toolbox

import android.Manifest
import android.app.NotificationManager
import android.content.ComponentName
import android.content.Intent
import android.content.pm.ActivityInfo
import android.content.pm.ApplicationInfo
import android.content.pm.PackageManager
import android.content.pm.ServiceInfo
import android.media.MediaExtractor
import android.media.MediaFormat
import android.media.MediaPlayer
import android.net.Uri
import android.os.Build
import android.os.SystemClock
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollToNode
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.filters.SdkSuppress
import androidx.test.platform.app.InstrumentationRegistry
import androidx.test.uiautomator.By
import androidx.test.uiautomator.UiDevice
import androidx.test.uiautomator.UiObject2
import androidx.test.uiautomator.Until
import dev.toolbox.capture.*
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assert.*
import org.junit.Assume.assumeNotNull
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import java.util.UUID
import java.util.regex.Pattern

@RunWith(AndroidJUnit4::class)
@SdkSuppress(minSdkVersion = 35)
class RecordingWorkflowTest {
    @get:Rule val compose = createAndroidComposeRule<MainActivity>()
    private val instrumentation = InstrumentationRegistry.getInstrumentation()
    private val context = instrumentation.targetContext
    private val device = UiDevice.getInstance(instrumentation)
    private val page = SemanticsMatcher.keyIsDefined(SemanticsActions.ScrollToIndex)

    @Before fun notifications() {
        if (Build.VERSION.SDK_INT >= 33 && context.checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED) {
            instrumentation.uiAutomation.grantRuntimePermission(context.packageName, Manifest.permission.POST_NOTIFICATIONS)
        }
    }

    @Test fun systemCameraCaptureProducesAFinalizedLocalVideo() {
        val camera = cameraComponent(context)
        assumeNotNull(camera)
        val uri = chooseDestination("Record camera video")
        try {
            click("Open system camera")
            val shutterSelector = By.res(requireNotNull(camera).packageName, "shutter_button")
            val shutter = cameraShutter(camera.packageName)
            clickCameraControl(shutter)
            requireNotNull(device.wait(Until.findObject(By.res(camera.packageName, "recording_time")), 6_000)) { "System camera did not start." }
            SystemClock.sleep(2_500)
            clickCameraControl(requireNotNull(device.wait(Until.findObject(shutterSelector), 4_000)))
            val done = device.wait(Until.findObject(By.res(Pattern.compile(".*:id/(btn_done|done_button|intent_review_done|review_done)"))), 4_000)
                ?: device.findObject(By.desc(Pattern.compile("Done|OK|Save", Pattern.CASE_INSENSITIVE)))
            done?.let(::clickCameraControl)
            waitForRecord(uri, "succeeded")
            verifyVideo(uri, silent = false)
            assertFalse(context.contentResolver.persistedUriPermissions.any { it.uri.authority == "${context.packageName}.camera-capture" })
        } finally { removeOutput(uri) }
    }

    @Test fun systemCameraCancellationLeavesTheDestinationEmpty() {
        val camera = cameraComponent(context)
        assumeNotNull(camera)
        val uri = chooseDestination("Record camera video")
        try {
            click("Open system camera")
            cameraShutter(requireNotNull(camera).packageName)
            device.pressBack()
            awaitText("Camera recording cancelled.")
            assertEquals(0L, context.contentResolver.openFileDescriptor(uri, "r")!!.use { it.statSize })
        } finally { removeOutput(uri) }
    }

    @Test fun projectionConsentAndStopWriteSilentMp4AndHistory() {
        val uri = chooseDestination("Record the screen")
        try {
            click("Start screen recording")
            approveScreenShare()
            awaitText("Stop and save")
            SystemClock.sleep(1_250)
            click("Stop and save")
            waitForRecord(uri, "succeeded")
            verifyVideo(uri, silent = true)
        } finally { removeOutput(uri) }
    }

    @Test fun projectionDenialAndDiscardLeaveTheDestinationEmpty() {
        val uri = chooseDestination("Record the screen")
        try {
            click("Start screen recording")
            requireNotNull(device.wait(Until.findObject(By.pkg("com.android.systemui").depth(0)), 10_000))
            device.pressBack()
            awaitText("Screen capture consent was declined.")
            click("Start screen recording")
            approveScreenShare()
            awaitText("Discard")
            val manager = requireNotNull(context.getSystemService(NotificationManager::class.java))
            val notification = manager.activeNotifications.single { it.notification.channelId == "local-recording" }.notification
            assertTrue(notification.actions.any { it.title == "Stop and save" })
            notification.actions.single { it.title == "Discard" }.actionIntent.send()
            waitForRecord(uri, "cancelled")
            assertEquals(0L, context.contentResolver.openFileDescriptor(uri, "r")!!.use { it.statSize })
        } finally { removeOutput(uri) }
    }

    @Test fun microphoneConsentNotificationSavePlaybackAndDiscard() {
        val initiallyGranted = context.checkSelfPermission(Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED
        click("All audio tools")
        click("Record audio")
        compose.onNodeWithText("Start audio recording").assertIsNotEnabled()
        val uri = pickOutput("M4A", "m4a")
        try {
            assertEquals(initiallyGranted, context.checkSelfPermission(Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED)
            click("Start audio recording")
            if (!initiallyGranted) {
                choosePermission("permission_deny_button")
                awaitText("Microphone permission was declined. You can enable it in Android settings.")
                assertEquals(0L, outputSize(uri))
                assertFalse(RecordingService.state.value?.active == true)
                assertThrows(IllegalStateException::class.java) {
                    RecordingService.start(context, AUDIO_CAPTURE, UUID.randomUUID().toString(), uri)
                }
                click("Start audio recording")
                choosePermission("permission_allow_foreground_only_button")
            }
            awaitText("Stop and save")
            val firstSession = requireNotNull(RecordingService.state.value)
            assertEquals(AUDIO_CAPTURE, firstSession.kind)
            val service = context.packageManager.getServiceInfo(ComponentName(context, RecordingService::class.java), 0)
            assertTrue(service.foregroundServiceType and ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE != 0)
            val notification = recordingNotification()
            assertEquals("Recording microphone", notification.extras.getString(android.app.Notification.EXTRA_TITLE))
            assertTrue(notification.actions.any { it.title == "Discard" })
            assertEquals(0L, outputSize(uri))
            SystemClock.sleep(1_500)
            notification.actions.single { it.title == "Stop and save" }.actionIntent.send()
            waitForRecord(uri, "succeeded")
            awaitText("Recording saved.")
            assertFalse(captureFile(context, firstSession.id, AUDIO_CAPTURE).exists())
            verifyAudio(uri)
        } finally { removeOutput(uri) }

        val discarded = pickOutput("M4A", "m4a")
        try {
            click("Start audio recording")
            awaitText("Discard")
            val id = requireNotNull(RecordingService.state.value).id
            recordingNotification().actions.single { it.title == "Discard" }.actionIntent.send()
            waitForRecord(discarded, "cancelled")
            assertEquals(0L, outputSize(discarded))
            assertFalse(captureFile(context, id, AUDIO_CAPTURE).exists())
        } finally { removeOutput(discarded) }
    }

    private fun recordingNotification() = requireNotNull(context.getSystemService(NotificationManager::class.java))
        .activeNotifications.single { it.notification.channelId == "local-recording" }.notification

    private fun choosePermission(id: String) {
        val selector = By.res(Pattern.compile(".*:id/$id"))
        var button = requireNotNull(device.wait(Until.findObject(selector), 8_000)) {
            "Android microphone permission prompt is missing ($id)."
        }
        // PermissionController ignores early touches during its protected entrance animation.
        repeat(4) {
            button.click()
            if (device.wait(Until.gone(selector), 1_200)) return
            button = device.findObject(selector) ?: return
        }
        error("Android did not accept the microphone permission choice ($id).")
    }

    private fun outputSize(uri: Uri) = context.contentResolver.openFileDescriptor(uri, "r")!!.use { it.statSize }

    private fun verifyAudio(uri: Uri) {
        val extractor = MediaExtractor()
        try {
            context.contentResolver.openFileDescriptor(uri, "r")!!.use { extractor.setDataSource(it.fileDescriptor) }
            assertEquals(1, extractor.trackCount)
            val format = extractor.getTrackFormat(0)
            assertEquals(MediaFormat.MIMETYPE_AUDIO_AAC, format.getString(MediaFormat.KEY_MIME))
            assertEquals(44_100, format.getInteger(MediaFormat.KEY_SAMPLE_RATE))
            assertEquals(1, format.getInteger(MediaFormat.KEY_CHANNEL_COUNT))
            assertTrue(format.getLong(MediaFormat.KEY_DURATION) in 500_000L..MAX_CAPTURE_MS * 1_000L)
            extractor.selectTrack(0)
            assertTrue(extractor.sampleSize > 0 && extractor.advance())
        } finally { extractor.release() }
        val player = MediaPlayer()
        try {
            context.contentResolver.openFileDescriptor(uri, "r")!!.use { player.setDataSource(it.fileDescriptor) }
            player.setVolume(0f, 0f)
            player.prepare()
            player.start()
            compose.waitUntil(3_000) { player.currentPosition > 0 }
        } finally { player.release() }
    }

    @Test fun microphonePublisherRejectsVideoAndKeepsScratchOutsideTheCameraProvider() {
        val id = UUID.randomUUID().toString()
        val file = captureFile(context, id, AUDIO_CAPTURE)
        try {
            assertNotEquals(file.parentFile, captureFile(context, id, CAMERA_CAPTURE).parentFile)
            instrumentation.context.assets.open("convert-blue.mp4").use { input ->
                file.outputStream().use { output -> input.copyTo(output) }
            }
            assertThrows(IllegalArgumentException::class.java) { validateRecording(file, AUDIO_CAPTURE) }
            assertThrows(IllegalArgumentException::class.java) {
                androidx.core.content.FileProvider.getUriForFile(context, "${context.packageName}.camera-capture", file)
            }
        } finally { file.delete() }
    }

    @Test fun cameraRequestUsesPrivateTemporaryGrantAndRejectsInvalidVideo() {
        assumeNotNull(cameraComponent(context))
        val id = newCapture(context)
        val temp = captureFile(context, id)
        try {
            val request = cameraRequest(context, id)
            assertEquals(cameraComponent(context), request.component)
            assertEquals("content", request.clipData!!.getItemAt(0).uri.scheme)
            assertEquals("${context.packageName}.camera-capture", request.clipData!!.getItemAt(0).uri.authority)
            assertEquals(0, request.flags and Intent.FLAG_GRANT_PERSISTABLE_URI_PERMISSION)
            assertTrue(request.flags and Intent.FLAG_GRANT_WRITE_URI_PERMISSION != 0)
            temp.writeText("invalid recording")
            assertThrows(IllegalArgumentException::class.java) { validateRecording(temp) }
            assertThrows(IllegalArgumentException::class.java) { captureFile(context, "../bad") }
            val (w,h) = recordingSize(1080, 2400)
            assertTrue(w % 16 == 0 && h % 16 == 0 && w <= 720 && h <= 1280)
        } finally { temp.delete() }
    }

    @Test fun cameraCapabilityIsUnavailableWithoutAnExportedSystemHandler() {
        fun activity(pkg: String, appFlags: Int, isExported: Boolean) = ActivityInfo().apply {
            name = "Recorder"
            packageName = pkg
            exported = isExported
            applicationInfo = ApplicationInfo().apply { flags = appFlags }
        }
        val installed = activity("third.party", 0, true)
        val hidden = activity("private.camera", ApplicationInfo.FLAG_SYSTEM, false)
        assertNull(selectSystemCamera(listOf(installed, hidden), installed))
        val vendor = activity("system.camera", ApplicationInfo.FLAG_UPDATED_SYSTEM_APP, true)
        assertEquals(vendor.packageName, selectSystemCamera(listOf(installed, hidden, vendor), installed)?.packageName)
    }

    private fun removeOutput(uri: Uri) {
        if (context.contentResolver.openFileDescriptor(uri, "r")!!.use { it.statSize } > 0L) {
            deleteTestOutput(context.contentResolver, uri)
        } else {
            android.provider.DocumentsContract.deleteDocument(context.contentResolver, uri)
        }
    }

    private fun cameraShutter(packageName: String): UiObject2 {
        val selector = By.res(packageName, "shutter_button")
        val until = SystemClock.uptimeMillis() + 20_000
        while (SystemClock.uptimeMillis() < until) {
            device.findObject(selector)?.let { return it }
            val consent = device.findObject(By.res("com.android.permissioncontroller", "permission_allow_foreground_only_button"))
                ?: device.findObject(By.res("com.android.permissioncontroller", "permission_allow_button"))
            if (consent != null) consent.click() else SystemClock.sleep(150)
        }
        error("No system camera record button.")
    }

    private fun clickCameraControl(control: UiObject2) {
        // The AOSP camera lays part of its bottom bar behind three-button navigation.
        val bounds = control.visibleBounds
        device.click(bounds.centerX(), bounds.top + bounds.height() / 4)
    }

    private fun chooseDestination(title: String): Uri {
        click("All video tools")
        click(title)
        return pickOutput("MP4", "mp4")
    }

    private fun pickOutput(format: String, extension: String): Uri {
        click("Choose output $format…")
        val name = "Recorder-${UUID.randomUUID()}.$extension"
        requireNotNull(device.wait(Until.findObject(By.clazz("android.widget.EditText")), 10_000)).text = name
        requireNotNull(device.wait(Until.findObject(By.res("android", "button1")), 8_000)).click()
        awaitText("Destination · $name")
        return context.contentResolver.persistedUriPermissions.map { it.uri }.first { uri ->
            uri.lastPathSegment?.endsWith(name) == true || runCatching {
                context.contentResolver.query(uri, arrayOf(android.provider.OpenableColumns.DISPLAY_NAME), null, null, null)
                    ?.use { it.moveToFirst() && it.getString(0) == name } == true
            }.getOrDefault(false)
        }
    }

    private fun approveScreenShare() {
        val choice = device.wait(Until.findObject(By.text(Pattern.compile(".*(single app|one app).*", Pattern.CASE_INSENSITIVE))), 3_000)
        if (choice != null) {
            choice.click()
            requireNotNull(device.wait(Until.findObject(By.text(Pattern.compile(".*entire screen.*", Pattern.CASE_INSENSITIVE))), 4_000)).click()
        }
        val ok = device.wait(Until.findObject(By.res("android", "button1")), 5_000)
            ?: device.wait(Until.findObject(By.text(Pattern.compile("Start now|Share|Start recording|Start", Pattern.CASE_INSENSITIVE))), 4_000)
        requireNotNull(ok) { "Projection consent prompt missing." }.click()
    }

    private fun waitForRecord(uri: Uri, terminal: String) {
        val record = runBlocking { withTimeout(25_000) {
            (context.applicationContext as ToolboxApplication).jobs.history.first { rows ->
                rows.any { it.output == uri.toString() && it.status in setOf("succeeded", "failed", "cancelled") }
            }
                .first { it.output == uri.toString() }
        } }
        assertEquals(record.error, terminal, record.status)
    }

    private fun verifyVideo(uri: Uri, silent: Boolean) {
        val extractor = MediaExtractor()
        try {
            context.contentResolver.openFileDescriptor(uri, "r")!!.use { extractor.setDataSource(it.fileDescriptor) }
            val formats = (0 until extractor.trackCount).map { extractor.getTrackFormat(it) }
            val index = formats.indexOfFirst { it.getString(MediaFormat.KEY_MIME)?.startsWith("video/") == true }
            assertTrue(index >= 0)
            if (silent) {
                assertEquals("video/avc", formats[index].getString(MediaFormat.KEY_MIME))
                assertEquals(1, formats.size)
            }
            assertTrue(formats[index].getLong(MediaFormat.KEY_DURATION) > 0)
            extractor.selectTrack(index)
            assertTrue(extractor.sampleTime >= 0 && extractor.advance())
        } finally { extractor.release() }
    }

    private fun click(text: String) {
        compose.onNode(page).performScrollToNode(hasText(text))
        compose.onNodeWithText(text).performClick()
    }

    private fun awaitText(text: String) {
        compose.waitUntil(15_000) { runCatching {
            compose.onNode(page).performScrollToNode(hasText(text))
            compose.onNodeWithText(text).fetchSemanticsNode()
        }.isSuccess }
    }
}
