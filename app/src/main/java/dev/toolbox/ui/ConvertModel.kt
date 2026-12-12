package dev.toolbox.ui

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.provider.DocumentsContract
import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import dagger.hilt.android.lifecycle.HiltViewModel
import dagger.hilt.android.qualifiers.ApplicationContext
import dev.toolbox.core.jobs.JobDao
import dev.toolbox.core.jobs.JobRepository
import dev.toolbox.core.jobs.LocalDocuments
import dev.toolbox.core.jobs.Preset
import dev.toolbox.core.jobs.decodeConvertSettings
import dev.toolbox.core.jobs.toJobSettings
import dev.toolbox.core.processing.ConvertOperation
import dev.toolbox.core.processing.ConvertOptions
import dev.toolbox.core.processing.VideoOperation
import dev.toolbox.core.processing.VideoOptions
import dev.toolbox.feature.video.readVideoSourceProperties
import java.util.Locale
import javax.inject.Inject
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

internal const val CONVERT_BATCH_LIMIT = 16
private const val PRESET_GROUP = "convert:profiles"
private const val READ = Intent.FLAG_GRANT_READ_URI_PERMISSION
private const val WRITE = Intent.FLAG_GRANT_WRITE_URI_PERMISSION

internal data class ConvertScreenState(
    val options: ConvertOptions? = null,
    val files: List<SelectedDocument> = emptyList(),
    val submitted: List<String> = emptyList(),
    val busy: Boolean = false,
    val message: String? = null,
)

@HiltViewModel
internal class ConvertModel @Inject constructor(
    @ApplicationContext private val context: Context,
    private val jobs: JobRepository,
    private val dao: JobDao,
    private val documents: LocalDocuments,
    private val saved: SavedStateHandle,
) : ViewModel() {
    private val mutable = MutableStateFlow(ConvertScreenState())
    val state = mutable.asStateFlow()
    val history = jobs.history
    val presets = dao.presets(PRESET_GROUP)
    val folder = dao.outputFolder()

    fun open(kind: String) {
        if (mutable.value.options != null) return
        val op = when (kind) {
            "audio_batch" -> ConvertOperation.AUDIO_FORMAT
            "audio_batch_tags" -> ConvertOperation.AUDIO_TAGS
            else -> ConvertOperation.fromKind(kind) ?: ConvertOperation.entries.firstOrNull {
                it.kind.startsWith("convert_") && it.kind == saved.get<String>("operation")
            } ?: ConvertOperation.STRUCTURED
        }
        val draft = saved.get<String>("settings")?.let { runCatching { decodeConvertSettings(op,it) }.getOrNull() }
        val names = saved.get<ArrayList<String>>("names").orEmpty()
        val files = saved.get<ArrayList<String>>("sources").orEmpty().mapIndexed { i, uri ->
            SelectedDocument(Uri.parse(uri), names.getOrNull(i) ?: "Selected file")
        }
        mutable.value = ConvertScreenState(draft ?: ConvertOptions(op), files, saved.get<ArrayList<String>>("jobs").orEmpty())
    }

    fun change(options: ConvertOptions) {
        if (mutable.value.busy) return
        if (mutable.value.options?.operation != options.operation || mutable.value.options?.from != options.from)
            setFiles(emptyList())
        saved["operation"] = options.operation.kind
        saved["settings"] = runCatching { options.toJobSettings() }.getOrNull()
        mutable.update { it.copy(options = options, message = null) }
    }

    private fun setFiles(files: List<SelectedDocument>) {
        saved["sources"] = ArrayList(files.map { it.uri.toString() })
        saved["names"] = ArrayList(files.map(SelectedDocument::name))
        mutable.update { it.copy(files = files) }
    }

    fun useSharedSources(operation: ConvertOperation, sources: List<SelectedDocument>): Boolean {
        if (state.value.busy) return false
        open(operation.kind)
        change(ConvertOptions(operation))
        saved["jobs"] = arrayListOf<String>()
        mutable.update { it.copy(submitted = emptyList()) }
        setFiles(sources)
        return true
    }

    fun select(selection: DocumentSelection, limit: Int) = runOperation {
        val existing = if (limit == 1) emptyList() else state.value.files
        val additions = selection.uris.distinct().filterNot { uri -> existing.any { it.uri == uri } }
        require(existing.size + additions.size <= limit) { "Select up to $limit files." }
        val picked = withContext(Dispatchers.IO) {
            additions.map { uri ->
                jobs.persist(uri, selection.flags and READ)
                val name = resolveDocumentName(context, uri)
                SelectedDocument(uri, name?.take(255)?.takeIf(String::isNotBlank) ?: "Selected file")
            }
        }
        setFiles(existing + picked)
    }

    fun remove(uri: Uri) { if (!state.value.busy) setFiles(state.value.files.filterNot { it.uri == uri }) }

    fun move(index: Int, by: Int) {
        if (state.value.busy) return
        val files = state.value.files.toMutableList()
        if (index !in files.indices || index + by !in files.indices) return
        files.add(index + by, files.removeAt(index))
        setFiles(files)
    }

    fun chooseFolder(selection: DocumentSelection) = runOperation {
        val tree = selection.uris.single()
        withContext(Dispatchers.IO) { documents.persistFolder(tree,selection.flags) }
        dao.setOutputFolder(tree.toString())
    }

    fun forgetFolder() = runOperation { dao.clearOutputFolder() }

    fun savePreset(rawName: String) = runOperation {
        val name = rawName.trim()
        require(name.length in 1..64 && name.none(Char::isISOControl)) { "Enter a preset name of 1–64 characters." }
        val options = requireNotNull(state.value.options)
        val key = name.lowercase(Locale.ROOT)
        val inserted = dao.insertPreset(Preset("$PRESET_GROUP:$key", PRESET_GROUP, name, options.toJobSettings()))
        require(inserted != -1L) { "A preset already uses that name." }
        report("Saved preset · $name")
    }

    fun loadPreset(preset: Preset, permitted: List<ConvertOperation>) {
        if (state.value.busy) return
        runCatching {
            val data = org.json.JSONObject(preset.settingsJson)
            val op = requireNotNull(permitted.firstOrNull { it.kind == data.getString("kind") }) {
                "Open Conversion presets to use a preset for a different operation."
            }
            change(decodeConvertSettings(op, preset.settingsJson))
            report("Loaded preset · ${preset.name}")
        }.onFailure { report(it.message ?: "Could not load this preset.") }
    }

    fun deletePreset(preset: Preset) = runOperation { dao.deletePreset(preset.id, PRESET_GROUP) }

    fun submit(picked: DocumentSelection?, tree: Uri?, batch: Boolean, originTool: String, videoBitrateKbps: Int? = null) = runOperation {
        val initial = state.value
        val options = requireNotNull(initial.options)
        options.validate()
        val files = initial.files
        val groups = if (batch) {
            require(files.size in 1..CONVERT_BATCH_LIMIT && tree != null) { "Select the files and an output folder." }
            files.map(::listOf)
        } else listOf(files)
        require(groups.all { it.size in options.operation.minInputs..options.operation.maxInputs }) { "Choose the source files." }
        require((tree == null) != (picked == null)) { "Choose an output file or a folder." }
        if (picked != null) jobs.persist(picked.uris.single(), picked.flags and (READ or WRITE))
        // When a provider refused a later destination, retry only the remaining inputs and keep
        // prior submissions visible and cancellable. Bound the IDs retained in saved activity state.
        val ids = if (batch) initial.submitted.takeLast(CONVERT_BATCH_LIMIT - groups.size).toMutableList() else mutableListOf()
        for (group in groups) {
            // Complete delivery or cleanup of each newly created document as a single step.
            val id = withContext(Dispatchers.IO + NonCancellable) {
                // Read each shared clip independently. Mixed resolutions and source bitrates are common.
                val compression = if (originTool == VideoOperation.COMPRESS.kind) {
                    val rate = videoBitrateKbps ?: readVideoSourceProperties(context, group.single().uri)?.compressionKbps ?: 640
                    VideoOptions(VideoOperation.COMPRESS, bitrateKbps = rate)
                } else null
                val output = picked?.uris?.single() ?: documents.createInFolder(requireNotNull(tree),
                    compression?.outputMime ?: options.outputMime,
                    conversionFileName(group.first().name, compression?.outputName ?: options.outputName))
                try {
                    if (compression != null) {
                        jobs.enqueue(compression.operation.kind, listOf(group.single().uri), output, 80, videoOptions = compression)
                    } else {
                        jobs.enqueue(options.operation.kind, group.map(SelectedDocument::uri), output, 80,
                            convertOptions = options, originTool = originTool)
                    }
                } catch (error: Exception) {
                    if (tree != null) {
                        runCatching { DocumentsContract.deleteDocument(context.contentResolver, output) }.onFailure(error::addSuppressed)
                    }
                    throw error
                }
            }
            ids += id
            saved["jobs"] = ArrayList(ids)
            mutable.update { it.copy(submitted = ids.toList()) }
            if (batch) setFiles(state.value.files.filterNot { it == group.first() })
        }
    }

    fun cancel(id: String) { viewModelScope.launch { jobs.cancel(id) } }
    fun report(message: String?) = mutable.update { it.copy(message = message) }

    private fun runOperation(block: suspend () -> Unit) {
        if (mutable.value.busy) return
        mutable.update { it.copy(busy = true, message = null) }
        viewModelScope.launch {
            try {
                block()
            } catch (error: CancellationException) {
                throw error
            } catch (error: Exception) {
                report(error.localizedMessage ?: "Could not access this conversion.")
            } finally { mutable.update { it.copy(busy = false) } }
        }
    }
}

internal fun conversionFileName(sourceName: String, defaultName: String): String {
    val stem = sourceName.substringBeforeLast('.', sourceName)
        .filterNot { it.isISOControl() || it in "\\/:*?\"<>|" }.trim(' ', '.').take(64).trimEnd()
    return if (stem.isEmpty()) defaultName else "$stem-$defaultName"
}
