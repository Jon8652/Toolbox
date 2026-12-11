package dev.toolbox.core.jobs

import android.net.Uri
import dev.toolbox.core.processing.ProcessingEngine
import dev.toolbox.core.processing.APK_ANALYZE
import dev.toolbox.core.processing.APK_EXTRACT
import dev.toolbox.core.processing.APK_MAX_BYTES
import dev.toolbox.core.processing.ApkSource
import dev.toolbox.core.processing.ApkToolsEngine
import dev.toolbox.core.processing.ConvertProcessor
import dev.toolbox.core.processing.ConvertOperation
import dev.toolbox.core.processing.ProcessingLimits
import dev.toolbox.core.processing.PdfOperation
import dev.toolbox.core.processing.PdfProcessor
import dev.toolbox.core.processing.PdfOptions
import dev.toolbox.core.processing.ImageOperation
import dev.toolbox.core.processing.ImageProcessor
import dev.toolbox.core.processing.ImageOptions
import dev.toolbox.core.processing.TextOperation
import dev.toolbox.core.processing.TextProcessor
import dev.toolbox.core.processing.TextRequest
import dev.toolbox.core.processing.VideoOperation
import dev.toolbox.core.processing.VideoOptions
import dev.toolbox.core.processing.VideoProcessor
import dev.toolbox.core.processing.validatePassword
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import org.json.JSONArray
import java.io.File
import java.io.IOException
import java.util.UUID

object JobSession {
    val id: String = UUID.randomUUID().toString()
    const val DIRECTORY = "toolbox-jobs"
}

internal fun inputUris(json: String): List<Uri> {
    val array = JSONArray(json)
    return List(array.length()) { Uri.parse(array.getString(it)) }
}

internal class PrivateJobInput(val password: String?, val options: PdfOptions?, val image: ImageOptions? = null,
                              val text: TextRequest? = null, val video: VideoOptions? = null,
                              val convert: dev.toolbox.core.processing.ConvertOptions? = null, val apkSource: ApkSource? = null)

internal class JobRunner(
    private val dao: JobDao,
    private val documents: LocalDocuments,
    private val scratchRoot: File,
    private val pdf: ProcessingEngine,
    private val image: ProcessingEngine,
    private val pdfProcessor: PdfProcessor,
    private val imageProcessor: ImageProcessor,
    private val textProcessor: TextProcessor,
    private val videoProcessor: VideoProcessor,
    private val convertProcessor: ConvertProcessor,
    private val apkTools: ApkToolsEngine,
) {
    suspend fun execute(id: String, privateInput: PrivateJobInput? = null, notify: suspend (JobRecord, Int) -> Unit) {
        if (dao.claim(id, JobSession.id) != 1) return
        val directory = File(File(scratchRoot, JobSession.id), id)
        try {
            val record = requireNotNull(dao.get(id))
            val inputs = inputUris(record.inputsJson)
            check(directory.mkdirs()) { "Could not prepare private working storage." }
            var last = -1
            suspend fun report(percent: Int) {
                currentCoroutineContext().ensureActive()
                if (percent <= last) return
                last = percent
                dao.progress(id, percent)
                notify(record, percent)
            }
            report(0)
            val operation = PdfOperation.fromKind(record.kind)
            val options = privateInput?.options ?: operation?.let { record.pdfOptions(it) }
            require(options?.operation == operation)
            operation?.validatePassword(privateInput?.password)
            val imageOp = ImageOperation.fromKind(record.kind)
            val imageOptions = privateInput?.image ?: imageOp?.let { record.imageOptions(it) }
            require(imageOptions?.operation == imageOp)
            val text = privateInput?.text
            require(text?.operation == TextOperation.fromKind(record.kind)) { "The editor input is no longer available. Submit the export again." }
            val videoOp = VideoOperation.fromKind(record.kind)
            val video = privateInput?.video ?: videoOp?.let { record.videoOptions(it) }
            require(video?.operation == videoOp)
            val conversion = ConvertOperation.fromKind(record.kind)?.let { op ->
                if (op.privateDraft) requireNotNull(privateInput?.convert?.takeIf { it.operation == op }) {
                    "The audio draft is no longer available. Submit the export again."
                } else decodeConvertSettings(op, requireNotNull(record.optionsJson) { "Missing conversion settings." })
            }
            var remaining = when {
                record.kind == APK_ANALYZE -> APK_MAX_BYTES
                conversion != null -> conversion.operation.inputLimit
                videoOp != null -> ProcessingLimits.VIDEO_BYTES
                record.kind == "image" || imageOptions != null -> ProcessingLimits.IMAGE_BYTES
                else -> ProcessingLimits.PDF_BYTES
            }
            val staged = inputs.mapIndexed { index, uri ->
                val file = File(directory, if (record.kind == APK_ANALYZE) "input-$index.apk" else "input-$index")
                remaining -= documents.stage(uri, file, remaining) { percent ->
                    report((index * 100 + percent) * 25 / (inputs.size * 100))
                }
                report((index + 1) * 25 / inputs.size)
                file
            }
            val result = File(directory, "result")
            val onProgress: suspend (Int) -> Unit = { report(25 + it.coerceIn(0, 100) * 60 / 100) }
            when {
                record.kind == APK_ANALYZE -> apkTools.analyze(staged.single(), result, onProgress)
                record.kind == APK_EXTRACT -> {
                    val source = requireNotNull(privateInput?.apkSource) { "The app selection expired. Choose the installed app again." }
                    apkTools.extract(source, result) { report(it.coerceIn(0, 100) * 85 / 100) }
                }
                conversion != null -> {
                    val settings = if (conversion.operation == ConvertOperation.PDF_PORTFOLIO) {
                        conversion.copy(portfolioNames = inputs.mapIndexed { index, uri ->
                            currentCoroutineContext().ensureActive()
                            documents.displayName(uri) ?: "Attachment-${index + 1}"
                        })
                    } else conversion
                    convertProcessor.process(settings, staged, result, onProgress)
                }
                video != null -> videoProcessor.processInputs(video, staged, result, onProgress)
                options != null -> pdfProcessor.processInputs(options, staged, privateInput?.password, result, onProgress)
                imageOptions != null -> imageProcessor.processInputs(imageOptions, staged, result, onProgress)
                text != null -> {
                    onProgress(5)
                    textProcessor.writeResult(text, result)
                    onProgress(100)
                }
                record.kind == "pdf" -> pdf.process(staged, result, record.quality, onProgress)
                record.kind == "image" -> image.process(staged, result, record.quality, onProgress)
                else -> error("Unknown processing tool.")
            }
            report(85)
            val allowEmpty = text != null || conversion?.outputExtension in listOf("txt", "md", "csv", "html")
            documents.publish(result, Uri.parse(record.output), allowEmpty = allowEmpty) { report(85 + it * 14 / 100) }
            // Publishing has committed. Do not let a late cancel change the result in history.
            withContext(NonCancellable) { dao.succeed(id) }
        } catch (cancelled: CancellationException) {
            withContext(NonCancellable) { dao.cancel(id) }
            throw cancelled
        } catch (exhausted: OutOfMemoryError) {
            withContext(NonCancellable) { dao.fail(id, "This device has insufficient memory for the selected files.") }
        } catch (failure: Exception) {
            val reason = when (failure) {
                is SecurityException -> "File access was revoked. Select the documents again."
                is IOException -> failure.localizedMessage ?: "File I/O failed. Check available space and document access."
                else -> failure.localizedMessage ?: "The processor could not complete this job."
            }
            withContext(NonCancellable) { dao.fail(id, reason.take(300)) }
        } finally {
            directory.deleteRecursively()
        }
    }
}
