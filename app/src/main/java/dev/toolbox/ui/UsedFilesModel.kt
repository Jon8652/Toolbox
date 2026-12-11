package dev.toolbox.ui

import android.content.ClipData
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.CancellationSignal
import android.os.SystemClock
import android.provider.DocumentsContract.Document
import android.provider.OpenableColumns
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import dagger.hilt.android.lifecycle.HiltViewModel
import dagger.hilt.android.qualifiers.ApplicationContext
import dev.toolbox.core.jobs.JobDao
import dev.toolbox.core.jobs.JobDocuments
import dev.toolbox.core.jobs.LocalDocuments
import dev.toolbox.feature.files.*
import javax.inject.Inject
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.*
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONException

internal class UsedDocumentReader @Inject constructor(
    @param:ApplicationContext private val context: Context,
    private val documents: LocalDocuments,
) {
    private fun reference(value: String): DocumentRef? {
        val uri = Uri.parse(value)
        if (!documents.isFileUri(uri)) return null
        val authority = requireNotNull(uri.authority)
        if (!canRead(uri) && context.packageManager.resolveContentProvider(authority.substringAfterLast('@'), 0) == null) return null
        return DocumentRef(authority, documents.documentId(uri), value)
    }

    private fun canRead(uri: Uri): Boolean =
        context.checkUriPermission(uri, android.os.Process.myPid(), android.os.Process.myUid(),
            Intent.FLAG_GRANT_READ_URI_PERMISSION) == android.content.pm.PackageManager.PERMISSION_GRANTED

    private fun sources(json: String): List<DocumentRef> = try {
        val array = JSONArray(json)
        (0 until array.length()).mapNotNull { (array.opt(it) as? String)?.let(::reference) }
    } catch (_: JSONException) { emptyList() }

    fun index(jobs: List<JobDocuments>): List<UsedDocument> = usedDocuments(jobs.map {
        val inputs = it.importedUri?.let { uri -> listOfNotNull(reference(uri)) } ?: sources(it.inputsJson)
        DocumentUse(inputs, it.completedOutput?.let(::reference), it.createdAt)
    })

    fun readableGrants(): Set<Uri> = context.contentResolver.persistedUriPermissions
        .filter { it.isReadPermission }.mapTo(mutableSetOf()) { it.uri }

    fun pendingRow(document: UsedDocument): UsedFileRow {
        val first = document.references.first()
        val fallback = (first.id ?: Uri.parse(first.uri).lastPathSegment).orEmpty().substringAfterLast('/').substringAfterLast(':')
            .takeIf(String::isNotBlank) ?: "Document"
        return UsedFileRow(document, fallback, null, null, null, loading = true)
    }

    suspend fun row(document: UsedDocument, grants: Set<Uri>): UsedFileRow =
        withProviderSignal { signal -> resolveRow(document, grants, signal) }

    private fun resolveRow(document: UsedDocument, grants: Set<Uri>, signal: CancellationSignal): UsedFileRow {
        val fallback = pendingRow(document).name
        for (ref in document.references) {
            signal.throwIfCanceled()
            val uri = Uri.parse(ref.uri)
            if (uri !in grants && documents.parentTree(uri) !in grants && !canRead(uri)) continue
            try {
                val columns = if (ref.id == null) arrayOf(OpenableColumns.DISPLAY_NAME, OpenableColumns.SIZE)
                    else arrayOf(OpenableColumns.DISPLAY_NAME, OpenableColumns.SIZE, Document.COLUMN_MIME_TYPE)
                context.contentResolver.query(uri, columns, null, null, null, signal)?.use { cursor ->
                    if (cursor.moveToFirst()) {
                        val mimeIndex = cursor.getColumnIndex(Document.COLUMN_MIME_TYPE)
                        val mime = (if (mimeIndex >= 0) cursor.getString(mimeIndex) else null) ?: context.contentResolver.getType(uri)
                        val name = cursor.getColumnIndex(OpenableColumns.DISPLAY_NAME)
                        val size = cursor.getColumnIndex(OpenableColumns.SIZE)
                        if (mime != Document.MIME_TYPE_DIR) return UsedFileRow(document,
                            if (name >= 0) cursor.getString(name)?.takeIf(String::isNotBlank) ?: fallback else fallback, mime,
                            if (size < 0 || cursor.isNull(size)) null else cursor.getLong(size).takeIf { it >= 0 }, ref.uri)
                    }
                }
            } catch (_: SecurityException) {
                // A grant may expire between its snapshot and the provider query.
            } catch (_: android.database.SQLException) {
                // A provider can remove the backing record while its history entry remains.
            } catch (_: IllegalArgumentException) {
                // Media and Downloads providers may reject a stale document ID.
            } catch (_: java.io.FileNotFoundException) {
                // Some local providers report removal as an exception.
            }
        }
        return UsedFileRow(document, fallback, null, null, null)
    }

    suspend fun viewIntent(requested: String, history: List<JobDocuments>): Intent? = withContext(Dispatchers.IO) {
        val document = index(history).firstOrNull { item -> item.references.any { it.uri == requested } } ?: return@withContext null
        val row = row(document, readableGrants())
        val uri = row.readableUri?.let(Uri::parse) ?: return@withContext null
        try {
            val readable = withProviderSignal { signal ->
                context.contentResolver.openFileDescriptor(uri, "r", signal)?.use { true } ?: false
            }
            if (!readable) return@withContext null
        } catch (_: java.io.IOException) { return@withContext null }
        catch (_: SecurityException) { return@withContext null }
        catch (_: IllegalArgumentException) { return@withContext null }
        Intent(Intent.ACTION_VIEW).apply {
            setDataAndType(uri, row.mime ?: "application/octet-stream")
            clipData = ClipData.newRawUri("Toolbox document", uri)
            flags = Intent.FLAG_GRANT_READ_URI_PERMISSION
        }
    }
}

internal suspend fun <T> withProviderSignal(read: (CancellationSignal) -> T): T = withContext(Dispatchers.IO) {
    suspendCancellableCoroutine { continuation ->
        val signal = CancellationSignal()
        continuation.invokeOnCancellation { signal.cancel() }
        if (continuation.isActive) continuation.resumeWith(runCatching { read(signal) })
    }
}

@HiltViewModel
internal class UsedFilesModel @Inject constructor(
    private val dao: JobDao,
    private val reader: UsedDocumentReader,
) : ViewModel() {
    private val revision = MutableStateFlow(0)
    fun refresh() = revision.update { it + 1 }
    @OptIn(ExperimentalCoroutinesApi::class)
    val rows = combine(dao.documentHistory().distinctUntilChanged(), revision) { jobs, _ -> jobs }
        .transformLatest<List<JobDocuments>, List<UsedFileRow>> { jobs ->
            val items = reader.index(jobs).map(reader::pendingRow).toMutableList()
            emit(items.toList())
            if (items.isEmpty()) return@transformLatest
            val grants = withContext(Dispatchers.IO) { reader.readableGrants() }
            var lastUpdate = 0L
            for (index in items.indices) {
                items[index] = reader.row(items[index].document, grants)
                val now = SystemClock.elapsedRealtime()
                if (index == 0 || index == items.lastIndex || now - lastUpdate >= 100) {
                    emit(items.toList())
                    lastUpdate = now
                }
            }
        }
        .flowOn(Dispatchers.Default)
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(replayExpirationMillis = 0), null)

    suspend fun open(uri: String): Intent? = reader.viewIntent(uri, dao.documentHistory().first())
}
