package dev.toolbox

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.media.ExifInterface
import android.net.Uri
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.assertIsOn
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.test.performTextReplacement
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.filters.SdkSuppress
import dev.toolbox.core.processing.ImageOperation
import java.io.File
import java.util.UUID
import java.util.zip.ZipInputStream
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
@SdkSuppress(minSdkVersion = 29)
class ImageSizeWorkflowTest : DocumentWorkflowFixture() {
    private fun png(name: String, width: Int, height: Int) = fixture(name, "image/png") { stream ->
        val bitmap = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
        try { assertTrue(bitmap.compress(Bitmap.CompressFormat.PNG, 100, stream)) }
        finally { bitmap.recycle() }
    }

    private fun checkField(label: String, expected: String) {
        val field = hasSetTextAction() and hasText(label)
        compose.onNode(page).performScrollToNode(field)
        compose.waitUntil(10_000) { compose.onAllNodes(field and hasText(expected)).fetchSemanticsNodes().size == 1 }
    }

    private fun exercise(operation: ImageOperation) {
        val token = UUID.randomUUID().toString().take(8)
        val firstName = "Wide-$token.png"
        val secondName = "Tall-$token.png"
        val sources = mutableListOf<Uri>()
        var output: Uri? = null
        try {
            sources += png(firstName, 96, 48)
            sources += png(secondName, 54, 80)
            val single = operation == ImageOperation.RESIZE
            choose("All image tools", operation.title, if (single) "Choose image" else "Choose images", firstName)
            checkField("Width (px)", "96")
            checkField("Height (px)", "48")
            if (single) {
                click("Lock aspect ratio")
                val width = hasSetTextAction() and hasText("Width (px)")
                compose.onNode(page).performScrollToNode(width)
                compose.onNode(width).performTextReplacement("72")
            } else if (operation == ImageOperation.BATCH) {
                compose.onNode(hasSetTextAction() and hasText("Height (px)")).performTextReplacement("40")
                checkField("Width (px)", "80")
            }
            click(if (single) "Replace image" else "Add images")
            selectFromDownloads(device, secondName)
            compose.waitUntil(15_000) { compose.onAllNodes(hasText(secondName)).fetchSemanticsNodes().isNotEmpty() }
            if (!single) {
                checkField("Width (px)", if (operation == ImageOperation.BATCH) "80" else "96")
                val move = hasContentDescription("Move $secondName earlier")
                compose.onNode(page).performScrollToNode(move)
                compose.onNode(move).performClick()
            }
            val batch = operation == ImageOperation.BATCH
            val expectedWidth = if (batch) 27 else if (single) 72 else 54
            val expectedHeight = if (batch) 40 else 80
            checkField("Width (px)", expectedWidth.toString())
            checkField("Height (px)", expectedHeight.toString())
            compose.activityRule.scenario.recreate()
            checkField("Width (px)", expectedWidth.toString())
            checkField("Height (px)", expectedHeight.toString())

            val ext = if (batch) "zip" else "png"
            output = Uri.parse(save(if (batch) "Save ZIP…" else "Save PNG…", "Sized-$token.$ext", operation.kind).output)
            resolver.openInputStream(output)!!.use { source ->
                val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
                if (batch) {
                    ZipInputStream(source).use { zip ->
                        repeat(2) {
                            assertNotNull(zip.nextEntry)
                            BitmapFactory.decodeStream(zip, null, bounds)
                            assertEquals(expectedWidth, bounds.outWidth)
                            assertEquals(expectedHeight, bounds.outHeight)
                        }
                    }
                } else {
                    BitmapFactory.decodeStream(source, null, bounds)
                    assertEquals(if (single) expectedWidth else expectedWidth * 2, bounds.outWidth)
                    assertEquals(80, bounds.outHeight)
                }
            }
        } finally {
            output?.let { deleteTestOutput(resolver, it) }
            sources.forEach { resolver.delete(it, null, null) }
        }
    }

    @Test fun resizePreservesEditedWidthAndRefreshesHeightForReplacement() = exercise(ImageOperation.RESIZE)
    @Test fun batchResizeUsesFirstImageInCurrentOrder() = exercise(ImageOperation.BATCH)
    @Test fun contactSheetUsesFirstImageInCurrentOrder() = exercise(ImageOperation.CONTACT_SHEET)

    @Test fun resizeLinksBothSidesUsingTheOrientedSourceAndExportsThePreviewedSize() {
        val token = UUID.randomUUID().toString().take(8)
        val name = "Oriented-$token.jpg"
        val file = File.createTempFile("rotated", ".jpg", context.cacheDir)
        val sources = mutableListOf<Uri>()
        var output: Uri? = null
        fun edit(label: String, value: String) {
            val field = hasSetTextAction() and hasText(label)
            compose.onNode(page).performScrollToNode(field)
            compose.onNode(field).performTextReplacement(value)
        }
        try {
            val bitmap = Bitmap.createBitmap(120, 80, Bitmap.Config.ARGB_8888)
            try { file.outputStream().use { assertTrue(bitmap.compress(Bitmap.CompressFormat.JPEG, 90, it)) } }
            finally { bitmap.recycle() }
            ExifInterface(file.path).apply {
                setAttribute(ExifInterface.TAG_ORIENTATION, "6")
                saveAttributes()
            }
            sources += fixture(name, "image/jpeg") { to -> file.inputStream().use { it.copyTo(to) } }
            val other = "Wide-$token.png"
            sources += png(other, 96, 48)
            choose("All image tools", ImageOperation.RESIZE.title, "Choose image", name)
            checkField("Width (px)", "80")
            checkField("Height (px)", "120")
            val lock = hasText("Lock aspect ratio")
            compose.onNode(page).performScrollToNode(lock)
            compose.onNode(lock).assertIsOn()
            edit("Width (px)", "60")
            checkField("Height (px)", "90")
            edit("Width (px)", "")
            saveButton("Save PNG…").assertIsNotEnabled()
            edit("Height (px)", "45")
            checkField("Width (px)", "30")
            click("Replace image")
            selectFromDownloads(device, other)
            checkField("Width (px)", "90")
            compose.activityRule.scenario.recreate()
            checkField("Height (px)", "45")
            checkField("Width (px)", "90")
            click("Lock aspect ratio")
            edit("Width (px)", "70")
            checkField("Height (px)", "45")
            click("Lock aspect ratio")
            checkField("Height (px)", "35")
            output = Uri.parse(save("Save PNG…", "Aspect-$token.png", ImageOperation.RESIZE.kind).output)
            resolver.openInputStream(output)!!.use {
                val size = BitmapFactory.Options().apply { inJustDecodeBounds = true }
                BitmapFactory.decodeStream(it, null, size)
                assertEquals(70, size.outWidth)
                assertEquals(35, size.outHeight)
            }
        } finally {
            file.delete()
            output?.let { deleteTestOutput(resolver, it) }
            sources.forEach { resolver.delete(it, null, null) }
        }
    }
}
