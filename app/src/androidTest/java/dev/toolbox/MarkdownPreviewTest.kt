package dev.toolbox

import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.test.performTextReplacement
import androidx.test.ext.junit.runners.AndroidJUnit4
import dev.toolbox.core.processing.TextOperation
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class MarkdownPreviewTest {
    @get:Rule val compose = createAndroidComposeRule<MainActivity>()
    private val page = SemanticsMatcher.keyIsDefined(SemanticsActions.ScrollToIndex)

    @Test fun editingMarkdownUpdatesTheStyledPreviewBeforeRunningTheExport() {
        for (label in listOf("All text tools", TextOperation.MARKDOWN.title)) {
            compose.onNode(page).performScrollToNode(hasText(label))
            compose.onNodeWithText(label).performClick()
        }
        val editor = hasSetTextAction() and hasText("Source text")
        for ((draft, visible) in listOf(
            "# Local title\n\n**First** draft" to "Local title\n\nFirst draft",
            "## Revised\n\n[offline](https://example.test) text" to "Revised\n\noffline text",
        )) {
            compose.onNode(page).performScrollToNode(editor)
            compose.onNode(editor).performTextReplacement(draft)
            compose.onNode(page).performScrollToNode(hasText("Live preview"))
            compose.waitUntil(10_000) {
                compose.onAllNodes(hasText(visible)).fetchSemanticsNodes().isNotEmpty()
            }
        }
    }
}
