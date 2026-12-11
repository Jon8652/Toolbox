package dev.toolbox.core.jobs

import android.content.Context
import androidx.room.Room
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import java.util.UUID
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class JobMigrationTest {
    @Test fun migratesVersionOneHistoryAndBookmarks() = verifyUpgrade(1)
    @Test fun migratesVersionTwoAndKeepsImportsSeparateFromJobs() = verifyUpgrade(2)
    @Test fun migratesVersionThreeHistoryWithoutAnOriginTool() = verifyUpgrade(3)

    private fun verifyUpgrade(version: Int) = runBlocking {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val context = instrumentation.targetContext
        val databaseName = "toolbox-migration-${UUID.randomUUID()}.db"
        val bookmark = "content://com.android.externalstorage.documents/document/primary%3ADownload"
        try {
            val schema = instrumentation.context.assets.open("dev.toolbox.core.jobs.JobDatabase/$version.json")
                .bufferedReader().use { JSONObject(it.readText()).getJSONObject("database") }
            context.openOrCreateDatabase(databaseName, Context.MODE_PRIVATE, null).use { old ->
                val entities = schema.getJSONArray("entities")
                for (i in 0 until entities.length()) {
                    val entity = entities.getJSONObject(i)
                    val name = entity.getString("tableName")
                    fun create(sql: String) = old.execSQL(sql.replace("\${TABLE_NAME}", name))
                    create(entity.getString("createSql"))
                    entity.optJSONArray("indices")?.let { indices ->
                        for (j in 0 until indices.length()) create(indices.getJSONObject(j).getString("createSql"))
                    }
                }
                val setup = schema.getJSONArray("setupQueries")
                for (i in 0 until setup.length()) old.execSQL(setup.getString(i))
                for (kind in listOf("pdf", "image")) {
                    old.execSQL(
                        "INSERT INTO jobs (id,kind,inputsJson,output,quality,owner,createdAt,status,progress,error) " +
                            "VALUES (?,?,'[]','destination',72,'previous-process',123,'succeeded',100,NULL)",
                        arrayOf(kind, kind),
                    )
                }
                old.execSQL("INSERT INTO bookmarks (uri,label) VALUES (?,'Downloads')", arrayOf(bookmark))
                old.version = schema.getInt("version")
            }
            val migrated = Room.databaseBuilder(context, JobDatabase::class.java, databaseName)
                .addMigrations(pdfOptionsMigration, editorImportsMigration, jobOriginMigration).build()
            try {
                for (kind in listOf("pdf", "image")) {
                    val record = requireNotNull(migrated.jobs().get(kind))
                    assertEquals(kind, record.kind)
                    assertEquals("succeeded", record.status)
                    assertEquals(100, record.progress)
                    assertEquals(72, record.quality)
                    assertEquals("destination", record.output)
                    assertNull(record.optionsJson)
                    assertNull(record.originTool)
                }
                assertEquals(listOf(bookmark), migrated.jobs().bookmarkedUris())
                val imported = "content://com.android.externalstorage.documents/document/primary%3ADownload%2Fimport.txt"
                migrated.jobs().recordImport(EditorImport(imported, 140))
                migrated.jobs().recordImport(EditorImport(imported, 150))
                assertEquals(2, migrated.jobs().history().first().size)
                val records = migrated.jobs().documentHistory().first()
                assertEquals(3, records.size)
                assertEquals(JobDocuments("[]", null, 150, imported), records.first())
            } finally {
                migrated.close()
            }
        } finally {
            context.deleteDatabase(databaseName)
        }
    }
}
