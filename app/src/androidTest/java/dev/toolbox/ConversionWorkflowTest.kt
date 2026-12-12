package dev.toolbox

import android.Manifest
import android.content.ContentValues
import android.content.Intent
import android.content.pm.PackageManager
import android.media.MediaExtractor
import android.media.MediaFormat
import android.media.MediaMetadataRetriever
import android.media.MediaPlayer
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.provider.DocumentsContract
import android.provider.MediaStore
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.filters.SdkSuppress
import androidx.test.platform.app.InstrumentationRegistry
import androidx.test.uiautomator.By
import androidx.test.uiautomator.UiDevice
import androidx.test.uiautomator.Until
import dev.toolbox.core.catalog.ToolCatalog
import dev.toolbox.core.catalog.ToolStatus
import dev.toolbox.core.jobs.JobRecord
import dev.toolbox.core.media.nativeMediaUnavailableReason
import dev.toolbox.core.processing.ConvertOperation
import dev.toolbox.core.processing.ConvertOptions
import dev.toolbox.ui.ConversionPicker
import java.io.DataInputStream
import java.util.UUID
import java.util.regex.Pattern
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assert.*
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

internal fun createTestOutputFolder(device: UiDevice, name: String) {
    val newFolder = device.wait(Until.findObject(By.res(Pattern.compile(".*:id/option_menu_create_dir"))), 8_000)
        ?: requireNotNull(device.findObject(By.desc("New folder")))
    newFolder.click()
    requireNotNull(device.wait(Until.findObject(By.clazz("android.widget.EditText")), 8_000)).text = name
    requireNotNull(device.findObject(By.res("android","button1"))).click()
    requireNotNull(device.wait(Until.findObject(By.text(Pattern.compile("use this folder", Pattern.CASE_INSENSITIVE))), 8_000)).click()
    requireNotNull(device.wait(Until.findObject(By.text(Pattern.compile("allow", Pattern.CASE_INSENSITIVE))), 8_000)).click()
}

@RunWith(AndroidJUnit4::class)
@SdkSuppress(minSdkVersion = 29)
class ConversionWorkflowTest {
    @get:Rule val compose = createAndroidComposeRule<MainActivity>()
    private val test get() = InstrumentationRegistry.getInstrumentation()
    private val device get() = UiDevice.getInstance(test)
    private val context get() = test.targetContext
    private val resolver get() = context.contentResolver
    private val jobs get() = (context.applicationContext as ToolboxApplication).jobs
    private val page = SemanticsMatcher.keyIsDefined(SemanticsActions.ScrollToIndex)
    private val token = UUID.randomUUID().toString().take(8)

    @Before fun notifications() {
        if (Build.VERSION.SDK_INT >= 33 && context.checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED)
            test.uiAutomation.grantRuntimePermission(context.packageName, Manifest.permission.POST_NOTIFICATIONS)
    }

    private fun click(title: String) {
        compose.onNode(page).performScrollToNode(hasText(title))
        compose.onNodeWithText(title).performClick()
    }

    private fun source(name: String, mime: String = "text/csv", asset: String? = null): Uri {
        val uri = requireNotNull(resolver.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, ContentValues().apply {
            put(MediaStore.MediaColumns.DISPLAY_NAME, name)
            put(MediaStore.MediaColumns.MIME_TYPE, mime)
            put(MediaStore.MediaColumns.RELATIVE_PATH, Environment.DIRECTORY_DOWNLOADS + "/")
            put(MediaStore.MediaColumns.IS_PENDING, 1)
        }))
        try {
            resolver.openOutputStream(uri)!!.use { destination ->
                if (asset == null) destination.write("city,count\n東京,2\n".toByteArray())
                else test.context.assets.open(asset).use { it.copyTo(destination) }
            }
            resolver.update(uri, ContentValues().apply { put(MediaStore.MediaColumns.IS_PENDING,0) }, null,null)
            return uri
        } catch (error: Throwable) { resolver.delete(uri,null,null); throw error }
    }

    private fun terminal(before: Set<String>, count: Int, kind: String = ConvertOperation.STRUCTURED.kind): List<JobRecord> = runBlocking {
        withTimeout(45_000) {
            jobs.history.first { records ->
                records.count { it.kind == kind && it.id !in before &&
                    it.status in listOf("succeeded","failed","cancelled") } >= count
            }.filter { it.kind == kind && it.id !in before }.also { records ->
                assertEquals(count,records.size)
                records.forEach { assertEquals(it.error,"succeeded",it.status) }
            }
        }
    }

    @Test fun batchAudioConvertsBothSourcesToPlayableFlac() = audioBatch(false)

    @Test fun batchTagEditingPreservesBothMp3Sources() = audioBatch(true)

    private fun audioBatch(tags: Boolean) {
        val operation = if (tags) ConvertOperation.AUDIO_TAGS else ConvertOperation.AUDIO_FORMAT
        val fixtures = if (tags) listOf("mp3" to "audio/mpeg", "mp3" to "audio/mpeg")
            else listOf("wav" to "audio/wav", "ogg" to "audio/ogg")
        val names = fixtures.mapIndexed { i, (extension, _) -> "Audio-$token-$i.$extension" }
        val sources = mutableListOf<Uri>()
        val results = mutableListOf<Uri>()
        val folderName = "Audio-batch-$token"
        var tree: Uri? = null
        try {
            fixtures.forEachIndexed { i, (extension, mime) -> sources += source(names[i], mime, "levels.$extension") }
            click("All audio tools")
            click(if (tags) "Batch MP3 tags" else "Batch audio conversion")
            if (tags) {
                compose.onNode(page).performScrollToNode(hasText("MP3 tags"))
                compose.onNode(hasSetTextAction() and hasText("MP3 tags"))
                    .performTextReplacement("artist=Toolbox $token\nalbum=Batch")
            } else {
                click("Audio format · WAV")
                compose.onNodeWithText("FLAC").performClick()
            }
            tree = newOutputFolder(folderName)
            for ((i, name) in names.withIndex()) {
                click(if (i == 0) "Choose files…" else "Add files…")
                selectFromDownloads(device, name)
                compose.onNode(page).performScrollToNode(hasText(name))
            }
            val before = runBlocking { jobs.history.first().map { it.id }.toSet() }
            click("Queue conversions")
            val records = terminal(before, 2, operation.kind)
            results += records.map { Uri.parse(it.output) }
            assertEquals(2, results.distinct().size)
            for (uri in results) {
                assertEquals(DocumentsContract.getTreeDocumentId(tree), DocumentsContract.getTreeDocumentId(uri))
                if (!tags) {
                    val header = ByteArray(8)
                    DataInputStream(requireNotNull(resolver.openInputStream(uri))).use { it.readFully(header) }
                    assertEquals("fLaC", header.decodeToString(0, 4))
                    assertEquals("STREAMINFO must be first", 0, header[4].toInt() and 127)
                    assertArrayEquals(byteArrayOf(0, 0, 34), header.copyOfRange(5, 8))
                }
                val media = MediaExtractor()
                try {
                    resolver.openFileDescriptor(uri, "r")!!.use { media.setDataSource(it.fileDescriptor) }
                    assertEquals(1, media.trackCount)
                    media.selectTrack(0)
                    val mime = media.getTrackFormat(0).getString(MediaFormat.KEY_MIME)
                    if (tags) assertEquals(MediaFormat.MIMETYPE_AUDIO_MPEG, mime)
                    else assertTrue("Unexpected FLAC extractor track $mime", mime in setOf(MediaFormat.MIMETYPE_AUDIO_FLAC, MediaFormat.MIMETYPE_AUDIO_RAW))
                    assertTrue(media.sampleSize > 0 && media.advance())
                } finally { media.release() }
                if (tags) {
                    val metadata = MediaMetadataRetriever()
                    try {
                        resolver.openFileDescriptor(uri, "r")!!.use { metadata.setDataSource(it.fileDescriptor) }
                        assertEquals("Toolbox $token", metadata.extractMetadata(MediaMetadataRetriever.METADATA_KEY_ARTIST))
                        assertEquals("Batch", metadata.extractMetadata(MediaMetadataRetriever.METADATA_KEY_ALBUM))
                    } finally { metadata.release() }
                } else {
                    val player = MediaPlayer()
                    try {
                        resolver.openFileDescriptor(uri, "r")!!.use { player.setDataSource(it.fileDescriptor) }
                        player.setVolume(0f, 0f)
                        player.prepare()
                        assertTrue(player.duration > 0)
                        player.start()
                        compose.waitUntil(5_000) { player.currentPosition > 0 }
                    } finally { player.release() }
                }
            }
            sources.forEachIndexed { i, uri ->
                val original = test.context.assets.open("levels.${fixtures[i].first}").use { it.readBytes() }
                assertArrayEquals(original, resolver.openInputStream(uri)!!.use { it.readBytes() })
            }
            click("Forget folder")
        } finally {
            results.forEach { deleteTestOutput(resolver, it) }
            tree?.let { granted ->
                val id = DocumentsContract.getTreeDocumentId(granted)
                if (id.substringAfterLast(':').substringAfterLast('/') == folderName)
                    DocumentsContract.deleteDocument(resolver, DocumentsContract.buildDocumentUriUsingTree(granted, id))
            }
            sources.forEach { resolver.delete(it, null, null) }
        }
    }

    private fun newOutputFolder(name: String): Uri {
        val button = hasText("Choose output folder…") or hasText("Change output folder…")
        compose.onNode(page).performScrollToNode(button)
        compose.onNode(button).performClick()
        createTestOutputFolder(device, name)
        compose.waitUntil(8_000) { resolver.persistedUriPermissions.any { it.uri.lastPathSegment.orEmpty().endsWith(name) } }
        return resolver.persistedUriPermissions.single { it.uri.lastPathSegment.orEmpty().endsWith(name) }.uri
    }

    @Test fun everyConversionRoutePicksLocalInputsAndCorrectOutputType() {
        val routes = ToolCatalog.groups.flatMap { it.tools }.filter { it.status == ToolStatus.AVAILABLE }.map { it.kind }
        assertTrue("Missing batch or preset route", routes.containsAll(listOf("convert_batch","convert_presets")))
        for (op in ConvertOperation.entries) {
            if (!op.needsNativeMedia || nativeMediaUnavailableReason() == null) assertTrue("Missing ${op.kind}", op.kind in routes)
            val opts = ConvertOptions(op)
            val open = ConversionPicker(Intent.ACTION_OPEN_DOCUMENT, op.inputMimes, op.maxInputs > 1).createIntent(context,"")
            assertTrue(open.getBooleanExtra(Intent.EXTRA_LOCAL_ONLY,false))
            assertTrue(open.hasCategory(Intent.CATEGORY_OPENABLE))
            assertEquals(op.maxInputs > 1,open.getBooleanExtra(Intent.EXTRA_ALLOW_MULTIPLE,false))
            val save = ConversionPicker(Intent.ACTION_CREATE_DOCUMENT,listOf(opts.outputMime)).createIntent(context,opts.outputName)
            assertEquals(opts.outputName,save.getStringExtra(Intent.EXTRA_TITLE))
            assertEquals(opts.outputMime,save.type)
            assertTrue(save.flags and Intent.FLAG_GRANT_WRITE_URI_PERMISSION != 0)
        }
        val dir = ConversionPicker(Intent.ACTION_OPEN_DOCUMENT_TREE).createIntent(context,"")
        assertTrue(dir.getBooleanExtra(Intent.EXTRA_LOCAL_ONLY,false))
        assertTrue(dir.flags and Intent.FLAG_GRANT_PERSISTABLE_URI_PERMISSION != 0)
    }

    @Test fun savedFormatPresetSurvivesRecreationAndConvertsThroughCreateDocument() {
        val name = "Preset-$token.csv"
        val src = source(name)
        val before = runBlocking { jobs.history.first().map { it.id }.toSet() }
        var output: Uri? = null
        try {
            click("Convert")
            click(ConvertOperation.STRUCTURED.title)
            compose.onNode(page).performScrollToNode(hasText("Preset name"))
            compose.onNode(hasSetTextAction() and hasText("Preset name")).performTextReplacement("Table $token")
            click("Save preset")
            click("To · JSON")
            compose.onNodeWithText("YAML").performClick()
            compose.activityRule.scenario.recreate()
            compose.onNode(page).performScrollToNode(hasText("To · YAML"))
            val loadPreset = hasContentDescription("Load preset Table $token")
            compose.onNode(page).performScrollToNode(loadPreset)
            compose.onNode(loadPreset).performClick()
            compose.onNode(page).performScrollToNode(hasText("To · JSON"))
            click("Choose files…")
            selectFromDownloads(device,name)
            click("Save as…")
            requireNotNull(device.wait(Until.findObject(By.clazz("android.widget.EditText")),10_000)).text = "Out-$token.json"
            requireNotNull(device.wait(Until.findObject(By.res("android","button1")),10_000)).click()
            output = Uri.parse(terminal(before,1).single().output)
            val text = resolver.openInputStream(output)!!.bufferedReader().use { it.readText() }
            assertTrue(text.contains("東京"))
            assertTrue(device.wait(Until.hasObject(By.pkg(context.packageName).depth(0)), 10_000))
            test.waitForIdleSync()
            compose.onNode(page).performScrollToNode(hasText("Submitted jobs"))
            compose.waitUntil(8_000) {
                compose.onAllNodesWithText("Out-$token.json · succeeded").fetchSemanticsNodes().isNotEmpty()
            }
            compose.onNode(page).performScrollToNode(hasContentDescription("Delete preset Table $token"))
            compose.onNodeWithContentDescription("Delete preset Table $token").performClick()
            compose.waitUntil(8_000) {
                compose.onAllNodes(hasContentDescription("Delete preset Table $token")).fetchSemanticsNodes().isEmpty()
            }
        } finally {
            output?.let { deleteTestOutput(resolver,it) }
            resolver.delete(src,null,null)
        }
    }

    @Test fun folderQueueCreatesDistinctOutputsAndPreservesExistingFiles() {
        val names = listOf("Queue-a-$token.csv","Queue-b-$token.csv")
        val sources = names.map { source(it) }
        val folderName = "TB-$token"
        var tree: Uri? = null
        val results = mutableListOf<Uri>()
        try {
            click("Convert")
            click("Batch conversion queue")
            tree = newOutputFolder(folderName)
            val root = DocumentsContract.buildDocumentUriUsingTree(tree,DocumentsContract.getTreeDocumentId(tree))
            val existingName = names.first().substringBeforeLast('.') + "-converted.json"
            val existing = requireNotNull(DocumentsContract.createDocument(resolver,root,"application/json",existingName))
            results += existing
            resolver.openOutputStream(existing)!!.bufferedWriter().use { it.write("prior bytes") }
            compose.activityRule.scenario.recreate()
            for ((i,name) in names.withIndex()) {
                click(if (i == 0) "Choose files…" else "Add files…")
                selectFromDownloads(device,name)
                compose.onNode(page).performScrollToNode(hasText(name))
            }
            val before = runBlocking { jobs.history.first().map { it.id }.toSet() }
            click("Queue conversions")
            val completed = terminal(before,2)
            assertTrue(completed.all { it.originTool == "convert_batch" })
            val saved = completed.map { Uri.parse(it.output) }
            results += saved
            assertEquals(3, results.distinct().size)
            assertEquals("prior bytes",resolver.openInputStream(existing)!!.bufferedReader().use { it.readText() })
            saved.forEach {
                assertEquals(DocumentsContract.getTreeDocumentId(tree),DocumentsContract.getTreeDocumentId(it))
                assertTrue(resolver.openInputStream(it)!!.bufferedReader().use { reader -> reader.readText() }.contains("東京"))
            }
            val db = dev.toolbox.core.jobs.JobBindings.database(context)
            val dao = try { runBlocking { db.jobs().documentHistory().first() } } finally { db.close() }
            val reader = dev.toolbox.ui.UsedDocumentReader(context, dev.toolbox.core.jobs.JobBindings.documents(context))
            runBlocking {
                assertNull(reader.viewIntent(existing.toString(), dao))
                val intent = requireNotNull(reader.viewIntent(saved.first().toString(), dao))
                assertEquals(saved.first(), intent.data)
                assertEquals(Intent.ACTION_VIEW, intent.action)
                assertEquals(Intent.FLAG_GRANT_READ_URI_PERMISSION, intent.flags)
                assertEquals(1, intent.clipData?.itemCount)
                assertEquals(intent.data, intent.clipData?.getItemAt(0)?.uri)
            }
            click("Forget folder")
            compose.onNodeWithText("Tools").performClick()
            click("Files")
            click("Files used by Toolbox")
            compose.onNode(hasSetTextAction() and hasText("Search file names")).performTextReplacement(token)
            fun awaitFileName(name: String) {
                // Files resolves display names from each provider after showing the cached history.
                compose.waitUntil(20_000) {
                    try {
                        compose.onNode(page).performScrollToNode(hasText(name))
                        true
                    } catch (_: AssertionError) { false }
                }
            }
            click("Sources")
            names.forEach(::awaitFileName)
            click("Outputs")
            val outputNames = saved.map { uri -> runBlocking { requireNotNull(dev.toolbox.ui.resolveDocumentName(context, uri)) } }
            outputNames.forEach(::awaitFileName)
            compose.onNodeWithText(existingName).assertDoesNotExist()
            compose.onNodeWithText(names.first()).assertDoesNotExist()
            val removed = saved.last()
            assertTrue(DocumentsContract.deleteDocument(resolver, removed))
            results.remove(removed)
            runBlocking { assertNull(reader.viewIntent(removed.toString(), dao)) }
        } finally {
            for (uri in results) deleteTestOutput(resolver,uri)
            tree?.let {
                val id = DocumentsContract.getTreeDocumentId(it)
                if (id.substringAfterLast(':').substringAfterLast('/') == folderName)
                    DocumentsContract.deleteDocument(resolver,DocumentsContract.buildDocumentUriUsingTree(it,id))
            }
            sources.forEach { resolver.delete(it,null,null) }
        }
    }
}
