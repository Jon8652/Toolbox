package dev.toolbox

import android.view.WindowManager
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.lifecycle.Lifecycle
import androidx.room.Room
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import dev.toolbox.security.SecureNoteDatabase
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class SecureNotesWorkflowTest {
    @get:Rule val compose = createAndroidComposeRule<MainActivity>()
    private val page = SemanticsMatcher.keyIsDefined(SemanticsActions.ScrollToIndex)

    private fun find(text: String) {
        compose.waitUntil(45_000) { runCatching {
            compose.onNode(page).performScrollToNode(hasText(text))
            compose.onNodeWithText(text).assertExists()
        }.isSuccess }
    }
    private fun click(text: String) { find(text); compose.onNodeWithText(text).performClick() }
    private fun enter(label: String, value: String) {
        val field = hasSetTextAction() and hasText(label)
        compose.onNode(page).performScrollToNode(field)
        compose.onNode(field).performTextReplacement(value)
    }

    @Test fun createsLocksEditsRelocksOnBackgroundAndConfirmsDeletion() {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val db = Room.databaseBuilder(context, SecureNoteDatabase::class.java, "secure-notes.db").build()
        val password = "Passphrase for my note!"
        val before = runBlocking { db.notes().ids().first().toSet() }
        var createdId: String? = null
        try {
            click("Security & privacy")
            click("Secure notes")
            click("New note")
            compose.runOnIdle { assertTrue(compose.activity.window.attributes.flags and WindowManager.LayoutParams.FLAG_SECURE != 0) }
            enter("Note title", "Encrypted acceptance note")
            enter("Note text", "First version")
            enter("New note password", password)
            enter("Confirm note password", "different secret")
            click("Save note")
            find("Enter the same password of 12–128 characters twice.")
            enter("Confirm note password", password)
            click("Save note")
            find("New note")
            val id = runBlocking { db.notes().ids().first().single { it !in before } }
            createdId = id
            val label = "Note " + id.take(8)
            click(label)
            enter("Note password", "wrong secret phrase")
            click("Unlock")
            find("The password is incorrect or this note is damaged.")
            enter("Note password", password)
            click("Unlock")
            find("First version")
            enter("Note text", "Saved second version")
            click("Save note")
            // The editor shows the same opaque ID while encryption is still in flight.
            find("New note")
            click(label)
            enter("Note password", password)
            click("Unlock")
            find("Saved second version")
            enter("Note text", "Uncommitted edit")
            compose.activityRule.scenario.moveToState(Lifecycle.State.STARTED)
            compose.activityRule.scenario.moveToState(Lifecycle.State.RESUMED)
            find("New note")
            compose.onNodeWithText("Uncommitted edit").assertDoesNotExist()
            click(label)
            enter("Note password", password)
            click("Unlock")
            find("Saved second version")
            click("Delete note")
            compose.onNodeWithText("Keep note").performClick()
            click("Delete note")
            compose.onNodeWithText("Delete permanently").performClick()
            find("New note")
            compose.onNodeWithText(label).assertDoesNotExist()
            assertEquals(before, runBlocking { db.notes().ids().first().toSet() })
        } finally {
            createdId?.let { id -> runBlocking { db.notes().get(id)?.let { db.notes().remove(id, it.envelope) } } }
            db.close()
        }
    }
}
