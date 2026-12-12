package dev.toolbox

import android.Manifest
import android.content.pm.ActivityInfo
import android.content.pm.PackageManager
import android.content.res.Configuration
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Color
import android.graphics.pdf.LoadParams
import android.graphics.pdf.PdfDocument
import android.graphics.pdf.PdfRenderer
import android.net.Uri
import android.os.Build
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.click
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.graphics.toPixelMap
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.test.performTextReplacement
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.performSemanticsAction
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.swipe
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.geometry.Offset
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.filters.SdkSuppress
import dev.toolbox.core.processing.ImageOperation
import dev.toolbox.core.processing.PdfOperation
import dev.toolbox.core.processing.TextOperation
import dev.toolbox.core.processing.TEXT_INPUT_LIMIT
import dev.toolbox.feature.text.TableData
import java.util.UUID
import kotlinx.coroutines.flow.first
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
@SdkSuppress(minSdkVersion = 29)
class AdvancedToolWorkflowTest : DocumentWorkflowFixture() {

    @Test
    @SdkSuppress(minSdkVersion = 35)
    fun protectionRequiresMatchingPasswordsAndReentryAfterRecreation() {
        val token = UUID.randomUUID().toString().take(8)
        val name = "Protect-$token.pdf"
        val source = fixture(name, "application/pdf") { stream ->
            val document = PdfDocument()
            try {
                document.finishPage(document.startPage(PdfDocument.PageInfo.Builder(80, 90, 1).create()))
                document.writeTo(stream)
            } finally { document.close() }
        }
        var output: Uri? = null
        try {
            choose("All PDF tools", PdfOperation.PROTECT.title, "Choose PDF", name)
            val secret = "Local-$token"
            passwords(secret, "Different-$token")
            saveButton("Save PDF…").assertIsNotEnabled()
            passwords(secret, secret)
            saveButton("Save PDF…").assertIsEnabled()
            compose.activityRule.scenario.recreate()
            saveButton("Save PDF…").assertIsNotEnabled()
            passwords(secret, secret)
            val record = save("Save PDF…", "Locked-$token.pdf", PdfOperation.PROTECT.kind)
            output = Uri.parse(record.output)
            assertFalse(record.toString().contains(secret))
            val ciphertext = requireNotNull(resolver.openInputStream(output)).use { it.readBytes() }
            assertTrue(ciphertext.toString(Charsets.ISO_8859_1).contains("/Encrypt"))
            val file = requireNotNull(resolver.openFileDescriptor(output, "r"))
            file.use {
                val renderer = PdfRenderer(file, LoadParams.Builder().setPassword(secret).build())
                try { assertEquals(1, renderer.pageCount) } finally { renderer.close() }
            }
        } finally {
            output?.let { deleteTestOutput(resolver, it) }
            resolver.delete(source, null, null)
        }
    }

    @Test
    fun convertImageSavesTypedWebpAndDisplaysItsFilename() {
        val token = UUID.randomUUID().toString().take(8)
        val name = "Source-$token.png"
        val source = fixture(name, "image/png") { stream ->
            val bitmap = Bitmap.createBitmap(13, 9, Bitmap.Config.ARGB_8888)
            try {
                bitmap.eraseColor(android.graphics.Color.BLUE)
                assertTrue(bitmap.compress(Bitmap.CompressFormat.PNG, 100, stream))
            } finally { bitmap.recycle() }
        }
        var output: Uri? = null
        try {
            choose("All image tools", ImageOperation.CONVERT.title, "Choose image", name)
            click("WebP")
            val outputName = "Converted-$token.webp"
            val record = save("Save WEBP…", outputName, ImageOperation.CONVERT.kind)
            output = Uri.parse(record.output)
            val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            requireNotNull(resolver.openInputStream(output)).use { BitmapFactory.decodeStream(it, null, bounds) }
            assertEquals("image/webp", bounds.outMimeType)
            assertEquals(13, bounds.outWidth)
            assertEquals(9, bounds.outHeight)
            compose.waitUntil(15_000) { compose.onAllNodes(hasText("Destination · $outputName")).fetchSemanticsNodes().isNotEmpty() }
        } finally {
            output?.let { deleteTestOutput(resolver, it) }
            resolver.delete(source, null, null)
        }
    }

    @Test
    fun dedupImportsUtf8BomAndSavesTheEditedResultAfterRotation() {
        val token = UUID.randomUUID().toString().take(8)
        val name = "Duplicates-$token.txt"
        val imported = "Café\n東京\nCafé\n"
        val expected = "Café\n東京\nDelta\n"
        val originalBytes = ("\uFEFF" + imported).toByteArray(Charsets.UTF_8)
        val source = fixture(name, "text/plain") { it.write(originalBytes) }
        var output: Uri? = null
        var previousOrientation = ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED
        val initial = compose.activity.resources.configuration.orientation
        try {
            if (Build.VERSION.SDK_INT >= 33 && context.checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED) {
                instrumentation.uiAutomation.grantRuntimePermission(context.packageName, Manifest.permission.POST_NOTIFICATIONS)
            }
            click("All text tools")
            click(TextOperation.DEDUP.title)
            click("Open UTF-8 file…")
            selectFromDownloads(device, name)
            val editor = hasSetTextAction() and hasText(imported)
            compose.waitUntil(15_000) { compose.onAllNodes(editor).fetchSemanticsNodes().isNotEmpty() }
            compose.onNode(editor).performTextReplacement(imported + "Delta\n東京\n")
            click("Run tool")
            val result = hasText(expected)
            fun awaitResult() {
                compose.waitUntil(15_000) {
                    runCatching { compose.onNode(page).performScrollToNode(result) }.isSuccess &&
                        compose.onAllNodes(result).fetchSemanticsNodes().isNotEmpty()
                }
            }
            awaitResult()
            val landscape = initial != Configuration.ORIENTATION_LANDSCAPE
            val target = if (landscape) Configuration.ORIENTATION_LANDSCAPE else Configuration.ORIENTATION_PORTRAIT
            compose.activityRule.scenario.onActivity {
                previousOrientation = it.requestedOrientation
                it.requestedOrientation = if (landscape) ActivityInfo.SCREEN_ORIENTATION_LANDSCAPE else ActivityInfo.SCREEN_ORIENTATION_PORTRAIT
            }
            compose.waitUntil(15_000) { compose.activity.resources.configuration.orientation == target }
            awaitResult()
            val record = save("Save result…", "Deduplicated-$token.txt", TextOperation.DEDUP.kind)
            output = Uri.parse(record.output)
            org.junit.Assert.assertArrayEquals(expected.toByteArray(Charsets.UTF_8),
                requireNotNull(resolver.openInputStream(output)).use { it.readBytes() })
            org.junit.Assert.assertArrayEquals(originalBytes, requireNotNull(resolver.openInputStream(source)).use { it.readBytes() })
        } finally {
            try {
                compose.activityRule.scenario.onActivity {
                    it.requestedOrientation = if (initial == Configuration.ORIENTATION_LANDSCAPE)
                        ActivityInfo.SCREEN_ORIENTATION_LANDSCAPE else ActivityInfo.SCREEN_ORIENTATION_PORTRAIT
                }
                compose.waitUntil(15_000) { compose.activity.resources.configuration.orientation == initial }
            } finally {
                compose.activityRule.scenario.onActivity { it.requestedOrientation = previousOrientation }
                output?.let { deleteTestOutput(resolver, it) }
                resolver.delete(source, null, null)
            }
        }
    }

    @Test fun filesIncludesAcceptedEditorImportsWithoutAnExportAndExcludesRejectedFiles() {
        val token = UUID.randomUUID().toString().take(8)
        val name = "Import-$token.txt"
        val rejected = "Oversized-$token.txt"
        val unrelated = "Sibling-$token.txt"
        val sources = mutableListOf<Uri>()
        try {
            sources += fixture(name, "text/plain") { it.write("Edited locally".toByteArray()) }
            sources += fixture(rejected, "text/plain") { it.write(ByteArray(4 * TEXT_INPUT_LIMIT + 1)) }
            sources += fixture(unrelated, "text/plain") { it.write("Unselected".toByteArray()) }
            click("All text tools")
            click(TextOperation.DEDUP.title)
            click("Open UTF-8 file…")
            selectFromDownloads(device, rejected)
            compose.waitUntil(15_000) {
                runCatching { compose.onNode(page).performScrollToNode(hasText("Text imports are limited to 512 KiB.")) }.isSuccess
            }
            click("Open UTF-8 file…")
            selectFromDownloads(device, name)
            compose.waitUntil(15_000) { compose.onAllNodes(hasSetTextAction() and hasText("Edited locally")).fetchSemanticsNodes().isNotEmpty() }
            compose.onNodeWithText("Tools").performClick()
            click("Files")
            click("Files used by Toolbox")
            val search = hasSetTextAction() and hasText("Search file names")
            compose.onNode(search).performTextReplacement(name)
            click("Sources")
            compose.waitUntil(15_000) {
                runCatching { compose.onNode(page).performScrollToNode(hasText(name)) }.isSuccess
            }
            click("Outputs")
            compose.waitUntil(8_000) { compose.onAllNodesWithText("No matching files.").fetchSemanticsNodes().isNotEmpty() }
            click("All")
            for (excluded in listOf(rejected, unrelated)) {
                compose.onNode(page).performScrollToNode(search)
                compose.onNode(search).performTextReplacement(excluded)
                compose.waitUntil(8_000) { compose.onAllNodesWithText("No matching files.").fetchSemanticsNodes().isNotEmpty() }
            }
        } finally { sources.forEach { resolver.delete(it, null, null) } }
    }

    @Test fun csvFromTheEditorExportsAsAnActualWorkbookThroughSaf() {
        if (Build.VERSION.SDK_INT >= 33 && context.checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED) {
            instrumentation.uiAutomation.grantRuntimePermission(context.packageName, Manifest.permission.POST_NOTIFICATIONS)
        }
        click("All text tools")
        click(TextOperation.TABLE.title)
        click("CSV to TSV")
        compose.onNodeWithText("CSV to XLSX").performClick()
        compose.onNode(page).performScrollToNode(hasSetTextAction())
        compose.onNode(hasSetTextAction()).performTextReplacement("heading,value\n東京,\"a,b\"")
        click("Run tool")
        val record = save("Save result…", "Cells-${UUID.randomUUID()}.xlsx", TextOperation.TABLE.kind)
        val output = Uri.parse(record.output)
        try {
            val bytes = requireNotNull(resolver.openInputStream(output)).use { it.readBytes() }
            assertEquals(listOf(listOf("heading", "value"), listOf("東京", "a,b")),
                TableData.previewCells(TableData.importWorkbook(bytes)))
            assertEquals("[]", record.inputsJson)
            assertFalse(record.toString().contains("東京"))
        } finally { deleteTestOutput(resolver, output) }
    }

    @Test fun subtitleCueEditorSavesWebVttThroughSaf() {
        if (Build.VERSION.SDK_INT >= 33 && context.checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED) {
            instrumentation.uiAutomation.grantRuntimePermission(context.packageName, Manifest.permission.POST_NOTIFICATIONS)
        }
        click("All video tools")
        click(TextOperation.SUBTITLES.title)
        click("SRT")
        compose.onNodeWithText("WebVTT").performClick()
        compose.onNode(page).performScrollToNode(hasText("Cue text"))
        compose.onNode(hasSetTextAction() and hasText("Cue text")).performTextReplacement("東京 & London")
        click("Add cue")
        click("Run tool")
        val record = save("Save result…", "Captions-${UUID.randomUUID()}.vtt", TextOperation.SUBTITLES.kind)
        val output = Uri.parse(record.output)
        try {
            val content = requireNotNull(resolver.openInputStream(output)).bufferedReader().use { it.readText() }
            assertEquals("WEBVTT\n\n00:00:00.000 --> 00:00:01.000\n東京 &amp; London\n", content)
            assertFalse(record.toString().contains("London"))
        } finally { deleteTestOutput(resolver, output) }
    }

    private fun passwords(first: String, second: String) {
        compose.onNode(page).performScrollToNode(hasSetTextAction())
        compose.onAllNodes(hasSetTextAction())[0].performTextReplacement(first)
        compose.onAllNodes(hasSetTextAction())[1].performTextReplacement(second)
    }

    @Test
    fun collagePreservesChosenOrderAndValidatesGridBeforeWritingPng() {
        val token = UUID.randomUUID().toString().take(8)
        val redName = "Red-$token.png"
        val blueName = "Blue-$token.png"
        val sources = mutableListOf<Uri>()
        var output: Uri? = null
        try {
            for ((name, color) in listOf(redName to Color.RED, blueName to Color.BLUE)) {
                sources += fixture(name, "image/png") { stream ->
                    val tile = Bitmap.createBitmap(96, 96, Bitmap.Config.ARGB_8888)
                    try {
                        val stripe = IntArray(96) { x ->
                            if (name == blueName) {
                                if (x < 48) Color.BLUE else Color.CYAN
                            } else if (x < 32) color else if (x < 64) Color.GREEN else Color.YELLOW
                        }
                        for (y in 0 until 96) tile.setPixels(stripe, 0, 96, 0, y, 96, 1)
                        assertTrue(tile.compress(Bitmap.CompressFormat.PNG, 100, stream))
                    } finally { tile.recycle() }
                }
            }
            choose("All image tools", ImageOperation.COLLAGE.title, "Choose images", redName)
            saveButton("Save PNG…").assertIsNotEnabled()
            click("Add images")
            selectFromDownloads(device, blueName)
            compose.waitUntil(15_000) { compose.onAllNodes(hasText(blueName)).fetchSemanticsNodes().isNotEmpty() }
            fun setTileSize() {
                for (label in listOf("Width (px)", "Height (px)")) {
                    val field = hasSetTextAction() and hasText(label)
                    compose.onNode(page).performScrollToNode(field)
                    compose.onNode(field).performTextReplacement("64")
                }
            }
            setTileSize()
            val zoom = hasContentDescription("Photo zoom")
            compose.onNode(page).performScrollToNode(zoom)
            compose.waitUntil(10_000) { runCatching { compose.onNode(zoom).assertIsEnabled() }.isSuccess }
            compose.onNode(zoom).performSemanticsAction(SemanticsActions.SetProgress) { it(3f) }
            val redTile = hasContentDescription("Frame $redName")
            compose.onNode(page).performScrollToNode(redTile)
            val preview = compose.onNode(redTile).performScrollTo()
            fun previewCenter(): Int = preview.captureToImage().toPixelMap().let { it[it.width / 2, it.height / 2].toArgb() }
            assertEquals(Color.GREEN, previewCenter())
            preview.performTouchInput {
                swipe(Offset(width * .05f, center.y), Offset(width * .95f, center.y), 500)
            }
            assertEquals(Color.RED, previewCenter())
            val blueTile = hasContentDescription("Frame $blueName")
            compose.onNode(page).performScrollToNode(blueTile)
            compose.onNode(blueTile).performClick()
            fun assertBlueTileCorner(expected: Int) {
                compose.onNode(page).performScrollToNode(blueTile)
                val pixels = compose.onNode(blueTile).performScrollTo().captureToImage().toPixelMap()
                val color = pixels[pixels.width * 3 / 4, pixels.height / 4].toArgb()
                // The active tile's Material interaction indication can tint the window capture.
                // The two possible stripe colors differ by 255 on green. Check the saved PNG exactly below.
                val difference = maxOf(kotlin.math.abs(Color.red(expected) - Color.red(color)),
                    kotlin.math.abs(Color.green(expected) - Color.green(color)),
                    kotlin.math.abs(Color.blue(expected) - Color.blue(color)))
                assertTrue("Expected preview ${expected.toUInt().toString(16)}, saw ${color.toUInt().toString(16)}", difference <= 32)
            }
            click("Rotate right")
            assertBlueTileCorner(Color.BLUE)
            click("Rotate left")
            assertBlueTileCorner(Color.CYAN)
            click("Rotate right")
            click("Reset framing")
            assertBlueTileCorner(Color.CYAN)
            click("Rotate right")
            val earlier = hasContentDescription("Move $blueName earlier")
            compose.onNode(page).performScrollToNode(earlier)
            compose.onNode(earlier).performClick()
            val columns = hasSetTextAction() and hasText("Columns")
            compose.onNode(page).performScrollToNode(columns)
            compose.onNode(columns).performTextReplacement("9")
            saveButton("Save PNG…").assertIsNotEnabled()
            compose.onNode(page).performScrollToNode(columns)
            compose.onNode(columns).performTextReplacement("2")
            setTileSize()
            compose.activityRule.scenario.recreate()
            val record = save("Save PNG…", "Grid-$token.png", ImageOperation.COLLAGE.kind)
            output = Uri.parse(record.output)
            val grid = requireNotNull(resolver.openInputStream(output)).use { requireNotNull(BitmapFactory.decodeStream(it)) }
            try {
                assertEquals(128, grid.width)
                assertEquals(64, grid.height)
                assertEquals(Color.BLUE, grid.getPixel(48,16))
                assertEquals(Color.CYAN, grid.getPixel(16,48))
                // Center framing shows green. The saved red band must follow its photo after reordering.
                assertEquals(Color.RED, grid.getPixel(96,32))
            } finally { grid.recycle() }
        } finally {
            output?.let { deleteTestOutput(resolver, it) }
            sources.forEach { resolver.delete(it, null, null) }
        }
    }

    @Test
    fun scanUsesFourTouchesOnTheSourceAndRestoresCorners() {
        val token = UUID.randomUUID().toString().take(8)
        val name = "Corners-$token.png"
        val source = fixture(name, "image/png") { stream ->
            val bitmap = Bitmap.createBitmap(100, 80, Bitmap.Config.ARGB_8888)
            try {
                bitmap.eraseColor(android.graphics.Color.BLUE)
                assertTrue(bitmap.compress(Bitmap.CompressFormat.PNG, 100, stream))
            } finally { bitmap.recycle() }
        }
        var output: Uri? = null
        try {
            choose("All image tools", ImageOperation.SCAN.title, "Choose image", name)
            val surface = hasContentDescription("Image selection surface")
            val corners = listOf(.2f to .25f, .8f to .25f, .8f to .75f, .2f to .75f)
            compose.onNode(page).performScrollToNode(hasText("Image preview"))
            compose.waitUntil(15_000) { compose.onAllNodes(surface).fetchSemanticsNodes().isNotEmpty() }
            saveButton("Save PNG…").assertIsNotEnabled()
            for ((x, y) in corners) {
                compose.onNode(page).performScrollToNode(surface)
                compose.onNode(surface).performTouchInput { click(percentOffset(x, y)) }
            }
            saveButton("Save PNG…").assertIsEnabled()
            compose.activityRule.scenario.recreate()
            val record = save("Save PNG…", "Scan-$token.png", ImageOperation.SCAN.kind)
            output = Uri.parse(record.output)
            val image = requireNotNull(resolver.openInputStream(output)).use { requireNotNull(BitmapFactory.decodeStream(it)) }
            try {
                assertTrue("Width was ${image.width}", image.width in 58..62)
                assertTrue("Height was ${image.height}", image.height in 38..42)
                val center = image.getPixel(image.width / 2, image.height / 2)
                assertEquals(android.graphics.Color.red(center), android.graphics.Color.blue(center))
                assertEquals(android.graphics.Color.red(center), android.graphics.Color.green(center))
            } finally { image.recycle() }
        } finally {
            output?.let { deleteTestOutput(resolver, it) }
            resolver.delete(source, null, null)
        }
    }
}

