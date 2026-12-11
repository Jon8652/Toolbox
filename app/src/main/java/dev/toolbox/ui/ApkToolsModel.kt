package dev.toolbox.ui

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Bundle
import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import dagger.hilt.android.lifecycle.HiltViewModel
import dagger.hilt.android.qualifiers.ApplicationContext
import dev.toolbox.core.jobs.JobRecord
import dev.toolbox.core.jobs.JobRepository
import dev.toolbox.core.jobs.LocalDocuments
import dev.toolbox.core.processing.APK_ANALYZE
import dev.toolbox.core.processing.APK_EXTRACT
import dev.toolbox.core.processing.ApkSource
import dev.toolbox.core.processing.ApkToolsEngine
import javax.inject.Inject
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

internal data class ApkScreenState(
    val input: SelectedDocument? = null,
    val app: ApkSource? = null,
    val apps: List<ApkSource>? = null,
    val report: String? = null,
    val busy: Boolean = false,
    val message: String? = null,
)

@HiltViewModel
internal class ApkToolsModel @Inject constructor(
    @ApplicationContext private val context: Context,
    private val engine: ApkToolsEngine,
    private val jobs: JobRepository,
    private val documents: LocalDocuments,
    private val saved: SavedStateHandle,
) : ViewModel() {
    private val mutable = MutableStateFlow(ApkScreenState(
        input = saved.get<String>("input")?.let { SelectedDocument(Uri.parse(it), saved["name"] ?: "Selected APK") },
        app = saved.get<Bundle>("app")?.let { snapshot ->
            val pkg = snapshot.getString("package") ?: return@let null
            ApkSource(packageName = pkg, label = snapshot.getString("label") ?: pkg,
                versionCode = snapshot.getLong("version"), lastUpdateTime = snapshot.getLong("updated"),
                splitNames = snapshot.getStringArrayList("splits").orEmpty())
        },
    ))
    val state = mutable.asStateFlow()
    val lastJob = combine(jobs.history, saved.getStateFlow<String?>("job", null)) { records, id ->
        records.firstOrNull { it.id == id }
    }

    fun loadApps() = operate {
        val apps = engine.apps()
        mutable.update { it.copy(apps = apps) }
    }

    fun chooseInput(selection: DocumentSelection) = operate {
        val uri = selection.uris.single()
        jobs.persist(uri, selection.flags and Intent.FLAG_GRANT_READ_URI_PERMISSION)
        val name = resolveDocumentName(context, uri)?.take(255) ?: "Selected APK"
        saved["input"] = uri.toString()
        saved["name"] = name
        mutable.update { it.copy(input = SelectedDocument(uri, name)) }
    }

    fun chooseApp(app: ApkSource?) {
        if (mutable.value.busy) return
        saved["app"] = app?.let {
            Bundle().apply {
                putString("package", it.packageName)
                putString("label", it.label)
                putLong("version", it.versionCode)
                putLong("updated", it.lastUpdateTime)
                putStringArrayList("splits", ArrayList(it.splitNames))
            }
        }
        mutable.update { it.copy(app = app, message = null) }
    }

    fun submit(kind: String, selection: DocumentSelection) = operate {
        val output = selection.uris.single()
        val selected = mutable.value
        require(kind == APK_ANALYZE && selected.input != null || kind == APK_EXTRACT && selected.app != null) {
            "Select a source before choosing a destination."
        }
        require(output != selected.input?.uri) { "Choose a new file for the report." }
        jobs.persist(output, selection.flags and (Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION))
        saved["job"] = if (kind == APK_ANALYZE) jobs.enqueueApkAnalysis(requireNotNull(selected.input).uri, output)
            else jobs.enqueueApkExtraction(requireNotNull(selected.app), output)
    }

    fun cancel(id: String) { viewModelScope.launch { jobs.cancel(id) } }

    fun openReport(record: JobRecord) = operate {
        val text = loadJobReport(context, documents, record)
        mutable.update { it.copy(report = text.ifEmpty { "The report is empty." }) }
    }

    fun closeReport() = mutable.update { it.copy(report = null) }

    fun report(message: String) = mutable.update { it.copy(message = message) }

    private fun operate(block: suspend () -> Unit) {
        if (mutable.value.busy) return
        mutable.update { it.copy(busy = true, message = null) }
        viewModelScope.launch {
            try {
                block()
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                report(e.localizedMessage ?: "Could not complete the APK operation.")
            } finally {
                mutable.update { it.copy(busy = false) }
            }
        }
    }
}

