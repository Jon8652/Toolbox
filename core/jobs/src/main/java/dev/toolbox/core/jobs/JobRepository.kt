package dev.toolbox.core.jobs

import android.app.NotificationManager
import android.content.ClipData
import android.content.Context
import android.content.Intent
import android.net.Uri
import androidx.core.content.ContextCompat
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import dagger.hilt.android.qualifiers.ApplicationContext
import dev.toolbox.core.processing.ProcessingEngine
import dev.toolbox.core.processing.APK_ANALYZE
import dev.toolbox.core.processing.APK_EXTRACT
import dev.toolbox.core.processing.ApkSource
import dev.toolbox.core.processing.ApkToolsEngine
import dev.toolbox.core.processing.ConvertOperation
import dev.toolbox.core.processing.ConvertOptions
import dev.toolbox.core.processing.ConvertProcessor
import dev.toolbox.core.processing.PdfOperation
import dev.toolbox.core.processing.PdfOptions
import dev.toolbox.core.processing.PdfProcessor
import dev.toolbox.core.processing.ImageOperation
import dev.toolbox.core.processing.ImageOptions
import dev.toolbox.core.processing.ImageProcessor
import dev.toolbox.core.processing.TextOperation
import dev.toolbox.core.processing.TextProcessor
import dev.toolbox.core.processing.TextRequest
import dev.toolbox.core.processing.VideoOperation
import dev.toolbox.core.processing.VideoOptions
import dev.toolbox.core.processing.VideoProcessor
import dev.toolbox.core.processing.validatePassword
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.job
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import org.json.JSONArray
import java.io.File
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import javax.inject.Inject
import javax.inject.Named
import javax.inject.Singleton

@Singleton
class JobRepository @Inject constructor(
    @ApplicationContext private val context: Context,
    private val dao: JobDao,
    private val documents: LocalDocuments,
    @Named("pdf") pdf: ProcessingEngine,
    @Named("image") image: ProcessingEngine,
    pdfProcessor: PdfProcessor,
    imageProcessor: ImageProcessor,
    textProcessor: TextProcessor,
    videoProcessor: VideoProcessor,
    convertProcessor: ConvertProcessor,
    apkTools: ApkToolsEngine,
) {
    private val scratchRoot = File(context.cacheDir, JobSession.DIRECTORY)
    private val privateInputs = ConcurrentHashMap<String, PrivateJobInput>()
    private val runner = JobRunner(dao, documents, scratchRoot, pdf, image, pdfProcessor, imageProcessor, textProcessor, videoProcessor, convertProcessor, apkTools)
    private val execution = Mutex()
    private val grants = Mutex()
    private val running = ConcurrentHashMap<String, Job>()
    private val started = AtomicBoolean()
    val history: Flow<List<JobRecord>> = dao.history()

    fun initialize() {
        if (!started.compareAndSet(false, true)) return
        JobService.createChannel(context)
        CoroutineScope(SupervisorJob() + Dispatchers.IO).launch { recover() }
        val maintenance = PeriodicWorkRequestBuilder<ScratchCleanupWorker>(1, TimeUnit.DAYS).build()
        WorkManager.getInstance(context).enqueueUniquePeriodicWork(
            "toolbox-private-storage-maintenance", ExistingPeriodicWorkPolicy.KEEP, maintenance,
        )
    }

    private suspend fun recover() {
        dao.interruptPreviousProcess(JobSession.id)
        scratchRoot.listFiles()?.filter { it.name != JobSession.id }?.forEach { it.deleteRecursively() }
    }

    suspend fun persist(uri: Uri, flags: Int) = withContext(Dispatchers.IO) {
        grants.withLock { documents.persist(uri, flags) }
    }

    suspend fun recordEditorImport(uri: Uri) {
        documents.requireLocal(uri)
        dao.recordImport(EditorImport(uri.toString(), System.currentTimeMillis()))
    }

    suspend fun enqueueApkAnalysis(input: Uri, output: Uri): String =
        enqueue(APK_ANALYZE, listOf(input), output, 100)

    suspend fun enqueueApkExtraction(app: ApkSource, output: Uri): String =
        enqueue(APK_EXTRACT, emptyList(), output, 100, apkSource = app)

    suspend fun enqueue(
        kind: String, inputs: List<Uri>, output: Uri, quality: Int, pdfOptions: PdfOptions? = null,
        imageOptions: ImageOptions? = null, password: String? = null, textRequest: TextRequest? = null,
        videoOptions: VideoOptions? = VideoOperation.fromKind(kind)?.let { VideoOptions(it) },
        convertOptions: ConvertOptions? = null, apkSource: ApkSource? = null, originTool: String? = null,
    ): String =
        withContext(Dispatchers.IO) {
            val operation = PdfOperation.fromKind(kind)
            val imageOperation = ImageOperation.fromKind(kind)
            val textOperation = TextOperation.fromKind(kind)
            require(textRequest?.operation == textOperation) { "Text settings must match the selected tool." }
            textRequest?.validate()
            require(pdfOptions?.operation == operation) { "PDF settings must match the selected tool." }
            require(imageOptions?.operation == imageOperation) { "Image settings must match the selected tool." }
            require(password == null || operation != null)
            operation?.validatePassword(password)
            pdfOptions?.validate()
            imageOptions?.validate()
            require(videoOptions?.operation == VideoOperation.fromKind(kind)) { "Video settings must match the selected operation." }
            videoOptions?.validate()
            require(convertOptions?.operation == ConvertOperation.fromKind(kind)) { "Conversion settings must match the selected tool." }
            convertOptions?.validate()
            require((kind == APK_EXTRACT) == (apkSource != null)) { "Choose an installed app to extract." }
            when (kind) {
                APK_ANALYZE -> require(inputs.size == 1) { "Choose one APK to analyze." }
                APK_EXTRACT -> require(inputs.isEmpty()) { "APK extraction uses the selected installed app." }
                "pdf" -> require(inputs.size in 2..32) { "Choose between 2 and 32 PDFs." }
                "image" -> require(inputs.size == 1) { "Choose one image." }
                else -> {
                    when {
                        convertOptions != null -> require(inputs.size in convertOptions.operation.minInputs..convertOptions.operation.maxInputs) { "Choose the required conversion inputs." }
                        imageOptions != null -> imageOptions.validateInputCount(inputs.size)
                        operation != null -> require(inputs.size == if (pdfOptions?.requiresAdditionalInput == true) 2 else 1) { "Choose the required input files." }
                        textOperation != null -> require(inputs.isEmpty()) { "The text editor supplies its input directly." }
                        videoOptions != null -> {
                            val op = videoOptions.operation
                            val mainInputs = inputs.size - if (op.hasAttachment) 1 else 0
                            require(mainInputs in op.minSources..op.maxSources) { "Select the required video sources and attachment." }
                        }
                        else -> error("Unknown processing tool.")
                    }
                }
            }
            require(quality in 1..100) { "Quality must be between 1 and 100." }
            require(output !in inputs) { "Choose a different document for the output." }
            inputs.forEach(documents::requireLocal)
            documents.requireLocal(output)
            JobService.createChannel(context)
            val manager = requireNotNull(context.getSystemService(NotificationManager::class.java))
            require(manager.areNotificationsEnabled() &&
                (manager.getNotificationChannel(JobService.CHANNEL_ID)?.importance ?: 0) > NotificationManager.IMPORTANCE_NONE
            ) { "Enable Toolbox processing notifications before starting a job." }
            val id = UUID.randomUUID().toString()
            val read = Intent.FLAG_GRANT_READ_URI_PERMISSION
            val write = Intent.FLAG_GRANT_WRITE_URI_PERMISSION
            // Once recorded, hand the job to the service even if the originating screen closes.
            withContext(NonCancellable) {
                grants.withLock {
                    inputs.forEach { documents.persist(it, read) }
                    documents.persist(output, read or write)
                    // Filled values and handwritten signatures are transient, just like the password.
                    val privateOptions = pdfOptions?.takeIf { it.operation in setOf(PdfOperation.FILL_FORM, PdfOperation.SIGN, PdfOperation.EDIT_TEXT) }
                    val privateImage = imageOptions?.takeIf { it.value.isNotEmpty() || it.points.isNotEmpty() }
                    val privateVideo = videoOptions?.takeIf { it.text.isNotEmpty() }
                    val privateAudio = convertOptions?.takeIf { it.operation.privateDraft }
                    val settings = if (privateOptions != null || privateImage != null || privateVideo != null || privateAudio != null) null
                        else pdfOptions?.toJobSettings() ?: imageOptions?.toJobSettings() ?: videoOptions?.toJobSettings() ?: convertOptions?.toJobSettings()
                    dao.insert(JobRecord(id, kind, JSONArray(inputs.map(Uri::toString)).toString(),
                        output.toString(), quality, JobSession.id, optionsJson = settings, originTool = originTool?.takeUnless { it == kind }))
                    if (privateOptions != null || password != null || textRequest != null || privateImage != null || privateVideo != null || privateAudio != null || apkSource != null) {
                        privateInputs[id] = PrivateJobInput(password, privateOptions, privateImage, textRequest, privateVideo, privateAudio, apkSource)
                    }
                }
                try {
                    val intent = Intent(context, JobService::class.java).putExtra(JobService.JOB_ID, id)
                    // A sender's temporary read grant may end when the receiving activity finishes.
                    // Give the running service its own grant for the files it still needs to stage.
                    if (inputs.isNotEmpty()) {
                        intent.clipData = ClipData.newRawUri("Toolbox input", inputs.first()).apply {
                            inputs.drop(1).forEach { addItem(ClipData.Item(it)) }
                        }
                        intent.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                    }
                    ContextCompat.startForegroundService(context, intent)
                } catch (failure: Exception) {
                    privateInputs.remove(id)
                    dao.fail(id, "Android could not start the foreground service. Open Toolbox and retry.")
                    throw failure
                }
            }
            id
        }

    suspend fun cancel(id: String) = withContext(Dispatchers.IO) {
        dao.cancelQueued(id)
        privateInputs.remove(id)
        running[id]?.cancel()
        Unit
    }

    internal suspend fun execute(id: String, progress: suspend (JobRecord, Int) -> Unit) =
        withContext(Dispatchers.IO) {
            val task = currentCoroutineContext().job
            if (running.putIfAbsent(id, task) != null) return@withContext
            try {
                execution.withLock { runner.execute(id, privateInputs.remove(id), progress) }
            } catch (cancelled: CancellationException) {
                withContext(NonCancellable) { dao.cancel(id) }
                throw cancelled
            } finally {
                running.remove(id, task)
            }
        }

    internal suspend fun fail(id: String, reason: String) {
        privateInputs.remove(id)
        dao.fail(id, reason)
    }

    internal suspend fun maintain() = withContext(Dispatchers.IO) {
        recover()
        grants.withLock {
            val protected = dao.bookmarkedUris().toMutableSet()
            for (job in dao.active()) {
                for (uri in inputUris(job.inputsJson) + Uri.parse(job.output)) {
                    protected.add(uri.toString())
                    documents.parentTree(uri)?.let { protected.add(it.toString()) }
                }
            }
            val resolver = context.contentResolver
            val cutoff = System.currentTimeMillis() - TimeUnit.DAYS.toMillis(7)
            for (grant in resolver.persistedUriPermissions) {
                if (grant.persistedTime >= cutoff || grant.uri.toString() in protected) continue
                var flags = 0
                if (grant.isReadPermission) flags = flags or Intent.FLAG_GRANT_READ_URI_PERMISSION
                if (grant.isWritePermission) flags = flags or Intent.FLAG_GRANT_WRITE_URI_PERMISSION
                try {
                    resolver.releasePersistableUriPermission(grant.uri, flags)
                } catch (_: SecurityException) {
                    // Android or the user can revoke a grant between the snapshot and this call.
                }
            }
        }
    }
}
