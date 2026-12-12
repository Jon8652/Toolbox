package dev.toolbox.core.jobs

import android.content.ContentProvider
import android.content.ContentResolver
import android.content.ContentValues
import android.content.pm.ProviderInfo
import android.database.Cursor
import android.database.MatrixCursor
import android.net.Uri
import android.os.ParcelFileDescriptor
import android.provider.DocumentsContract
import androidx.room.Room
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.filters.SdkSuppress
import androidx.test.platform.app.InstrumentationRegistry
import dev.toolbox.core.processing.PdfOperation
import dev.toolbox.core.processing.PdfOptions
import dev.toolbox.core.processing.PdfProcessor
import dev.toolbox.core.processing.ImageProcessor
import dev.toolbox.core.processing.CollagePlacement
import dev.toolbox.core.processing.ImageOperation
import dev.toolbox.core.processing.ImageOptions
import dev.toolbox.core.processing.TextOperation
import dev.toolbox.core.processing.TextProcessor
import dev.toolbox.core.processing.TextRequest
import dev.toolbox.core.processing.VideoOperation
import dev.toolbox.core.processing.VideoOptions
import dev.toolbox.core.processing.VideoProcessor
import dev.toolbox.core.processing.ConvertProcessor
import dev.toolbox.core.processing.ConvertOperation
import dev.toolbox.core.processing.ConvertOptions
import dev.toolbox.core.processing.ProcessingEngine
import dev.toolbox.core.processing.APK_ANALYZE
import dev.toolbox.core.processing.APK_EXTRACT
import dev.toolbox.core.processing.ApkSource
import dev.toolbox.core.processing.ApkToolsEngine
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.runBlocking
import org.json.JSONArray
import org.junit.After
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import java.io.File
import java.io.FileNotFoundException
import java.util.UUID

@RunWith(AndroidJUnit4::class)
@SdkSuppress(minSdkVersion = 29) // ContentResolver.wrap(ContentProvider)
class JobExecutionTest {
    private val selectedApp = ApkSource("dev.toolbox", "Toolbox", 10, 123L, emptyList())
    private val context = InstrumentationRegistry.getInstrumentation().targetContext
    private lateinit var database: JobDatabase
    private lateinit var directory: File
    private lateinit var input: File
    private lateinit var secondInput: File
    private lateinit var output: File
    private lateinit var documents: LocalDocuments
    private lateinit var runner: JobRunner
    private val processedOptions = mutableListOf<PdfOptions>()
    private val imageRequests = mutableListOf<ImageOptions>()
    private val videoRequests = mutableListOf<VideoOptions>()
    private var portfolioNames: List<String>? = null
    private val authority = "com.android.externalstorage.documents"
    private fun uri(id: String): Uri = DocumentsContract.buildDocumentUri(authority, id)

    @Before fun setUp() {
        database = Room.inMemoryDatabaseBuilder(context, JobDatabase::class.java).build()
        directory = File(context.cacheDir, "job-test-" + UUID.randomUUID()).apply { mkdirs() }
        input = File(directory, "input").apply { writeBytes(ByteArray(400_000) { (it % 127).toByte() }) }
        output = File(directory, "output").apply { createNewFile() }
        secondInput = File(directory, "second").apply { writeText("Second image fixture") }
        val provider = FixtureProvider(mapOf("input" to input, "second" to secondInput, "output" to output))
        provider.attachInfo(context, ProviderInfo().also { it.authority = authority })
        documents = LocalDocuments(ContentResolver.wrap(provider)) { selected, _ ->
            selected in listOf(uri("input"), uri("second"), uri("output"))
        }
        val copy = ProcessingEngine { files, result, _, report ->
            files.single().inputStream().use { source -> result.outputStream().use { source.copyTo(it) } }
            report(100)
        }
        val pdfProcessor = object : PdfProcessor {
            override suspend fun process(options: PdfOptions, input: File, output: File, progress: suspend (Int) -> Unit) =
                error("The runner should dispatch the complete source list.")
            override suspend fun processInputs(options: PdfOptions, inputs: List<File>, password: String?, output: File, progress: suspend (Int) -> Unit) {
                assertEquals(if (options.requiresAdditionalInput) 2 else 1, inputs.size)
                inputs.forEach { assertArrayEquals(input.readBytes(), it.readBytes()) }
                assertEquals(if (options.operation.needsPassword) "secret-fixture" else null, password)
                processedOptions += options
                output.writeText(options.operation.kind)
                progress(100)
            }
        }
        val imageProcessor = object : ImageProcessor {
            override suspend fun process(options: ImageOptions, input: File, output: File, progress: suspend (Int) -> Unit) =
                error("Dispatch the complete image selection.")

            override suspend fun processInputs(options: ImageOptions, inputs: List<File>, output: File, progress: suspend (Int) -> Unit) {
                assertArrayEquals(input.readBytes(), inputs.first().readBytes())
                if (options.operation.maxInputs > 1) {
                    assertEquals(2, inputs.size)
                    assertArrayEquals(secondInput.readBytes(), inputs[1].readBytes())
                } else assertEquals(1, inputs.size)
                imageRequests += options
                output.writeText(options.toJobSettings())
                progress(100)
            }
        }
        runner = JobRunner(database.jobs(), documents, File(directory, "work"), copy, copy, pdfProcessor, imageProcessor,
            TextProcessor { it.source.uppercase() },
            object : VideoProcessor {
                override suspend fun process(operation: VideoOperation, input: File, output: File, progress: suspend (Int) -> Unit) =
                    error("Dispatch the settings and ordered inputs.")

                override suspend fun processInputs(options: VideoOptions, inputs: List<File>, output: File, progress: suspend (Int) -> Unit) {
                    assertArrayEquals(input.readBytes(), inputs.first().readBytes())
                    if (options.operation.hasAttachment || options.operation.maxSources > 1) {
                        assertEquals(2, inputs.size)
                        assertArrayEquals(secondInput.readBytes(), inputs.last().readBytes())
                    } else assertEquals(1, inputs.size)
                    videoRequests += options
                    output.writeText(options.operation.kind)
                    progress(100)
                }
            }, ConvertProcessor { options, sources, result, progress ->
                if (options.operation == ConvertOperation.PDF_PORTFOLIO) portfolioNames = options.portfolioNames
                assertArrayEquals(input.readBytes(), sources.first().readBytes())
                if (options.operation.maxInputs > 1) {
                    assertEquals(2, sources.size)
                    assertArrayEquals(secondInput.readBytes(), sources.last().readBytes())
                } else assertEquals(1, sources.size)
                result.writeText(if (options.operation.privateDraft) options.audioNotes + options.audioTags else options.toJobSettings())
                progress(100)
            }, object : ApkToolsEngine {
                override suspend fun apps() = listOf(selectedApp)
                override suspend fun analyze(input: File, output: File, onProgress: suspend (Int) -> Unit) {
                    assertEquals("apk", input.extension)
                    assertArrayEquals(this@JobExecutionTest.input.readBytes(), input.readBytes())
                    output.writeText("Analyzed the staged APK")
                    onProgress(100)
                }
                override suspend fun extract(app: ApkSource, output: File, onProgress: suspend (Int) -> Unit) {
                    assertEquals(selectedApp, app)
                    input.copyTo(output)
                    onProgress(100)
                }
            })
    }

    @After fun tearDown() {
        database.close()
        directory.deleteRecursively()
    }

    @Test fun apkAnalysisStagesTheSourceAndPublishesAReport() = runBlocking {
        val id = queued(APK_ANALYZE)
        val progress = mutableListOf<Int>()
        runner.execute(id) { _, step -> progress += step }
        assertEquals("succeeded", database.jobs().get(id)?.status)
        assertEquals("Analyzed the staged APK", output.readText())
        assertEquals(progress.distinct().sorted(), progress)
        assertTrue(progress.any { it in 1..99 })
    }

    @Test fun portfolioReadsOrderedDisplayNamesAtExecutionAndKeepsThemOutOfHistory() = runBlocking {
        val options = ConvertOptions(ConvertOperation.PDF_PORTFOLIO)
        val id = queued(options.operation.kind, options.toJobSettings(), sources = listOf("input", "second"))
        runner.execute(id) { _, _ -> }
        val record = requireNotNull(database.jobs().get(id))
        assertEquals(record.error, "succeeded", record.status)
        assertEquals(listOf("Field notes.txt", "Attachment-2"), portfolioNames)
        assertFalse(record.optionsJson.orEmpty().contains("Field notes"))
        assertEquals(record.optionsJson, output.readText())
    }

    @Test fun apkExtractionRequiresItsSelectedAppAndPublishesOnlyTheResult() = runBlocking {
        val expired = queued(APK_EXTRACT, count = 0)
        runner.execute(expired) { _, _ -> }
        assertEquals("failed", database.jobs().get(expired)?.status)
        assertEquals(0L, output.length())
        val id = queued(APK_EXTRACT, count = 0)
        runner.execute(id, PrivateJobInput(null, null, apkSource = selectedApp)) { _, _ -> }
        val record = requireNotNull(database.jobs().get(id))
        assertEquals("succeeded", record.status)
        assertEquals("[]", record.inputsJson)
        assertNull(record.optionsJson)
        assertArrayEquals(input.readBytes(), output.readBytes())
    }

    private suspend fun queued(kind: String = "image", settings: String? = null, count: Int = 1,
                               sources: List<String> = List(count) { "input" }): String {
        val id = UUID.randomUUID().toString()
        database.jobs().insert(JobRecord(
            id, kind, JSONArray(sources.map { uri(it).toString() }).toString(),
            uri("output").toString(), 80, JobSession.id, optionsJson = settings,
        ))
        return id
    }

    @Test fun eachPdfJobRestoresItsOwnParametersAndDispatchesThroughTheFileRunner() = runBlocking {
        val requests = PdfOperation.entries.map { operation ->
            when (operation) {
                PdfOperation.EXTRACT, PdfOperation.DELETE, PdfOperation.REORDER -> PdfOptions(operation, pages = "3,1-2")
                PdfOperation.SPLIT_RANGES -> PdfOptions(operation, pages = "3;1-2")
                PdfOperation.ROTATE -> PdfOptions(operation, pages = "2-3", degrees = 270)
                PdfOperation.CROP -> PdfOptions(operation, pages = "3", margins = listOf(2.5f, 1f, 3f, 4.25f))
                PdfOperation.INSERT_BLANK -> PdfOptions(operation, position = 2)
                PdfOperation.SPLIT_COUNT -> PdfOptions(operation, chunkSize = 3)
                PdfOperation.RENDER -> PdfOptions(operation, pages = "2", dpi = 144)
                PdfOperation.SPLIT_SIZE -> PdfOptions(operation, value = "400")
                PdfOperation.METADATA -> PdfOptions(operation, value = "Title=Test")
                PdfOperation.BOOKMARKS -> PdfOptions(operation, value = "1 | Chapter")
                PdfOperation.FILL_FORM -> PdfOptions(operation, value = "Name=Test")
                PdfOperation.EDIT_TEXT -> PdfOptions(operation, pages = "2", findText = "Old", replacementText = "New")
                PdfOperation.SIGN -> PdfOptions(operation, pages = "2", mode = "image")
                PdfOperation.ANNOTATE -> PdfOptions(operation, pages = "2", mode = "text", value = "Fixture")
                PdfOperation.WATERMARK -> PdfOptions(operation, pages = "1", value = "Draft")
                PdfOperation.HEADER_FOOTER -> PdfOptions(operation, pages = "2", mode = "footer", value = "{page}")
                PdfOperation.REDACT -> PdfOptions(operation, pages = "1", region = listOf(0f, 0.1f, 0.5f, 0.8f))
                else -> PdfOptions(operation)
            }
        }
        for (request in requests) {
            output.writeBytes(byteArrayOf())
            val memoryOnly = request.operation in setOf(PdfOperation.SIGN, PdfOperation.FILL_FORM, PdfOperation.EDIT_TEXT)
            val settings = if (memoryOnly) null else request.toJobSettings()
            val ephemeral = PrivateJobInput(if (request.operation.needsPassword) "secret-fixture" else null, request.takeIf { memoryOnly })
            val id = queued(request.operation.kind, settings, if (request.requiresAdditionalInput) 2 else 1)
            runner.execute(id, ephemeral) { _, _ -> }
            val record = requireNotNull(database.jobs().get(id))
            assertEquals(record.error, "succeeded", record.status)
            assertEquals(100, record.progress)
            if (memoryOnly) assertNull(record.optionsJson) else assertEquals(request, record.pdfOptions(request.operation))
            assertFalse(record.optionsJson.orEmpty().contains("secret-fixture"))
            assertEquals(request.operation.kind, output.readText())
        }
        assertEquals(requests, processedOptions)
    }

    @Test fun imageSettingsSurviveQueueDispatch() = runBlocking {
        val requests = ImageOperation.entries.map { operation ->
            when (operation) {
                ImageOperation.RESIZE -> ImageOptions(operation, 20, 30)
                ImageOperation.UPSCALE -> ImageOptions(operation, amount = 3f, mode = "pixel")
                ImageOperation.ROTATE -> ImageOptions(operation, degrees = 180)
                ImageOperation.FLIP -> ImageOptions(operation, axis = "vertical")
                ImageOperation.CROP -> ImageOptions(operation, region = listOf(0f, 0.5f, 1f, 1f))
                ImageOperation.CONVERT -> ImageOptions(operation, format = "webp", quality = 75)
                ImageOperation.ADJUST -> ImageOptions(operation, mode = "exposure", amount = -1.5f)
                ImageOperation.MASK -> ImageOptions(operation, mode = "keep", points = "0,0 1,0 1,1")
                ImageOperation.CHROMA_KEY -> ImageOptions(operation, color = "#00FF21", amount = 0.25f)
                ImageOperation.DRAW -> ImageOptions(operation, points = "0,0 1,1", amount = 8f)
                ImageOperation.TEXT_OVERLAY, ImageOperation.WATERMARK -> ImageOptions(operation, value = "Personal caption")
                ImageOperation.PERSPECTIVE, ImageOperation.SCAN -> ImageOptions(operation, points = "0,0 1,0 1,1 0,1")
                ImageOperation.COLOR_PICKER -> ImageOptions(operation, points = "0.25,0.75")
                ImageOperation.EXIF_EDIT -> ImageOptions(operation, value = "Artist=Personal name")
                ImageOperation.COLLAGE -> ImageOptions(operation, width = 96, height = 64, columns = 3,
                    placements = listOf(CollagePlacement(.22f, .53f, 1.5f, 1), CollagePlacement(.9f, .78f, 3f, 3)))
                ImageOperation.CONTACT_SHEET -> ImageOptions(operation, width = 96, height = 64, columns = 3)
                ImageOperation.BATCH -> ImageOptions(operation, mode = "rotate", degrees = 270)
                ImageOperation.HISTOGRAM, ImageOperation.INFO, ImageOperation.EXIF_VIEW, ImageOperation.EXIF_STRIP -> ImageOptions(operation)
            }
        }
        for (options in requests) {
            output.writeBytes(byteArrayOf())
            val private = options.takeIf { it.points.isNotEmpty() || it.value.isNotEmpty() }
            val sources = if (options.operation.maxInputs > 1) listOf("input", "second") else listOf("input")
            val id = queued(options.operation.kind, if (private == null) options.toJobSettings() else null, sources = sources)
            runner.execute(id, PrivateJobInput(null, null, image = private)) { _, _ -> }
            val record = requireNotNull(database.jobs().get(id))
            assertEquals(record.error, "succeeded", record.status)
            if (private == null) assertEquals(options, record.imageOptions(options.operation)) else assertNull(record.optionsJson)
            if (options.operation == ImageOperation.COLLAGE) {
                val legacy = org.json.JSONObject(requireNotNull(record.optionsJson))
                val placements = legacy.getJSONArray("placements")
                for (i in 0 until placements.length()) placements.getJSONArray(i).remove(3)
                val unrotated = options.copy(placements = options.placements.map { it.copy(quarterTurns = 0) })
                assertEquals(unrotated, record.copy(optionsJson = legacy.toString()).imageOptions(options.operation))
                legacy.remove("placements")
                assertEquals(options.copy(placements = emptyList()), record.copy(optionsJson = legacy.toString()).imageOptions(options.operation))
            }
            assertEquals(options.toJobSettings(), output.readText())
        }
        assertEquals(requests, imageRequests)
    }

    @Test fun editorInputIsTransientAndEmptyTextIsAValidResult() = runBlocking {
        for (source in listOf("local draft", "")) {
            output.writeBytes(byteArrayOf())
            val request = TextRequest(TextOperation.CASE,source)
            val id = queued(request.operation.kind,count=0)
            runner.execute(id,PrivateJobInput(null,null,text=request)) { _, _ -> }
            val record = requireNotNull(database.jobs().get(id))
            assertEquals(record.error,"succeeded",record.status)
            assertEquals(source.uppercase(),output.readText())
            assertNull(record.optionsJson); assertEquals("[]",record.inputsJson)
        }
        val missing = queued(TextOperation.CASE.kind,count=0)
        runner.execute(missing) { _, _ -> }
        assertEquals("failed",database.jobs().get(missing)?.status)
    }

    @Test fun everyVideoJobRestoresItsSettingsAndOrderedSources() = runBlocking {
        for (operation in VideoOperation.entries) {
            output.writeBytes(byteArrayOf())
            val legacy = operation in listOf(VideoOperation.MUTE, VideoOperation.EXTRACT_AUDIO)
            val private = operation == VideoOperation.METADATA_EDIT
            val options = if (legacy) VideoOptions(operation) else VideoOptions(operation, width = 160, height = 120,
                fps = 5, speed = 1.5, endMs = 500, text = if (private) "title=Private fixture" else "",
                frameCount = if (operation == VideoOperation.STORYBOARD) 5 else 6,
                columns = if (operation == VideoOperation.STORYBOARD) 2 else 3,
                slideSeconds = if (operation == VideoOperation.SLIDESHOW) 3 else 2)
            val sources = if (operation.hasAttachment || operation.maxSources > 1) listOf("input","second") else listOf("input")
            val id = queued(operation.kind, if (legacy || private) null else options.toJobSettings(), sources = sources)
            runner.execute(id, if (private) PrivateJobInput(null, null, video = options) else null) { _, _ -> }
            val record = requireNotNull(database.jobs().get(id))
            assertEquals(record.error, "succeeded", record.status)
            assertEquals(options, videoRequests.last())
            if (private) assertNull(record.optionsJson)
            assertEquals(operation.kind, output.readText())
            assertEquals(100, record.progress)
        }
    }

    @Test fun missingPrivateVideoTagsFailWithoutPublishing() = runBlocking {
        val id = queued(VideoOperation.METADATA_EDIT.kind)
        runner.execute(id) { _, _ -> }
        assertEquals("failed", database.jobs().get(id)?.status)
        assertEquals(0L, output.length())
        assertTrue(videoRequests.isEmpty())
    }

    @Test fun everyConversionRestoresTypedSettingsAndPublishesThroughTheProvider() = runBlocking {
        input.writeText("first source")
        for (operation in ConvertOperation.entries.filterNot { it.privateDraft }) {
            output.writeBytes(byteArrayOf())
            val settings = ConvertOptions(operation, from = "xml", to = "yaml", audioFormat = "flac",
                startMs = 125, endMs = 850, imageFormat = "webp", videoFormat = "mkv")
            val sources = if (operation.maxInputs > 1) listOf("input", "second") else listOf("input")
            val id = queued(operation.kind, settings.toJobSettings(), sources = sources)
            runner.execute(id) { _, _ -> }
            val job = requireNotNull(database.jobs().get(id))
            assertEquals(job.error, "succeeded", job.status)
            assertEquals(settings, decodeConvertSettings(operation, output.readText()))
        }
    }

    @Test fun privateAudioDraftsStayOutOfSavedSettingsAndRequireReentryAfterProcessLoss() = runBlocking {
        for (op in listOf(ConvertOperation.AUDIO_TAGS, ConvertOperation.AUDIO_NOTES)) {
            val settings = if (op == ConvertOperation.AUDIO_TAGS) ConvertOptions(op, audioTags = "artist=Alice")
                else ConvertOptions(op, audioNotes = "50 | Personal note")
            assertTrue(runCatching { settings.toJobSettings() }.isFailure)
            output.writeBytes(byteArrayOf())
            val lost = queued(op.kind)
            runner.execute(lost) { _, _ -> }
            assertEquals("failed", database.jobs().get(lost)?.status)
            assertEquals(0L, output.length())
            val id = queued(op.kind)
            runner.execute(id, PrivateJobInput(null, null, convert = settings)) { _, _ -> }
            assertEquals("succeeded", database.jobs().get(id)?.status)
            assertNull(database.jobs().get(id)?.optionsJson)
            assertEquals(settings.audioTags + settings.audioNotes, output.readText())
        }
    }

    @Test fun legacyConversionSettingsRestoreWithDefaultAudioControls() {
        val op = ConvertOperation.AUDIO_TRIM
        val options = ConvertOptions(op, startMs = 345, endMs = 890)
        val old = org.json.JSONObject(options.toJobSettings()).apply { put("version", 1); remove("audio") }
        assertEquals(options, decodeConvertSettings(op, old.toString()))
        val configured = ConvertOptions(ConvertOperation.AUDIO_EQ,
            audioSettings = dev.toolbox.core.processing.AudioSettings(bassDb = -7, midDb = 4, trebleDb = 8))
        assertEquals(configured, decodeConvertSettings(configured.operation, configured.toJobSettings()))
    }

    @Test fun mismatchedConversionSettingsCannotPublish() = runBlocking {
        val id = queued(ConvertOperation.HTML_PDF.kind, ConvertOptions(ConvertOperation.PDF_HTML).toJobSettings())
        runner.execute(id) { _, _ -> }
        assertEquals("failed", database.jobs().get(id)?.status)
        assertEquals(0L, output.length())
    }

    @Test fun missingOwnerCredentialFailsWithoutStartingPdfProcessing() = runBlocking {
        val id = queued(PdfOperation.UNLOCK.kind, "{}")
        runner.execute(id) { _, _ -> }
        assertEquals("failed", database.jobs().get(id)?.status)
        assertTrue(processedOptions.isEmpty())
        assertEquals(0L, output.length())
    }

    @Test fun unreadablePdfSettingsFailBeforePublishingAnyOutput() = runBlocking {
        for (invalid in listOf(null, "invalid JSON", """{"pages":"1","degrees":45}""")) {
            val id = queued(PdfOperation.ROTATE.kind, invalid)
            runner.execute(id) { _, _ -> }
            assertEquals("failed", database.jobs().get(id)?.status)
            assertEquals(0L, output.length())
        }
        assertTrue(processedOptions.isEmpty())
    }

    @Test fun streamsThroughProviderAndCommitsOnce() = runBlocking {
        val id = queued()
        val progress = mutableListOf<Int>()
        runner.execute(id) { _, percent -> progress.add(percent) }
        assertArrayEquals(input.readBytes(), output.readBytes())
        assertEquals("succeeded", database.jobs().get(id)?.status)
        assertEquals(100, database.jobs().get(id)?.progress)
        assertEquals(progress.sorted().distinct(), progress)
        runner.execute(id) { _, _ -> error("A finished job was claimed again") }
        assertFalse(File(File(File(directory, "work"), JobSession.id), id).exists())
    }

    @Test fun rejectsExistingDestinationWithoutChangingIt() = runBlocking {
        output.writeText("existing contents")
        val id = queued()
        runner.execute(id) { _, _ -> }
        assertEquals("failed", database.jobs().get(id)?.status)
        assertEquals("existing contents", output.readText())
    }

    @Test fun cancellationDuringPublicationRollsBackOutputAndUpdatesHistory() = runBlocking {
        val id = queued()
        val result = runCatching {
            runner.execute(id) { _, progress -> if (progress > 85) throw CancellationException("user cancelled") }
        }
        assertTrue(result.exceptionOrNull() is CancellationException)
        assertEquals("cancelled", database.jobs().get(id)?.status)
        assertEquals(0L, output.length())
        assertEquals(400_000L, input.length())
    }

    @Test fun refusesForeignProvidersBeforeFileAccess() {
        assertTrue(runCatching {
            documents.requireLocal(DocumentsContract.buildDocumentUri("example.remote", "file"))
        }.exceptionOrNull() is SecurityException)
        assertTrue(runCatching { documents.requireLocal(Uri.fromFile(input)) }.isFailure)
    }

    @Test fun oversizedDescriptorIsRejectedBeforeStaging() = runBlocking {
        val staged = File(directory, "oversized")
        val failure = runCatching { documents.stage(uri("input"), staged, input.length() - 1) {} }
        assertTrue(failure.exceptionOrNull() is IllegalArgumentException)
        assertFalse(staged.exists())
    }

    @Test fun interruptedJobsRequireAnExplicitRetry() = runBlocking {
        val id = queued()
        database.jobs().interruptPreviousProcess("new-process")
        assertEquals("failed", database.jobs().get(id)?.status)
        runner.execute(id) { _, _ -> error("An interrupted job ran again") }
        assertEquals(0L, output.length())
    }

    private class FixtureProvider(private val files: Map<String, File>) : ContentProvider() {
        override fun onCreate() = true
        override fun getType(uri: Uri) = "application/octet-stream"
        override fun openFile(uri: Uri, mode: String): ParcelFileDescriptor {
            val file = files[DocumentsContract.getDocumentId(uri)] ?: throw FileNotFoundException()
            return ParcelFileDescriptor.open(file, ParcelFileDescriptor.parseMode(mode))
        }
        override fun query(uri: Uri, projection: Array<out String>?, selection: String?,
            selectionArgs: Array<out String>?, sortOrder: String?): Cursor? {
            if (DocumentsContract.getDocumentId(uri) != "input") return null
            return MatrixCursor(arrayOf(DocumentsContract.Document.COLUMN_DISPLAY_NAME)).apply { addRow(arrayOf("Field notes.txt")) }
        }
        override fun insert(uri: Uri, values: ContentValues?): Uri? = null
        override fun update(uri: Uri, values: ContentValues?, selection: String?,
            selectionArgs: Array<out String>?): Int = 0
        override fun delete(uri: Uri, selection: String?, selectionArgs: Array<out String>?): Int = 0
    }
}
