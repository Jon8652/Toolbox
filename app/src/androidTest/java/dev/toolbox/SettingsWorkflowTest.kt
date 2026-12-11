package dev.toolbox

import android.content.Context
import android.content.res.Configuration
import android.view.View
import androidx.activity.compose.setContent
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.graphics.toPixelMap
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsOn
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.captureToImage
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollToIndex
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.test.performTextReplacement
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.LayoutDirection
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import dev.toolbox.core.catalog.ToolCatalog
import dev.toolbox.core.processing.ImageOperation
import dev.toolbox.core.processing.PdfOperation
import dev.toolbox.ui.SettingsModel
import dev.toolbox.ui.ThemeMode
import dev.toolbox.ui.ToolboxTheme
import dev.toolbox.ui.pinColumns
import dev.toolbox.ui.pinTitle
import dev.toolbox.ui.pinnedTools
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.ExternalResource
import org.junit.rules.RuleChain
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class SettingsWorkflowTest {
    private val compose = createAndroidComposeRule<MainActivity>()
    private val context get() = InstrumentationRegistry.getInstrumentation().targetContext
    private val page = SemanticsMatcher.keyIsDefined(SemanticsActions.ScrollToIndex)
    private val isolation = object : ExternalResource() {
        private val store get() = context.getSharedPreferences("toolbox_tool_preferences", Context.MODE_PRIVATE)
        private var saved: Map<String, *> = emptyMap<String, String>()

        override fun before() {
            saved = store.all
            check(store.edit().clear().commit())
        }

        override fun after() {
            val editor = store.edit().clear()
            for ((key, value) in saved) when (value) {
                is String -> editor.putString(key, value)
                is Boolean -> editor.putBoolean(key, value)
                else -> error("Unexpected settings value for $key")
            }
            check(editor.commit())
        }
    }
    @get:Rule val rules: RuleChain = RuleChain.outerRule(isolation).around(compose)

    private fun prepared(label: String) = compose.onNodeWithText(label).also {
        compose.onNode(page).performScrollToNode(hasText(label))
    }

    private fun tools() = compose.onNodeWithText("Tools").performClick()
    private fun settings() = compose.onNodeWithText("Settings").performClick()
    private fun back() = compose.activityRule.scenario.onActivity { it.onBackPressedDispatcher.onBackPressed() }
    private fun stored() = SettingsModel(context).state.value

    private fun assertAbove(first: String, second: String) {
        compose.onNode(page).performScrollToIndex(0)
        val top = compose.onNodeWithText(first).fetchSemanticsNode().boundsInRoot.top
        val below = compose.onNodeWithText(second).fetchSemanticsNode().boundsInRoot.top
        assertTrue("Expected $first above $second", top < below)
    }

    private fun assertPinOrder(first: String, second: String) {
        compose.onNode(page).performScrollToIndex(0)
        val a = compose.onNodeWithText(first).fetchSemanticsNode().boundsInRoot
        val b = compose.onNodeWithText(second).fetchSemanticsNode().boundsInRoot
        val rtl = context.resources.configuration.layoutDirection == View.LAYOUT_DIRECTION_RTL
        assertTrue("Expected $first before $second", a.top < b.top || a.top == b.top && if (rtl) a.left > b.left else a.left < b.left)
    }

    @Test fun themeChangesRenderedColorsAndPrivacyOpensFromSettings() {
        settings()
        prepared("Follow system").assertIsSelected()
        for (mode in listOf(ThemeMode.DARK, ThemeMode.LIGHT, ThemeMode.SYSTEM)) {
            prepared(mode.title).performClick()
            prepared(mode.title).assertIsSelected()
            val pixels = compose.onNodeWithText(mode.title).captureToImage().toPixelMap()
            val dark = pixels[4, pixels.height / 2].luminance() < 0.5f
            val systemDark = context.resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK == Configuration.UI_MODE_NIGHT_YES
            assertEquals(mode.isDark(systemDark), dark)
            assertEquals(mode, stored().theme)
        }
        prepared("Dark").performClick()
        compose.activityRule.scenario.recreate()
        prepared("Dark").assertIsSelected()
        prepared("Privacy").performClick()
        prepared("Local-only processing").assertIsDisplayed()
        back()
        prepared("Dark").assertIsSelected()
    }

    @Test fun reorderRemoveAddAndOpenPinnedTools() {
        assertPinOrder("Merge PDFs", "Compress image")
        prepared("Edit pins").performClick()
        compose.onNodeWithContentDescription("Move Compress image up").performClick()
        assertAbove("Compress image", "Merge PDFs")
        back()
        assertPinOrder("Compress image", "Merge PDFs")
        settings()
        prepared("Pinned tools").performClick()
        compose.onNodeWithContentDescription("Unpin Merge PDFs").performClick()
        compose.onNodeWithContentDescription("Unpin Compress image").performClick()
        assertEquals(emptyList<String>(), stored().pins)
        prepared("Add tools").performClick()
        compose.onNode(hasSetTextAction()).performTextReplacement("password")
        val result = hasText("Password generator") and SemanticsMatcher.keyIsDefined(androidx.compose.ui.semantics.SemanticsProperties.ToggleableState)
        compose.onNode(page).performScrollToNode(result)
        compose.onNode(result).performClick()
        compose.onNode(result).assertIsOn()
        assertEquals(listOf("security_password"), stored().pins)
        tools()
        compose.activityRule.scenario.recreate()
        prepared("Password generator").performClick()
        prepared("Generate password").assertIsDisplayed()
    }

    @Test fun pinnedTilesCompactAndRemainReachableAtTheEndOfALongBoard() {
        val original = prepared("Merge PDFs").fetchSemanticsNode().boundsInRoot
        val pins = listOf("pdf", "image") + ImageOperation.entries.map { it.kind } + "security_password"
        compose.runOnIdle {
            check(context.getSharedPreferences("toolbox_tool_preferences", Context.MODE_PRIVATE)
                .edit().putString("pins", pins.joinToString(",")).commit())
        }
        val compact = prepared("Merge PDFs").fetchSemanticsNode().boundsInRoot
        assertTrue("More pins should use less area", compact.width * compact.height < original.width * original.height)
        val target = prepared("Password generator")
        val bounds = target.fetchSemanticsNode().boundsInRoot
        val pixelsPerDp = context.resources.displayMetrics.density
        assertTrue("Compact tile must remain tappable", bounds.width >= 48 * pixelsPerDp && bounds.height >= 48 * pixelsPerDp)
        target.performClick()
        prepared("Generate password").assertIsDisplayed()
    }

    @Test fun eightPinsPlaceTheFirstAcrossTwoRowsAndKeepEveryShortcutInOrder() {
        val kinds = listOf("pdf", "image", ImageOperation.CROP.kind, ImageOperation.FLIP.kind, ImageOperation.ROTATE.kind,
            ImageOperation.RESIZE.kind, ImageOperation.DRAW.kind, ImageOperation.SCAN.kind)
        val entries = kinds.map(ToolCatalog.availableByKind::getValue)
        var opened: String? = null
        compose.activityRule.scenario.onActivity { activity ->
            activity.setContent {
                val density = Density(LocalDensity.current.density, fontScale = 1f)
                CompositionLocalProvider(LocalDensity provides density, LocalLayoutDirection provides LayoutDirection.Ltr) {
                    ToolboxTheme {
                        LazyColumn(Modifier.width(320.dp)) {
                            pinnedTools(entries, 320.dp, density.fontScale) { opened = it }
                        }
                    }
                }
            }
        }
        val tiles = entries.map { compose.onNodeWithText(it.pinTitle).fetchSemanticsNode().boundsInRoot }
        val lead = tiles.first()
        assertEquals(lead.top, tiles[1].top, 1f)
        assertEquals(lead.bottom, tiles[3].bottom, 1f)
        assertTrue(tiles[1].bottom < tiles[3].top)
        assertTrue(lead.right < tiles[1].left && tiles[1].right < tiles[2].left)
        assertEquals(tiles[1].left, tiles[3].left, 1f)
        assertEquals(tiles[2].left, tiles[4].left, 1f)
        assertTrue(tiles[5].top >= lead.bottom)
        assertEquals(tiles[5].top, tiles[6].top, 1f)
        assertEquals(tiles[5].top, tiles[7].top, 1f)
        assertTrue(tiles[5].right < tiles[6].left && tiles[6].right < tiles[7].left)
        entries.forEach {
            compose.onNodeWithText(it.pinTitle).performClick()
            compose.runOnIdle { assertEquals(it.kind, opened) }
        }
    }

    @Test fun largeTypeAndNarrowWindowsReduceTheNumberOfPinColumns() {
        assertEquals(0, pinColumns(0, 360.dp, 1f))
        assertEquals(1, pinColumns(1, 700.dp, 1f))
        assertEquals(2, pinColumns(2, 360.dp, 1f))
        assertEquals(3, pinColumns(16, 360.dp, 1f))
        assertEquals(1, pinColumns(16, 360.dp, 2f))
        assertEquals(1, pinColumns(16, 180.dp, 1f))
        assertEquals(5, pinColumns(160, 720.dp, 1f))
    }

    @Test fun lastUsedPromotesTheOpenedToolOnlyInItsCategoryAndClearsWhenDisabled() {
        settings()
        prepared("Remember last used tool").performClick()
        prepared("Remember last used tool").assertIsOn()
        tools()
        prepared("All image tools").performClick()
        prepared(ImageOperation.ROTATE.title).performClick()
        back()
        assertAbove(ImageOperation.ROTATE.title, "Compress an image")
        tools()
        prepared("All PDF tools").performClick()
        prepared(PdfOperation.ROTATE.title).performClick()
        back()
        assertAbove(PdfOperation.ROTATE.title, "Merge PDFs")
        assertEquals(mapOf("image" to ImageOperation.ROTATE.kind, "pdf" to PdfOperation.ROTATE.kind), stored().lastUsed)
        settings()
        prepared("Remember last used tool").performClick()
        tools()
        prepared("All image tools").performClick()
        prepared(ImageOperation.ROTATE.title).performClick()
        back()
        assertAbove("Compress an image", ImageOperation.ROTATE.title)
        assertTrue(stored().lastUsed.isEmpty())
    }
}
