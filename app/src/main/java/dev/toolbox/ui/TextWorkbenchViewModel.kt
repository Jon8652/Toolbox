package dev.toolbox.ui

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.ParcelFileDescriptor
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import dagger.hilt.android.lifecycle.HiltViewModel
import dagger.hilt.android.qualifiers.ApplicationContext
import dev.toolbox.core.jobs.JobRepository
import dev.toolbox.core.jobs.LocalDocuments
import dev.toolbox.core.processing.*
import dev.toolbox.feature.text.decodeText
import dev.toolbox.feature.text.TableData
import java.io.ByteArrayOutputStream
import javax.inject.Inject
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

internal data class TextEditorState(
    val request: TextRequest? = null,
    val result: String? = null,
    val busy: Boolean = false,
    val error: String? = null,
    val jobId: String? = null,
)

@HiltViewModel
internal class TextWorkbenchViewModel
@Inject
constructor(
    private val jobs: JobRepository,
    private val documents: LocalDocuments,
    private val processor: TextProcessor,
    @ApplicationContext private val context: Context,
) : ViewModel() {
    private val mutable = MutableStateFlow(TextEditorState())
    val state = mutable.asStateFlow()
    val history = jobs.history
    private val imported = mutableMapOf<Boolean, Uri>()
    private var work: Job? = null

    fun open(op: TextOperation) {
        if (mutable.value.request?.operation != op)
            mutable.value = TextEditorState(TextRequest(op, ""))
    }

    fun change(request: TextRequest) {
        if (mutable.value.busy) return
        if (
            request.source.length > TEXT_INPUT_LIMIT || request.comparison.length > TEXT_INPUT_LIMIT
        ) {
            report("Each input can contain up to 131,072 UTF-16 units.")
            return
        }
        mutable.update { it.copy(request = request, result = null, error = null, jobId = null) }
    }

    fun report(message: String) {
        mutable.update { it.copy(error = message) }
    }

    private fun launchWork(block: suspend () -> Unit) {
        if (mutable.value.busy) return
        mutable.update { it.copy(busy = true, error = null) }
        work =
            viewModelScope.launch {
                try {
                    block()
                } catch (ex: CancellationException) {
                    throw ex
                } catch (ex: Exception) {
                    report(ex.localizedMessage ?: "Could not finish the text operation.")
                } finally {
                    mutable.update { it.copy(busy = false) }
                }
            }
    }

    fun runTool() {
        val request = mutable.value.request ?: return
        launchWork {
            val result = withContext(Dispatchers.Default) { processor.transform(request) }
            mutable.update { it.copy(result = result) }
        }
    }

    fun importFile(selection: DocumentSelection, second: Boolean) {
        val uri = selection.uris.singleOrNull() ?: return
        val request = mutable.value.request ?: return
        launchWork {
            documents.requireLocal(uri)
            val text =
                withContext(Dispatchers.IO) {
                    val fd =
                        requireNotNull(context.contentResolver.openFileDescriptor(uri, "r")) {
                            "Could not open this file."
                        }
                    ParcelFileDescriptor.AutoCloseInputStream(fd).use { input ->
                        val limit = if (request.readsWorkbook) ProcessingLimits.WORKBOOK_BYTES else 4 * TEXT_INPUT_LIMIT
                        val bytes = ByteArrayOutputStream()
                        val buffer = ByteArray(8192)
                        while (true) {
                            ensureActive()
                            val size = input.read(buffer)
                            if (size == -1) break
                            require(bytes.size() + size <= limit) {
                                if (request.readsWorkbook) "Workbook imports are limited to 6 MiB."
                                else "Text imports are limited to 512 KiB."
                            }
                            bytes.write(buffer, 0, size)
                        }
                        if (request.readsWorkbook) TableData.importWorkbook(bytes.toByteArray())
                        else decodeText(bytes.toByteArray(), if (request.operation == TextOperation.ENCODING) request.inputEncoding else "UTF-8")
                    }
                }
            require(text.length <= TEXT_INPUT_LIMIT) {
                "The imported text exceeds 131,072 UTF-16 units."
            }
            jobs.persist(uri, selection.flags and Intent.FLAG_GRANT_READ_URI_PERMISSION)
            jobs.recordEditorImport(uri)
            imported[second] = uri
            mutable.update {
                it.copy(
                    request =
                        if (second) request.copy(comparison = text)
                        else request.copy(source = text),
                    result = null,
                    jobId = null,
                )
            }
        }
    }

    fun export(selection: DocumentSelection) {
        val uri = selection.uris.singleOrNull() ?: return
        val request = mutable.value.request ?: return
        launchWork {
            require(mutable.value.result != null) { "Run this tool before exporting." }
            require(uri !in imported.values) { "Choose a new file for this export." }
            jobs.persist(uri, selection.flags)
            val id =
                jobs.enqueue(request.operation.kind, emptyList(), uri, 100, textRequest = request)
            mutable.update { it.copy(jobId = id) }
        }
    }

    fun cancel(id: String?) {
        if (id == null) work?.cancel() else viewModelScope.launch { jobs.cancel(id) }
    }
}
