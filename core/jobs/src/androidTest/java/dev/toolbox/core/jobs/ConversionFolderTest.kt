package dev.toolbox.core.jobs

import android.content.Intent
import android.net.Uri
import android.provider.DocumentsContract
import androidx.room.Room
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class ConversionFolderTest {
    private val context = InstrumentationRegistry.getInstrumentation().targetContext

    @Test fun treeChildrenRequireAccessToTheSelectedDocument() {
        val documents = LocalDocuments(context)
        val tree = DocumentsContract.buildTreeDocumentUri("com.android.externalstorage.documents","primary:ungranted")
        val child = DocumentsContract.buildDocumentUriUsingTree(tree,"primary:ungranted/file.txt")
        assertEquals(tree, documents.parentTree(child))
        assertTrue(runCatching { documents.requireLocal(child) }.exceptionOrNull() is SecurityException)
        assertTrue(runCatching { documents.persist(child, Intent.FLAG_GRANT_WRITE_URI_PERMISSION) }.isFailure)
        for (bad in listOf(tree, Uri.parse("content://com.android.externalstorage.documents/tree/a/files/x"),
            Uri.parse("content://remote.provider/tree/a/document/a%2Fb"), Uri.parse("file:///tmp/result"))) {
            assertTrue("Accepted $bad", runCatching { documents.requireLocal(bad) }.isFailure)
        }
        assertTrue(runCatching { documents.persistFolder(tree,Intent.FLAG_GRANT_READ_URI_PERMISSION) }.isFailure)
    }

    @Test fun providerSpecificAndTreeShapedSelectionsAcceptOnlyTheGrantedModeAndExactItem() {
        val read = Intent.FLAG_GRANT_READ_URI_PERMISSION
        val write = Intent.FLAG_GRANT_WRITE_URI_PERMISSION
        val picked = listOf(
            DocumentsContract.buildDocumentUri("vendor.local.documents", "card:Pictures/one.png"),
            Uri.parse("content://vendor.local.documents/tree/card%3AAlbum/document/card%3AAlbum%2Fone.pdf"),
            Uri.parse("content://vendor.picker/item/8?version=2"),
            Uri.parse("content://vendor.picker/root/one.pdf"),
            Uri.parse("content://vendor.picker/document/Album/one.pdf"),
            Uri.parse("content://media/external/images/media/21"),
            Uri.parse("content://media/picker/0/com.android.providers.media.photopicker/media/21"),
        )
        val current = picked.associateWith { read }.toMutableMap()
        val docs = LocalDocuments(context.contentResolver, { it == "vendor.picker" }) { uri, mode ->
            (mode == read || mode == write) && (current[uri] ?: 0) and mode == mode
        }
        for (uri in picked) {
            // Synthetic selections have no persistent grants, so the exact task grant is used.
            docs.persist(uri, read)
            assertTrue(runCatching { docs.persist(uri, write) }.exceptionOrNull() is SecurityException)
            assertTrue(runCatching { docs.requireLocal(Uri.withAppendedPath(uri, "sibling")) }.isFailure)
            if (uri.authority == "vendor.picker") assertNull(docs.documentId(uri))
            current[uri] = read or write
            docs.persist(uri, read or write)
            current.remove(uri)
            assertTrue(runCatching { docs.requireLocal(uri) }.exceptionOrNull() is SecurityException)
        }
    }

    @Test fun directoryListingsCloudPhotoItemsAndNonContentUrisStayOutsideTheFilePath() {
        val docs = LocalDocuments(context.contentResolver) { _, _ -> true }
        for (bad in listOf("https://files.example/photo", "file:///some/picture.png",
            "content://vendor.local.documents/root/storage", "content://vendor.local.documents/tree/storage",
            "content://vendor.local.documents/tree/storage/document/storage",
            "content://vendor.local.documents/document/storage/children",
            "content://media/external/images/media", "content://media/external/file",
            "content://media/picker_internal/images/media/21",
            "content://media/picker/0/com.example.cloud/media/21")) {
            assertTrue(bad, runCatching { docs.requireLocal(Uri.parse(bad)) }.exceptionOrNull() is IllegalArgumentException)
        }
    }

    @Test fun defaultFolderChangesPreserveNamedPresetsAndExistingBookmarks() = runBlocking {
        val db = Room.inMemoryDatabaseBuilder(context,JobDatabase::class.java).build()
        try {
            val dao = db.jobs()
            val existing = "content://com.android.externalstorage.documents/tree/primary%3ADownload%2FShared"
            val replacement = "content://com.android.externalstorage.documents/tree/primary%3APictures"
            db.openHelper.writableDatabase.execSQL("INSERT INTO bookmarks(uri,label) VALUES (?,?)", arrayOf(existing,"Original"))
            val preset = Preset("convert:profiles:example","convert:profiles","My preset","{}")
            assertTrue(dao.insertPreset(preset) != -1L)
            assertEquals(-1L,dao.insertPreset(preset.copy(name = "Duplicate")))
            dao.setOutputFolder(existing)
            dao.setOutputFolder(replacement)
            assertEquals(setOf(existing,replacement), dao.bookmarkedUris().toSet())
            assertEquals(replacement, dao.outputFolder().first())
            dao.clearOutputFolder()
            assertNull(dao.outputFolder().first())
            assertEquals(listOf(existing),dao.bookmarkedUris())
            assertEquals(listOf(preset),dao.presets("convert:profiles").first())
        } finally { db.close() }
    }
}
