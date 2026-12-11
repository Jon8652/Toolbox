package dev.toolbox

import android.Manifest
import android.content.pm.PackageManager
import android.graphics.BitmapFactory
import android.net.Uri
import android.os.Build
import androidx.compose.ui.test.click
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.isEnabled
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.test.performTextReplacement
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.uiautomator.By
import com.tom_roush.pdfbox.android.PDFBoxResourceLoader
import com.tom_roush.pdfbox.pdmodel.PDDocument
import com.tom_roush.pdfbox.text.PDFTextStripper
import dev.toolbox.core.processing.ConvertOperation
import dev.toolbox.core.processing.PdfOperation
import java.util.UUID
import java.util.regex.Pattern
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class PickerPdfWorkflowTest : DocumentWorkflowFixture() {
    private val authority = "dev.toolbox.test.offline.documents"
    private val token = UUID.randomUUID().toString().take(8)

    @Before fun enableProgressNotifications() {
        if (Build.VERSION.SDK_INT >= 33 && context.checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED) {
            instrumentation.uiAutomation.grantRuntimePermission(context.packageName, Manifest.permission.POST_NOTIFICATIONS)
        }
    }

    private fun pick(button: String, file: String): Uri {
        click(button)
        val listView = By.res(Pattern.compile(".*:id/sub_menu_list"))
        clickPickerItem(device, listView, 1_500)
        // DocumentsUI often reopens the last root. Its toolbar title can also appear in the drawer.
        if (!clickPickerItem(device, By.text(file), 1_500)) {
            check(clickPickerItem(device, By.desc("Show roots"), 10_000)) { "Missing file picker drawer." }
            val root = By.text("Toolbox test files").hasAncestor(By.res(Pattern.compile(".*:id/roots_list")))
            check(clickPickerItem(device, root, 2_000) || clickPickerItem(device, By.text("Toolbox test files"), 6_000)) { "Missing test provider root." }
            clickPickerItem(device, listView, 1_500)
            check(clickPickerItem(device, By.text(file), 10_000)) { "Missing provider document $file." }
        }
        compose.waitUntil(15_000) { compose.onAllNodes(hasText(file)).fetchSemanticsNodes().isNotEmpty() }
        return resolver.persistedUriPermissions.first { permission ->
            permission.isReadPermission && permission.uri.authority == authority && permission.uri.lastPathSegment == file
        }.uri
    }

    private fun field(label: String, value: String) {
        val match = hasSetTextAction() and hasText(label)
        compose.onNode(page).performScrollToNode(match)
        compose.onNode(match).performTextReplacement(value)
    }

    @Test fun compressesAnImageReturnedByAnotherLocalDocumentsProvider() {
        click("Compress image")
        pick("Choose image", "Picker-sample.png")
        val output = Uri.parse(save("Save compressed JPEG…", "Image-$token.jpg", "image").output)
        try {
            val info = BitmapFactory.Options().also { it.inJustDecodeBounds = true }
            resolver.openInputStream(output)!!.use { BitmapFactory.decodeStream(it, null, info) }
            assertEquals("image/jpeg", info.outMimeType)
            assertEquals(48, info.outWidth)
            assertEquals(32, info.outHeight)
        } finally { deleteTestOutput(resolver, output) }
    }

    @Test fun editsSelectedPdfTextAndPreservesTheOriginalFromThePicker() {
        click("All PDF tools")
        click(PdfOperation.EDIT_TEXT.title)
        val source = pick("Choose PDF", "Picker-sample.pdf")
        click("Find and replace")
        field("Find text", "draft")
        field("Replacement text", "final")
        val output = Uri.parse(save("Save PDF…", "Edit-$token.pdf", PdfOperation.EDIT_TEXT.kind).output)
        try {
            PDFBoxResourceLoader.init(context)
            fun readText(uri: Uri): String = resolver.openInputStream(uri)!!.use { stream ->
                PDDocument.load(stream).use { PDFTextStripper().getText(it).trim() }
            }
            assertEquals("Project final", readText(output))
            assertEquals("Project draft", readText(source))
        } finally { deleteTestOutput(resolver, output) }
    }

    @Test fun tapsExistingTextPreviewsThenSavesTheEditedCopy() {
        click("All PDF tools")
        click(PdfOperation.EDIT_TEXT.title)
        pick("Choose PDF", "Picker-sample.pdf")
        click("Edit on page…")
        val pageImage = hasContentDescription("Editable PDF page 1")
        compose.waitUntil(20_000) { compose.onAllNodes(pageImage).fetchSemanticsNodes().isNotEmpty() }
        compose.onNode(pageImage).performTouchInput { click(percentOffset(.17f, .39f)) }
        val selected = hasSetTextAction() and hasText("Selected text")
        compose.onNode(selected).performTextReplacement("Project reviewed")
        compose.waitUntil(20_000) {
            compose.onAllNodes(hasText("Done") and isEnabled()).fetchSemanticsNodes().isNotEmpty()
        }
        compose.onNodeWithText("Done").performClick()
        val output = Uri.parse(save("Save PDF…", "Tapped-$token.pdf", PdfOperation.EDIT_TEXT.kind).output)
        try {
            PDFBoxResourceLoader.init(context)
            val text = resolver.openInputStream(output)!!.use { stream ->
                PDDocument.load(stream).use { PDFTextStripper().getText(it).trim() }
            }
            assertEquals("Project reviewed", text)
        } finally { deleteTestOutput(resolver, output) }
    }

    @Test fun exportsSelectedPdfAsUtf8MarkdownFromThePdfCatalog() {
        click("All PDF tools")
        click(ConvertOperation.PDF_MARKDOWN.title)
        pick("Choose files…", "Picker-sample.pdf")
        val output = Uri.parse(save("Save as…", "Markdown-$token.md", ConvertOperation.PDF_MARKDOWN.kind).output)
        try {
            val text = resolver.openInputStream(output)!!.bufferedReader(Charsets.UTF_8).use { it.readText() }
            assertTrue(text, text.startsWith("## Page 1\n"))
            assertTrue(text, "Project draft" in text)
        } finally { deleteTestOutput(resolver, output) }
    }
}
