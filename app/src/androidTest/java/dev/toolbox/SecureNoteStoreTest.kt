package dev.toolbox

import androidx.room.Room
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import dev.toolbox.feature.security.CannotOpenNote
import dev.toolbox.feature.security.NoteText
import dev.toolbox.security.*
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import java.util.UUID

@RunWith(AndroidJUnit4::class)
class SecureNoteStoreTest {
    @Test fun encryptedRecordsReopenAndRejectPasswordTamperAndStaleChanges() = runBlocking {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val name = "note-store-test-" + UUID.randomUUID()
        fun connect() = Room.databaseBuilder(context, SecureNoteDatabase::class.java, name).build()
        var db = connect()
        val password = "Test note: λ normal".toCharArray()
        val first = NoteText("Sensitive title", "Private recording notes.")
        try {
            var store = SecureNoteStore(db.notes())
            val id = store.create(password, first)
            val before = requireNotNull(db.notes().get(id))
            val snapshot = String(before.envelope, Charsets.ISO_8859_1)
            assertFalse(snapshot.contains(first.title))
            assertFalse(snapshot.contains(first.body))
            assertFalse(snapshot.contains(String(password)))
            db.close()
            db = connect()
            store = SecureNoteStore(db.notes())
            assertEquals(listOf(id), store.ids.first())
            assertTrue(runCatching { store.unlock(id, "different password".toCharArray()) }.exceptionOrNull() is CannotOpenNote)
            val open = store.unlock(id, password)
            assertEquals(first, open.text)
            val edited = NoteText("Changed title", "Changed body.")
            store.save(open, edited)
            assertTrue(runCatching { store.save(open, first) }.exceptionOrNull() is StaleNote)
            assertTrue(runCatching { store.delete(open) }.exceptionOrNull() is StaleNote)
            open.close()
            assertTrue(runCatching { store.save(open, first) }.exceptionOrNull() is CannotOpenNote)
            assertTrue(runCatching { store.delete(open) }.exceptionOrNull() is CannotOpenNote)
            val fresh = store.unlock(id, password)
            assertEquals(edited, fresh.text)
            val corrupt = fresh.record.envelope.clone().apply { this[lastIndex] = (this[lastIndex].toInt() xor 1).toByte() }
            assertEquals(1, db.notes().replace(id, fresh.record.envelope, corrupt))
            assertTrue(runCatching { store.unlock(id, password) }.exceptionOrNull() is CannotOpenNote)
            assertTrue(runCatching { store.delete(fresh) }.exceptionOrNull() is StaleNote)
            assertEquals(1, db.notes().replace(id, corrupt, fresh.record.envelope))
            store.delete(store.unlock(id, password))
            assertTrue(store.ids.first().isEmpty())
        } finally {
            password.fill('\u0000')
            db.close()
            context.deleteDatabase(name)
        }
    }
}
