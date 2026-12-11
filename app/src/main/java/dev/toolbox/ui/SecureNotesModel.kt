package dev.toolbox.ui

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import dagger.hilt.android.lifecycle.HiltViewModel
import dev.toolbox.feature.security.CannotOpenNote
import dev.toolbox.feature.security.NoteCipher
import dev.toolbox.feature.security.NoteText
import dev.toolbox.security.SecureNoteStore
import dev.toolbox.security.StaleNote
import dev.toolbox.security.UnlockedNote
import javax.inject.Inject
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

internal enum class NotePage { LIST, CREATE, UNLOCK, EDIT }

internal data class NotesState(
    val page: NotePage = NotePage.LIST,
    val id: String? = null,
    val title: String = "",
    val body: String = "",
    val busy: Boolean = false,
    val error: String? = null,
)

@HiltViewModel
internal class SecureNotesModel @Inject constructor(private val store: SecureNoteStore) : ViewModel() {
    val ids = store.ids
    private val mutable = MutableStateFlow(NotesState())
    val state = mutable.asStateFlow()
    private var action: Job? = null
    private var open: UnlockedNote? = null

    fun close() {
        action?.cancel()
        action = null
        forgetSession()
        mutable.value = NotesState()
    }

    private fun forgetSession() {
        open?.close()
        open = null
    }

    fun create() { close(); mutable.value = NotesState(page = NotePage.CREATE) }
    fun select(id: String) { close(); mutable.value = NotesState(page = NotePage.UNLOCK, id = id) }
    fun title(value: String) {
        if (!mutable.value.busy && value.length <= NoteText.MAX_TITLE) mutable.update { it.copy(title = value, error = null) }
    }
    fun body(value: String) {
        if (!mutable.value.busy && value.length <= NoteText.MAX_BODY) mutable.update { it.copy(body = value, error = null) }
    }

    fun unlock(password: String) {
        val current = mutable.value
        if (current.page != NotePage.UNLOCK || current.busy) return
        val id = current.id ?: return
        val chars = password.toCharArray()
        perform {
            try {
                val unlocked = store.unlock(id, chars)
                open = unlocked
                mutable.value = NotesState(NotePage.EDIT, id, unlocked.text.title, unlocked.text.body)
            } finally { chars.fill('\u0000') }
        }
    }

    fun save(newPassword: String = "", confirmation: String = "") {
        val current = mutable.value
        if (current.busy || current.page !in setOf(NotePage.CREATE, NotePage.EDIT)) return
        val creating = current.page == NotePage.CREATE
        if (creating && (newPassword.length !in NoteCipher.MIN_PASSWORD..NoteCipher.MAX_PASSWORD || newPassword != confirmation)) {
            mutable.update { it.copy(error = "Enter the same password of 12–128 characters twice.") }
            return
        }
        if (current.title.isBlank()) {
            mutable.update { it.copy(error = "Enter a title.") }
            return
        }
        val text = NoteText(current.title, current.body)
        val authenticated = open
        perform {
            if (creating) {
                val chars = newPassword.toCharArray()
                try { store.create(chars, text) } finally { chars.fill('\u0000') }
            } else store.save(requireNotNull(authenticated), text)
            forgetSession()
            mutable.value = NotesState()
        }
    }

    fun delete() {
        val authenticated = open ?: return
        if (mutable.value.page != NotePage.EDIT || mutable.value.busy) return
        perform {
            store.delete(authenticated)
            forgetSession()
            mutable.value = NotesState()
        }
    }

    private fun perform(block: suspend () -> Unit) {
        mutable.update { it.copy(busy = true, error = null) }
        action = viewModelScope.launch(start = CoroutineStart.UNDISPATCHED) {
            try { block() }
            catch (cancelled: CancellationException) { throw cancelled }
            catch (error: Exception) {
                val message = when (error) {
                    is CannotOpenNote, is StaleNote -> error.message
                    else -> "Could not complete this note operation."
                }
                mutable.update { it.copy(busy = false, error = message) }
            }
        }
    }

    override fun onCleared() { forgetSession() }
}
