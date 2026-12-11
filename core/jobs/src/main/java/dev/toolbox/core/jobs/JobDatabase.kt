package dev.toolbox.core.jobs

import android.content.Context
import androidx.room.Dao
import androidx.room.Database
import androidx.room.Entity
import androidx.room.Index
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.PrimaryKey
import androidx.room.Query
import androidx.room.Room
import androidx.room.RoomDatabase
import androidx.room.migration.Migration
import androidx.sqlite.db.SupportSQLiteDatabase
import dagger.Module
import dagger.Provides
import dagger.hilt.InstallIn
import dagger.hilt.android.qualifiers.ApplicationContext
import dagger.hilt.components.SingletonComponent
import kotlinx.coroutines.flow.Flow
import javax.inject.Singleton

@Entity(tableName = "jobs", indices = [Index("createdAt")])
data class JobRecord(
    @PrimaryKey val id: String,
    val kind: String,
    val inputsJson: String,
    val output: String,
    val quality: Int,
    val owner: String,
    val createdAt: Long = System.currentTimeMillis(),
    val status: String = "queued",
    val progress: Int = 0,
    val error: String? = null,
    val optionsJson: String? = null,
    val originTool: String? = null,
)

data class JobDocuments(val inputsJson: String, val completedOutput: String?, val createdAt: Long, val importedUri: String? = null)

@Entity(tableName = "editor_imports")
data class EditorImport(@PrimaryKey val uri: String, val usedAt: Long)

@Entity(tableName = "presets")
data class Preset(@PrimaryKey val id: String, val tool: String, val name: String, val settingsJson: String)

@Entity(tableName = "bookmarks")
data class Bookmark(@PrimaryKey val uri: String, val label: String)

// Vault payloads, passwords, and keys must never be stored in this table.
@Entity(tableName = "vault_metadata")
data class VaultMetadata(@PrimaryKey val id: String, val cipherVersion: Int, val createdAt: Long)

@Dao
interface JobDao {
    @Insert suspend fun insert(record: JobRecord)

    @Query("SELECT * FROM jobs ORDER BY createdAt DESC, rowid DESC")
    fun history(): Flow<List<JobRecord>>

    @Query("""
        SELECT inputsJson, CASE WHEN status = 'succeeded' THEN output END AS completedOutput, createdAt, NULL AS importedUri FROM jobs
        UNION ALL
        SELECT '[]' AS inputsJson, NULL AS completedOutput, usedAt AS createdAt, uri AS importedUri FROM editor_imports
        ORDER BY createdAt DESC
    """)
    fun documentHistory(): Flow<List<JobDocuments>>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun recordImport(entry: EditorImport)

    @Query("SELECT * FROM jobs WHERE id = :id")
    suspend fun get(id: String): JobRecord?

    @Query("UPDATE jobs SET status = 'running' WHERE id = :id AND status = 'queued' AND owner = :owner")
    suspend fun claim(id: String, owner: String): Int

    @Query("UPDATE jobs SET progress = :progress WHERE id = :id AND status = 'running'")
    suspend fun progress(id: String, progress: Int)

    @Query("UPDATE jobs SET status = 'succeeded', progress = 100 WHERE id = :id AND status = 'running'")
    suspend fun succeed(id: String)

    @Query("UPDATE jobs SET status = 'cancelled' WHERE id = :id AND status IN ('queued','running')")
    suspend fun cancel(id: String)

    @Query("UPDATE jobs SET status = 'cancelled' WHERE id = :id AND status = 'queued'")
    suspend fun cancelQueued(id: String)

    @Query("UPDATE jobs SET status = 'failed', error = :message WHERE id = :id AND status IN ('queued','running')")
    suspend fun fail(id: String, message: String)

    @Query("""
        UPDATE jobs SET status = 'failed', error = 'Processing was interrupted. Check the destination and choose a new output to retry.'
        WHERE status IN ('queued','running') AND owner != :owner
    """)
    suspend fun interruptPreviousProcess(owner: String)

    @Query("SELECT * FROM jobs WHERE status IN ('queued','running')")
    suspend fun active(): List<JobRecord>

    // Include the user's current output tree when retaining grants in the maintenance worker.
    @Query("SELECT uri FROM bookmarks UNION SELECT name FROM presets WHERE id = 'convert:output' AND tool = 'convert:preferences'")
    suspend fun bookmarkedUris(): List<String>

    @Query("SELECT * FROM presets WHERE tool = :tool ORDER BY name COLLATE NOCASE, id")
    fun presets(tool: String): Flow<List<Preset>>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun savePreset(preset: Preset)

    @Insert(onConflict = OnConflictStrategy.IGNORE)
    suspend fun insertPreset(preset: Preset): Long

    @Query("DELETE FROM presets WHERE id = :id AND tool = :tool")
    suspend fun deletePreset(id: String, tool: String)

    @Query("SELECT name FROM presets WHERE id = 'convert:output' AND tool = 'convert:preferences'")
    fun outputFolder(): Flow<String?>

    @Query("DELETE FROM presets WHERE id = 'convert:output' AND tool = 'convert:preferences'")
    suspend fun clearOutputFolder()

    suspend fun setOutputFolder(uri: String) {
        // A reserved preference keeps this selection separate from reusable format presets and user bookmarks.
        savePreset(Preset("convert:output", "convert:preferences", uri, "{}"))
    }
}

internal val pdfOptionsMigration = object : Migration(1, 2) {
    override fun migrate(db: SupportSQLiteDatabase) {
        db.execSQL("ALTER TABLE jobs ADD COLUMN optionsJson TEXT")
    }
}

internal val editorImportsMigration = object : Migration(2, 3) {
    override fun migrate(db: SupportSQLiteDatabase) {
        db.execSQL("CREATE TABLE IF NOT EXISTS editor_imports (uri TEXT NOT NULL PRIMARY KEY, usedAt INTEGER NOT NULL)")
    }
}

internal val jobOriginMigration = object : Migration(3, 4) {
    override fun migrate(db: SupportSQLiteDatabase) {
        db.execSQL("ALTER TABLE jobs ADD COLUMN originTool TEXT")
    }
}

@Database(entities = [JobRecord::class, Preset::class, Bookmark::class, VaultMetadata::class, EditorImport::class], version = 4)
abstract class JobDatabase : RoomDatabase() {
    abstract fun jobs(): JobDao
}

@Module
@InstallIn(SingletonComponent::class)
object JobBindings {
    @Provides @Singleton
    fun database(@ApplicationContext context: Context): JobDatabase =
        Room.databaseBuilder(context, JobDatabase::class.java, "toolbox.db")
            .addMigrations(pdfOptionsMigration, editorImportsMigration, jobOriginMigration).build()

    @Provides
    fun dao(database: JobDatabase): JobDao = database.jobs()

    @Provides @Singleton
    fun documents(@ApplicationContext context: Context): LocalDocuments = LocalDocuments(context)
}
