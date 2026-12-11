package dev.toolbox

import android.content.ClipData
import android.content.ClipDescription
import android.content.ClipboardManager
import android.os.Build
import android.view.WindowManager
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.lifecycle.Lifecycle
import androidx.test.ext.junit.runners.AndroidJUnit4
import dev.toolbox.ui.SecurityClipboard
import dev.toolbox.ui.SENSITIVE_CLIP_EXTRA
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class PasswordClipboardTest {
    @get:Rule val compose = createAndroidComposeRule<MainActivity>()
    private val page = SemanticsMatcher.keyIsDefined(SemanticsActions.ScrollToIndex)
    private val clipboard get() = requireNotNull(compose.activity.getSystemService(ClipboardManager::class.java))
    private fun show(label: String) {
        compose.onNode(page).performScrollToNode(hasText(label))
    }
    private fun tap(label: String) {
        show(label)
        compose.onNodeWithText(label).performClick()
    }
    private fun open(label: String) {
        tap("Security & privacy")
        tap(label)
    }

    @Test fun configuredGeneratorCopiesOnlyOnRequestAndDiscardsItsPreviewInBackground() {
        open("Password generator")
        val sentinel = "test-clipboard-marker"
        compose.runOnIdle {
            assertTrue(compose.activity.window.attributes.flags and WindowManager.LayoutParams.FLAG_SECURE != 0)
            clipboard.setPrimaryClip(ClipData.newPlainText("fixture", sentinel))
        }
        try {
            for (group in listOf("Lowercase letters", "Uppercase letters", "Symbols", "Digits")) tap(group)
            show("Generate password")
            compose.onNodeWithText("Generate password").assertIsNotEnabled()
            tap("Digits")
            show("Length (12–128)")
            val length = compose.onNode(hasSetTextAction() and hasText("Length (12–128)"))
            length.performTextReplacement("11")
            show("Generate password")
            compose.onNodeWithText("Generate password").assertIsNotEnabled()
            show("Length (12–128)")
            length.performTextReplacement("32")
            tap("Generate password")
            compose.waitUntil(8_000) { runCatching { show("Show password") }.isSuccess }
            compose.runOnIdle { assertTrue(clipboard.primaryClip?.getItemAt(0)?.text.toString() == sentinel) }
            tap("Show password")
            tap("Copy password")
            val copied = compose.runOnIdle {
                val clip = requireNotNull(clipboard.primaryClip)
                if (Build.VERSION.SDK_INT >= 33) assertEquals(ClipDescription.EXTRA_IS_SENSITIVE, SENSITIVE_CLIP_EXTRA)
                assertTrue(clip.description.extras?.getBoolean(SENSITIVE_CLIP_EXTRA) == true)
                clip.getItemAt(0).text.toString()
            }
            assertTrue(copied.length == 32 && copied.all { it in '0'..'9' })
            val preview = compose.onNodeWithTag("generatedPassword")
            assertTrue(preview.fetchSemanticsNode().config[SemanticsProperties.Text].single().text == copied)
            tap("Hide password")
            assertTrue(preview.fetchSemanticsNode().config[SemanticsProperties.Text].single().text != copied)
            tap("Show password")
            compose.activityRule.scenario.moveToState(Lifecycle.State.CREATED)
            compose.activityRule.scenario.moveToState(Lifecycle.State.RESUMED)
            show("Generate password")
            preview.assertDoesNotExist()
            compose.onNodeWithText("Copy password").assertDoesNotExist()
            // An explicit copy survives leaving the generator until the user or Android clears it.
            compose.runOnIdle { assertTrue(clipboard.primaryClip?.getItemAt(0)?.text.toString() == copied) }
        } finally {
            compose.runOnIdle { SecurityClipboard(clipboard).clear() }
        }
    }

    @Test fun clearButtonClearsOtherClipboardTextAndCanRunAgain() {
        open("Clipboard clearing")
        compose.runOnIdle { clipboard.setPrimaryClip(ClipData.newPlainText("fixture", "previous clipboard item")) }
        repeat(2) {
            tap("Clear clipboard")
            compose.runOnIdle {
                if (Build.VERSION.SDK_INT >= 28) assertNull(clipboard.primaryClip)
                else assertEquals("", clipboard.primaryClip?.getItemAt(0)?.text)
            }
            val status = if (Build.VERSION.SDK_INT >= 28) "Clipboard cleared." else "Clipboard replaced with empty text."
            compose.onNodeWithText(status).assertIsDisplayed()
        }
    }

    @Test fun android26ReplacementPathRemovesEveryItemFromThePriorClip() {
        // Exercise the pre-28 write-only fallback even when running the suite on newer Android.
        compose.runOnIdle {
            val original = ClipData.newPlainText("fixture", "first")
            original.addItem(ClipData.Item("second"))
            clipboard.setPrimaryClip(original)
            try {
                SecurityClipboard(clipboard).replaceWithEmptyClip()
                val empty = requireNotNull(clipboard.primaryClip)
                assertEquals(1, empty.itemCount)
                assertEquals("", empty.getItemAt(0).text)
            } finally { SecurityClipboard(clipboard).clear() }
        }
    }
}
