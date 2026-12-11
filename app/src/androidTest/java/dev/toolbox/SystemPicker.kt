package dev.toolbox

import android.os.SystemClock
import android.content.ContentResolver
import android.database.ContentObserver
import android.net.Uri
import android.provider.DocumentsContract
import java.util.concurrent.atomic.AtomicLong
import androidx.test.uiautomator.By
import androidx.test.uiautomator.BySelector
import androidx.test.uiautomator.StaleObjectException
import androidx.test.uiautomator.UiDevice
import androidx.test.uiautomator.Until
import java.util.regex.Pattern

internal fun selectFromDownloads(device: UiDevice, filename: String) {
    val listView = By.res(Pattern.compile(".*:id/sub_menu_list"))
    clickPickerItem(device, listView, 1_500)
    if (clickPickerItem(device, By.text(filename), 2_000)) return
    check(clickPickerItem(device, By.desc("Show roots"), 8_000)) {
        "The system picker's storage drawer is unavailable."
    }
    check(clickPickerItem(device, By.text("Downloads"), 8_000)) { "Downloads was missing in the storage drawer." }
    clickPickerItem(device, listView, 1_000)
    check(clickPickerItem(device, By.text(filename), 12_000)) {
        "The local test fixture was missing in Downloads."
    }
}

internal fun saveFromPicker(device: UiDevice, filename: String) {
    val field = By.pkg(Pattern.compile(".*[.]documentsui")).clazz("android.widget.EditText")
    val deadline = SystemClock.uptimeMillis() + 15_000
    while (SystemClock.uptimeMillis() < deadline) {
        device.waitForIdle(350)
        try {
            val editor = device.wait(Until.findObject(field), 500) ?: continue
            editor.text = filename
            if (device.findObject(field)?.text == filename) {
                check(clickPickerItem(device, By.res("android", "button1"), 10_000)) { "Save action is unavailable." }
                return
            }
        } catch (_: StaleObjectException) {
            // DocumentsUI replaces the filename control while its initial folder loads.
        }
    }
    error("The file picker did not accept the output filename.")
}

internal fun deleteTestOutput(resolver: ContentResolver, uri: Uri) {
    if (uri.authority == "com.android.providers.downloads.documents") {
        // Downloads publishes size and timestamp asynchronously after closing the writer.
        // Immediate deletion can remove its MediaStore row while that callback is running.
        val changed = AtomicLong(SystemClock.uptimeMillis())
        val observer = object : ContentObserver(null) {
            override fun onChange(selfChange: Boolean) { changed.set(SystemClock.uptimeMillis()) }
        }
        resolver.registerContentObserver(uri, false, observer)
        try {
            val columns = arrayOf(DocumentsContract.Document.COLUMN_SIZE, DocumentsContract.Document.COLUMN_LAST_MODIFIED)
            val deadline = SystemClock.uptimeMillis() + 12_000
            var previous: Pair<Long, Long>? = null
            while (true) {
                val metadata = resolver.query(uri, columns, null, null, null)?.use {
                    if (it.moveToFirst()) it.getLong(0) to it.getLong(1) else null
                } ?: return
                val now = SystemClock.uptimeMillis()
                if (metadata != previous) {
                    changed.set(now)
                    previous = metadata
                }
                if (metadata.first > 0 && now - changed.get() >= 1_000) break
                check(now < deadline) { "Downloads did not finish publishing the test output." }
                SystemClock.sleep(75)
            }
        } finally {
            resolver.unregisterContentObserver(observer)
        }
    }
    check(DocumentsContract.deleteDocument(resolver, uri)) { "Could not delete the generated test document." }
}

internal fun clickPickerItem(device: UiDevice, selector: BySelector, timeout: Long): Boolean {
    val deadline = SystemClock.uptimeMillis() + timeout
    do {
        device.waitForIdle(350)
        val item = device.wait(Until.findObject(selector), 350) ?: continue
        try {
            item.click()
            device.waitForIdle(750)
            return true
        } catch (_: StaleObjectException) {
            // DocumentsUI replaces the drawer and file list nodes as its roots load.
        }
    } while (SystemClock.uptimeMillis() < deadline)
    return false
}
