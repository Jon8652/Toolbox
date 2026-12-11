package dev.toolbox

import android.provider.DocumentsContract
import androidx.room.Room
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import dev.toolbox.core.jobs.JobBindings
import dev.toolbox.core.jobs.JobDatabase
import dev.toolbox.core.jobs.JobRecord
import dev.toolbox.ui.UsedDocumentReader
import dev.toolbox.ui.withProviderSignal
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.launch
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.json.JSONArray
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class UsedFilesTest {
    @Test fun cancellingRefreshCancelsAnInFlightProviderRead() = runBlocking {
        val started = CompletableDeferred<android.os.CancellationSignal>()
        val released = CountDownLatch(1)
        val refresh = launch {
            withProviderSignal { signal ->
                signal.setOnCancelListener { released.countDown() }
                started.complete(signal)
                check(released.await(10, TimeUnit.SECONDS)) { "Provider read did not receive cancellation." }
            }
        }
        val signal = withTimeout(10_000) { started.await() }
        refresh.cancelAndJoin()
        assertTrue(signal.isCanceled)
    }

    @Test fun onlyExactToolDocumentsQualifyAndAnExpiredGrantStaysUnavailable() = runBlocking {
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val authority = "com.android.externalstorage.documents"
        fun doc(id: String) = DocumentsContract.buildDocumentUri(authority, "primary:Download/" + id).toString()
        val tree = DocumentsContract.buildTreeDocumentUri(authority, "primary:Download")
        val child = DocumentsContract.buildDocumentUriUsingTree(tree, "primary:Download/input.txt").toString()
        val remote = "content://net.cloud.docs/document/42"
        val inspector = UsedDocumentReader(context, JobBindings.documents(context))
        val database = Room.inMemoryDatabaseBuilder(context, JobDatabase::class.java).build()
        try {
            val dao = database.jobs()
            suspend fun record(id: String, sources: String, dest: String, status: String) {
                dao.insert(JobRecord(id, "pdf", sources, dest, 80, "fixture", status = status))
            }
            record("original", JSONArray(listOf(doc("input.txt"), child, remote, tree.toString(), "file:///sdcard/file")).toString(),
                doc("output.pdf"), "succeeded")
            for (status in listOf("running", "queued", "failed", "cancelled"))
                record(status, "[]", doc(status), status)
            record("malformed", "broken", remote, "succeeded")
            val history = dao.documentHistory().first()
            val docs = inspector.index(history)
            assertEquals(2, docs.size)
            val src = docs.single { it.references.size == 2 }
            assertEquals(setOf(child, doc("input.txt")), src.references.map { it.uri }.toSet())
            val pending = inspector.pendingRow(src)
            assertTrue(pending.loading)
            assertNull(pending.readableUri)
            val missing = inspector.row(src, emptySet())
            assertFalse(missing.loading)
            assertEquals("input.txt", missing.name)
            assertNull(missing.readableUri)
            for (uri in listOf(child, remote, tree.toString(), doc("sibling.txt"), doc("failed")))
                assertNull(inspector.viewIntent(uri, history))
        } finally { database.close() }
    }
}
