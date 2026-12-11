package dev.toolbox.security

import android.content.Context
import androidx.room.*
import dagger.Module
import dagger.Provides
import dagger.hilt.InstallIn
import dagger.hilt.android.qualifiers.ApplicationContext
import dagger.hilt.components.SingletonComponent
import dev.toolbox.feature.security.CannotOpenNote
import dev.toolbox.feature.security.NoteCipher
import dev.toolbox.feature.security.NoteText
import java.util.UUID
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.withContext
import kotlin.coroutines.coroutineContext

@Entity(tableName = "notes")
internal data class NoteRecord(@PrimaryKey val id: String, val envelope: ByteArray)

@Dao
internal interface SecureNoteDao {
    @Query("SELECT id FROM notes ORDER BY rowid DESC")
    fun ids(): Flow<List<String>>

    @Query("SELECT * FROM notes WHERE id = :id")
    suspend fun get(id: String): NoteRecord?

    @Insert suspend fun insert(note: NoteRecord)

    @Query("UPDATE notes SET envelope = :replacement WHERE id = :id AND envelope = :original")
    suspend fun replace(id: String, original: ByteArray, replacement: ByteArray): Int

    @Query("DELETE FROM notes WHERE id = :id AND envelope = :original")
    suspend fun remove(id: String, original: ByteArray): Int
}

@Database(entities = [NoteRecord::class], version = 1)
internal abstract class SecureNoteDatabase : RoomDatabase() {
    abstract fun notes(): SecureNoteDao
}

@Module
@InstallIn(SingletonComponent::class)
internal object SecureNoteBindings {
    @Provides @Singleton
    fun database(@ApplicationContext context: Context): SecureNoteDatabase =
        Room.databaseBuilder(context, SecureNoteDatabase::class.java, "secure-notes.db").build()

    @Provides fun notes(db: SecureNoteDatabase): SecureNoteDao = db.notes()
}

/** The expected ciphertext ties updates and deletions to the revision the user authenticated. */
internal class UnlockedNote private constructor(
    val record: NoteRecord,
    val text: NoteText,
    private var password: CharArray?,
) {
    /** Only a successful authenticated decryption can create an editing session. */
    companion object {
        fun authenticate(record: NoteRecord, password: CharArray): UnlockedNote {
            val clear = NoteCipher.open(UUID.fromString(record.id), password, record.envelope)
            return UnlockedNote(record, clear, password.copyOf())
        }
    }

    @Synchronized fun passwordForWrite(): CharArray = password?.copyOf() ?: throw CannotOpenNote()
    @Synchronized fun requireOpen() { if (password == null) throw CannotOpenNote() }
    @Synchronized fun close() { password?.fill('\u0000'); password = null }
}
internal class StaleNote : Exception("This note changed or was deleted. Close it and reopen the current copy.")

internal class SecureNoteStore @Inject constructor(private val dao: SecureNoteDao) {
    val ids = dao.ids()

    suspend fun create(password: CharArray, text: NoteText): String {
        val id = UUID.randomUUID()
        val bytes = withContext(Dispatchers.Default) { NoteCipher.seal(id, password, text) }
        coroutineContext.ensureActive()
        dao.insert(NoteRecord(id.toString(), bytes))
        return id.toString()
    }

    suspend fun unlock(id: String, password: CharArray): UnlockedNote {
        val record = dao.get(id) ?: throw CannotOpenNote()
        return withContext(Dispatchers.Default) { UnlockedNote.authenticate(record, password) }
    }

    suspend fun save(open: UnlockedNote, text: NoteText) {
        val record = open.record
        val sealed = withContext(Dispatchers.Default) {
            val password = open.passwordForWrite()
            try { NoteCipher.seal(UUID.fromString(record.id), password, text) }
            finally { password.fill('\u0000') }
        }
        coroutineContext.ensureActive()
        open.requireOpen()
        if (dao.replace(record.id, record.envelope, sealed) != 1) throw StaleNote()
    }

    suspend fun delete(open: UnlockedNote) {
        open.requireOpen()
        if (dao.remove(open.record.id, open.record.envelope) != 1) throw StaleNote()
    }
}
