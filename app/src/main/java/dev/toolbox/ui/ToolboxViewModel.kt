package dev.toolbox.ui

import android.content.Context
import android.content.Intent
import android.graphics.BitmapFactory
import android.net.Uri
import android.provider.OpenableColumns
import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import dagger.hilt.android.lifecycle.HiltViewModel
import dagger.hilt.android.qualifiers.ApplicationContext
import dev.toolbox.core.jobs.JobRepository
import dev.toolbox.core.jobs.JobRecord
import dev.toolbox.core.jobs.LocalDocuments
import dev.toolbox.core.processing.PdfOperation
import dev.toolbox.core.processing.PdfOptions
import dev.toolbox.core.processing.ImageOperation
import dev.toolbox.core.processing.ImageOptions
import dev.toolbox.core.processing.VideoOperation
import dev.toolbox.core.processing.VideoOptions
import dev.toolbox.core.processing.validatePassword
import javax.inject.Inject
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

data class SelectedDocument(val uri: Uri, val name: String)

internal suspend fun resolveDocumentName(context: Context, uri: Uri): String? = withContext(Dispatchers.IO) {
    try {
        context.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)
            ?.use { cursor ->
                val column = cursor.getColumnIndex(OpenableColumns.DISPLAY_NAME)
                if (column >= 0 && cursor.moveToFirst()) cursor.getString(column)?.takeIf(String::isNotBlank)
                else null
            }
    } catch (cancelled: CancellationException) {
        throw cancelled
    } catch (_: Exception) {
        // The file or its persisted grant can disappear while a history row remains.
        null
    }
}

internal fun attachmentKey(kind: String) = "${kind}_attachment"

data class WorkbenchState(
    val inputs: Map<String, List<SelectedDocument>>,
    val quality: Int,
    val busy: Boolean = false,
    val error: String? = null,
    val queuedId: String? = null,
) {
    fun selection(kind: String) = inputs[kind].orEmpty()
}

@HiltViewModel
class ToolboxViewModel @Inject constructor(
    private val repository: JobRepository,
    private val documents: LocalDocuments,
    @param:ApplicationContext private val context: Context,
    private val saved: SavedStateHandle,
) : ViewModel() {
    val history = repository.history.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())

    private fun restored(key: String): List<SelectedDocument> {
        val names = saved.get<ArrayList<String>>("${key}Names").orEmpty()
        return saved.get<ArrayList<String>>(key).orEmpty().mapIndexed { index, value ->
            val uri = Uri.parse(value)
            SelectedDocument(uri, names.getOrNull(index) ?: uri.lastPathSegment.orEmpty())
        }
    }

    private val kinds = listOf("pdf", "image") + PdfOperation.entries.map { it.kind } +
        ImageOperation.entries.map { it.kind } + VideoOperation.entries.map { it.kind }
    private val fileKeys = kinds + listOf(PdfOperation.COMPARE, PdfOperation.SIGN).map { attachmentKey(it.kind) } +
        VideoOperation.entries.filter { it.hasAttachment }.map { attachmentKey(it.kind) }
    private val mutable = MutableStateFlow(WorkbenchState(fileKeys.associateWith(::restored), saved["quality"] ?: 80))
    val workbench = mutable.asStateFlow()

    suspend fun exifFormat(uri: Uri): String? = withContext(Dispatchers.IO) {
        try {
            documents.requireLocal(uri)
            val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            context.contentResolver.openInputStream(uri)?.use { BitmapFactory.decodeStream(it, null, bounds) }
            bounds.outMimeType?.removePrefix("image/")?.takeIf { it in setOf("jpeg", "png", "webp") }
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            null
        }
    }

    suspend fun readTextReport(record: JobRecord): String = loadJobReport(context, documents, record)

    suspend fun displayName(uri: Uri): String? = resolveDocumentName(context, uri)

    private fun saveSelection(kind: String, files: List<SelectedDocument>) {
        saved[kind] = ArrayList(files.map { it.uri.toString() })
        saved["${kind}Names"] = ArrayList(files.map { it.name })
        mutable.update { it.copy(inputs = it.inputs + (kind to files)) }
    }

    internal fun useSharedSources(kind: String, sources: List<SelectedDocument>): Boolean {
        if (kind !in kinds) return false
        val attachment = attachmentKey(kind)
        if (attachment in fileKeys) saveSelection(attachment, emptyList())
        saveSelection(kind, sources)
        report(null)
        return true
    }

    fun select(kind: String, selection: DocumentSelection) {
        if (mutable.value.busy) return
        if (kind !in fileKeys) return
        val max = if (kind == "pdf") 32 else ImageOperation.fromKind(kind)?.maxInputs ?: VideoOperation.fromKind(kind)?.maxSources ?: 1
        val existing = if (max > 1) mutable.value.selection(kind) else emptyList()
        val uris = selection.uris.distinct().filter { uri -> existing.none { it.uri == uri } }
        if (uris.isEmpty()) return
        if (existing.size + uris.size > max) {
            report(if (max == 1) "Choose one source file." else "Choose up to $max source files in total.")
            return
        }
        launchOperation {
            val additions = uris.map { uri ->
                repository.persist(uri, selection.flags and Intent.FLAG_GRANT_READ_URI_PERMISSION)
                SelectedDocument(uri, displayName(uri) ?: "Selected document")
            }
            saveSelection(kind, existing + additions)
        }
    }

    fun remove(kind: String, uri: Uri) {
        if (mutable.value.busy) return
        val files = mutable.value.selection(kind)
        saveSelection(kind, files.filterNot { it.uri == uri })
    }

    fun moveInput(kind: String, index: Int, delta: Int) {
        if (mutable.value.busy) return
        val list = mutable.value.selection(kind).toMutableList()
        if (index !in list.indices || index + delta !in list.indices) return
        list.add(index + delta, list.removeAt(index))
        saveSelection(kind, list)
    }

    fun setQuality(value: Int) {
        if (mutable.value.busy) return
        val quality = value.coerceIn(1, 100)
        saved["quality"] = quality
        mutable.update { it.copy(quality = quality) }
    }

    fun submit(
        kind: String, selection: DocumentSelection,
        options: PdfOptions? = null, imageOptions: ImageOptions? = null, password: String? = null,
        videoOptions: VideoOptions? = null, originTool: String? = null,
    ) {
        val current = mutable.value
        val extra = options?.requiresAdditionalInput == true || videoOptions?.operation?.hasAttachment == true
        val inputs = (current.selection(kind) + if (extra) current.selection(attachmentKey(kind)) else emptyList()).map { it.uri }
        val target = selection.uris.singleOrNull() ?: return
        launchOperation {
            require(kind in kinds && PdfOperation.fromKind(kind) == options?.operation) { "Choose the settings for this tool." }
            require(ImageOperation.fromKind(kind) == imageOptions?.operation) { "Choose the image settings for this tool." }
            if (extra) require(inputs.size == 2) { "Select both source files." }
            options?.validate()
            options?.operation?.validatePassword(password)
            imageOptions?.validate()
            val flags = Intent.FLAG_GRANT_WRITE_URI_PERMISSION or Intent.FLAG_GRANT_READ_URI_PERMISSION
            repository.persist(target, selection.flags and flags)
            val id = repository.enqueue(kind, inputs, target, current.quality, options, imageOptions = imageOptions,
                password = password, videoOptions = videoOptions, originTool = originTool)
            mutable.update { it.copy(queuedId = id) }
        }
    }

    private fun launchOperation(block: suspend () -> Unit) {
        if (mutable.value.busy) return
        mutable.update { it.copy(busy = true, error = null) }
        viewModelScope.launch {
            try {
                block()
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (error: Exception) {
                report(error.localizedMessage ?: "Toolbox could not access this document.")
            } finally {
                mutable.update { it.copy(busy = false) }
            }
        }
    }

    fun cancel(id: String) {
        viewModelScope.launch {
            try {
                repository.cancel(id)
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (error: Exception) {
                report(error.localizedMessage ?: "Could not cancel the job.")
            }
        }
    }

    fun report(message: String?) = mutable.update { it.copy(error = message) }
    fun acknowledgedQueue() = mutable.update { it.copy(queuedId = null) }
}
