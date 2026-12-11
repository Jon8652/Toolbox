package dev.toolbox.ui

import android.view.inputmethod.EditorInfo
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.LocalActivity
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.LocalSaveableStateRegistry
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.InterceptPlatformTextInput
import androidx.compose.ui.platform.PlatformTextInputMethodRequest
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import dev.toolbox.feature.security.NoteCipher

@Composable
@OptIn(ExperimentalComposeUiApi::class)
internal fun SecureNotesPage(back: () -> Unit) {
    val owner = LocalActivity.current as ComponentActivity
    val model: SecureNotesModel = viewModel(viewModelStoreOwner = owner)
    val lifecycle = owner.lifecycle
    SecureScreen()
    DisposableEffect(lifecycle, model) {
        val observer = LifecycleEventObserver { _, event -> if (event == Lifecycle.Event.ON_PAUSE) model.close() }
        lifecycle.addObserver(observer)
        onDispose { lifecycle.removeObserver(observer); model.close() }
    }
    // Text field edit buffers and cursor state must never enter the saved activity bundle.
    CompositionLocalProvider(LocalSaveableStateRegistry provides null) {
        InterceptPlatformTextInput(interceptor = { request, next ->
            next.startInputMethod(object : PlatformTextInputMethodRequest {
                override fun createInputConnection(outAttributes: EditorInfo) =
                    request.createInputConnection(outAttributes).also {
                        outAttributes.imeOptions = outAttributes.imeOptions or EditorInfo.IME_FLAG_NO_PERSONALIZED_LEARNING
                    }
            })
        }) { SecureNoteEditor(model, back) }
    }
}

@Composable
private fun SecureNoteEditor(model: SecureNotesModel, back: () -> Unit) {
    // Apply a privacy reset even while the host is no longer started.
    val state by model.state.collectAsState()
    val ids by model.ids.collectAsStateWithLifecycle(emptyList())
    var password by remember(state.page, state.id) { mutableStateOf("") }
    var confirmation by remember(state.page, state.id) { mutableStateOf("") }
    var deleting by remember(state.page, state.id) { mutableStateOf(false) }
    BackHandler(enabled = state.page != NotePage.LIST) { model.close() }

    Page {
        item {
            val heading = when (state.page) {
                NotePage.LIST -> "Secure notes"
                NotePage.CREATE -> "New secure note"
                NotePage.UNLOCK -> "Unlock note"
                NotePage.EDIT -> "Edit secure note"
            }
            Heading(heading, back = { if (state.page == NotePage.LIST) back() else model.close() })
        }
        when (state.page) {
            NotePage.LIST -> {
                item { Button(model::create) { Text("New note") } }
                if (ids.isEmpty()) item { Supporting("Your encrypted notes will appear here.") }
                else item { Supporting("Unlock a note to see its title and text.") }
                items(ids, key = { it }) { id ->
                    OutlinedButton({ model.select(id) }, modifier = Modifier.fillMaxWidth()) { Text(noteLabel(id)) }
                }
            }
            NotePage.UNLOCK -> {
                item { Supporting(noteLabel(requireNotNull(state.id))) }
                item { NotePassword("Note password", password, !state.busy) { password = it } }
                item {
                    Button({
                        model.unlock(password)
                        password = ""
                    }, enabled = !state.busy && password.isNotEmpty()) { Text("Unlock") }
                }
            }
            NotePage.CREATE, NotePage.EDIT -> {
                item {
                    Supporting(if (state.page == NotePage.CREATE)
                        "Choose a password you can remember. Losing it permanently locks this note."
                    else noteLabel(requireNotNull(state.id)))
                }
                item { Supporting("Leaving the editor locks the note and discards unsaved changes.") }
                item {
                    OutlinedTextField(state.title, model::title, Modifier.fillMaxWidth(),
                        label = { Text("Note title") }, singleLine = true, enabled = !state.busy,
                        keyboardOptions = KeyboardOptions(autoCorrectEnabled = false))
                }
                item {
                    OutlinedTextField(state.body, model::body, Modifier.fillMaxWidth(),
                        label = { Text("Note text") }, minLines = 3, maxLines = 9, enabled = !state.busy,
                        keyboardOptions = KeyboardOptions(autoCorrectEnabled = false))
                }
                if (state.page == NotePage.CREATE) {
                    item { NotePassword("New note password", password, !state.busy) { password = it } }
                    item { NotePassword("Confirm note password", confirmation, !state.busy) { confirmation = it } }
                }
                item {
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Button({ model.save(password, confirmation) }, enabled = !state.busy) { Text("Save note") }
                        if (state.page == NotePage.EDIT) {
                            OutlinedButton({ deleting = true }, enabled = !state.busy) { Text("Delete note") }
                        }
                    }
                }
            }
        }
        if (state.busy) item { LinearProgressIndicator(Modifier.fillMaxWidth()) }
        state.error?.let { item { Supporting(it, MaterialTheme.colorScheme.error) } }
    }
    if (deleting) AlertDialog(
        onDismissRequest = { deleting = false },
        title = { Text("Delete this note?") },
        text = { Text("This removes the encrypted note from Toolbox.") },
        confirmButton = { TextButton({ deleting = false; model.delete() }) { Text("Delete permanently") } },
        dismissButton = { TextButton({ deleting = false }) { Text("Keep note") } },
    )
}

@Composable
private fun NotePassword(label: String, value: String, enabled: Boolean, change: (String) -> Unit) {
    OutlinedTextField(value, { if (it.length <= NoteCipher.MAX_PASSWORD) change(it) }, Modifier.fillMaxWidth(),
        singleLine = true, label = { Text(label) }, enabled = enabled,
        visualTransformation = PasswordVisualTransformation(),
        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password, autoCorrectEnabled = false))
}

private fun noteLabel(id: String) = "Note " + id.take(8)

