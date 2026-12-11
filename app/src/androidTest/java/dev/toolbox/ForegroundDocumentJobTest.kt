package dev.toolbox

import android.Manifest
import android.app.Activity
import android.content.ContentValues
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.provider.DocumentsContract
import android.provider.MediaStore
import androidx.activity.result.ActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.filters.SdkSuppress
import androidx.test.platform.app.InstrumentationRegistry
import androidx.test.uiautomator.By
import androidx.test.uiautomator.UiDevice
import androidx.test.uiautomator.Until
import dev.toolbox.ui.DocumentPicker
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import java.util.UUID
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.TimeUnit
import java.util.regex.Pattern

@RunWith(AndroidJUnit4::class)
@SdkSuppress(minSdkVersion = 29)
class ForegroundDocumentJobTest {
    @Test fun systemPickersGrantAccessAndServiceProducesReadableJpeg() {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val context = instrumentation.targetContext
        val resolver = context.contentResolver
        if (Build.VERSION.SDK_INT >= 33 &&
            context.checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
        ) instrumentation.uiAutomation.grantRuntimePermission(context.packageName, Manifest.permission.POST_NOTIFICATIONS)

        val folder = Environment.DIRECTORY_DOWNLOADS + "/ToolboxTests"
        val suffix = UUID.randomUUID().toString().take(8)
        val sourceName = "input-$suffix.png"
        val destinationName = "output-$suffix.jpg"
        val initialFolder = DocumentsContract.buildDocumentUri("com.android.externalstorage.documents", "primary:$folder")
        val store = MediaStore.Downloads.getContentUri(MediaStore.VOLUME_EXTERNAL_PRIMARY)
        val source = requireNotNull(resolver.insert(store, ContentValues().apply {
            put(MediaStore.MediaColumns.DISPLAY_NAME, sourceName)
            put(MediaStore.MediaColumns.RELATIVE_PATH, "$folder/")
            put(MediaStore.MediaColumns.MIME_TYPE, "image/png")
            put(MediaStore.MediaColumns.IS_PENDING, 1)
        }))
        var output: Uri? = null
        try {
            val bitmap = Bitmap.createBitmap(7, 5, Bitmap.Config.ARGB_8888)
            try {
                bitmap.eraseColor(android.graphics.Color.BLUE)
                requireNotNull(resolver.openOutputStream(source)).use { assertTrue(bitmap.compress(Bitmap.CompressFormat.PNG, 100, it)) }
            } finally { bitmap.recycle() }
            resolver.update(source, ContentValues().apply { put(MediaStore.MediaColumns.IS_PENDING, 0) }, null, null)

            ActivityScenario.launch(MainActivity::class.java).use { scenario ->
                val device = UiDevice.getInstance(instrumentation)
                val open = DocumentPicker(create = false).createIntent(context, "image")
                    .putExtra(DocumentsContract.EXTRA_INITIAL_URI, initialFolder)
                val selected = pick(scenario, open) {
                    // The system picker's thumbnail grid can hide filenames for images.
                    device.wait(Until.findObject(By.res(Pattern.compile(".*:id/sub_menu_list"))), 5_000)?.click()
                    requireNotNull(device.wait(Until.findObject(By.text(sourceName)), 20_000)) {
                        "Input fixture was missing in the system document picker."
                    }.click()
                }
                val create = DocumentPicker(create = true).createIntent(context, "image")
                    .putExtra(DocumentsContract.EXTRA_INITIAL_URI, initialFolder)
                    .putExtra(Intent.EXTRA_TITLE, destinationName)
                val created = pick(scenario, create) {
                    requireNotNull(device.wait(Until.findObject(By.res("android", "button1")), 20_000)) {
                        "The document picker's Save button was unavailable."
                    }.click()
                }
                val input = requireNotNull(selected.data)
                val destination = requireNotNull(created.data)
                output = destination
                instrumentation.waitForIdleSync()
                val repository = (context.applicationContext as ToolboxApplication).jobs
                runBlocking {
                    repository.persist(input, selected.flags and Intent.FLAG_GRANT_READ_URI_PERMISSION)
                    repository.persist(destination, created.flags and
                        (Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION))
                    assertTrue(resolver.persistedUriPermissions.any { it.uri == input && it.isReadPermission })
                    assertTrue(resolver.persistedUriPermissions.any { it.uri == destination && it.isWritePermission })
                    val id = repository.enqueue("image", listOf(input), destination, 75)
                    val terminal = withTimeout(45_000) {
                        repository.history.first { rows -> rows.any {
                            it.id == id && it.status in setOf("succeeded", "failed", "cancelled")
                        } }.first { it.id == id }
                    }
                    assertEquals(terminal.error, "succeeded", terminal.status)
                    assertEquals(100, terminal.progress)
                }
                val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
                requireNotNull(resolver.openInputStream(destination)).use { BitmapFactory.decodeStream(it, null, bounds) }
                assertEquals("image/jpeg", bounds.outMimeType)
                assertEquals(7, bounds.outWidth)
                assertEquals(5, bounds.outHeight)
                requireNotNull(device.wait(Until.findObject(By.text("History")), 10_000)).click()
                assertTrue(
                    "History should show the provider's output filename.",
                    device.wait(Until.hasObject(By.text("Destination · $destinationName")), 10_000),
                )
            }
        } finally {
            output?.let { deleteTestOutput(resolver, it) }
            resolver.delete(source, null, null)
        }
    }

    private fun pick(scenario: ActivityScenario<MainActivity>, intent: Intent, select: () -> Unit): Intent {
        val results = LinkedBlockingQueue<ActivityResult>()
        scenario.onActivity { activity ->
            activity.activityResultRegistry.register(UUID.randomUUID().toString(), ActivityResultContracts.StartActivityForResult()) {
                results.offer(it)
            }.launch(intent)
        }
        select()
        val result = results.poll(25, TimeUnit.SECONDS)
        assertNotNull("The system document picker did not return.", result)
        assertEquals(Activity.RESULT_OK, requireNotNull(result).resultCode)
        return requireNotNull(result.data)
    }
}
