package dev.toolbox

import android.Manifest
import android.content.Intent
import android.graphics.Color
import android.media.MediaExtractor
import android.media.MediaFormat
import android.media.MediaMetadataRetriever
import android.media.MediaPlayer
import android.net.Uri
import android.os.Build
import android.provider.DocumentsContract
import androidx.compose.ui.test.*
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.uiautomator.By
import androidx.test.uiautomator.Until
import dev.toolbox.core.jobs.JobRecord
import dev.toolbox.ui.SharedMediaBatch
import dev.toolbox.ui.resolveDocumentName
import java.io.Closeable
import java.io.DataInputStream
import java.util.UUID
import java.util.regex.Pattern
import kotlin.math.abs
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class SharedMediaBatchWorkflowTest : DocumentWorkflowFixture() {
    private val videos = listOf("Shared-chart.mp4", "convert-blue.mp4")
    private val audio = listOf("levels.flac", "Shared-short.wav")
    private val folderButton = hasText("Choose output folder…") or hasText("Change output folder…")
    private val jobs get() = (context.applicationContext as ToolboxApplication).jobs

    @Before fun allowNotifications() {
        if (Build.VERSION.SDK_INT >= 33)
            instrumentation.uiAutomation.grantRuntimePermission(context.packageName, Manifest.permission.POST_NOTIFICATIONS)
    }

    private fun open(mode: SharedMediaBatch, inputs: List<String>) {
        sendSharedFixtures(device, Intent.ACTION_SEND_MULTIPLE, inputs)
        val sheet = hasTestTag("shared-file-sheet")
        compose.waitUntil(20_000) { compose.onAllNodes(sheet).fetchSemanticsNodes().isNotEmpty() }
        compose.onNode(sheet).performScrollToNode(hasText(mode.title))
        compose.onNode(hasAnyAncestor(sheet) and hasText(mode.title)).performClick()
        compose.waitUntil(10_000) { compose.onAllNodes(sheet).fetchSemanticsNodes().isEmpty() }
        compose.onNode(page).performScrollToNode(hasText(inputs.first()))
    }

    private fun openFolderPicker() {
        compose.onNode(page).performScrollToNode(folderButton)
        compose.onNode(folderButton).performClick()
    }

    private fun export(mode: SharedMediaBatch, inputs: List<String>, checkOutput: (String, JobRecord) -> Unit) {
        val before = runBlocking { jobs.history.first().map { it.id }.toSet() }
        val folderName = "BatchMedia-" + UUID.randomUUID().toString().take(12)
        openFolderPicker()
        createTestOutputFolder(device, folderName)
        compose.waitUntil(10_000) { resolver.persistedUriPermissions.any { it.uri.lastPathSegment?.endsWith(folderName) == true } }
        val tree = resolver.persistedUriPermissions.single { it.uri.lastPathSegment?.endsWith(folderName) == true }.uri
        // use() preserves any export assertion as the primary failure if cleanup also fails.
        Closeable {
            click("Forget folder")
            val id = DocumentsContract.getTreeDocumentId(tree)
            check(id.substringAfterLast('/').substringAfterLast(':') == folderName)
            DocumentsContract.deleteDocument(resolver, DocumentsContract.buildDocumentUriUsingTree(tree, id))
            // DocumentsUI normally revoked the persisted grant when it deleted the folder.
            if (resolver.persistedUriPermissions.any { it.uri == tree }) {
                try {
                    resolver.releasePersistableUriPermission(tree, Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION)
                } catch (error: SecurityException) {
                    if (resolver.persistedUriPermissions.any { it.uri == tree }) throw error
                }
            }
        }.use {
            compose.onNode(page).performScrollToNode(hasText("Save files separately"))
            compose.onNodeWithText("Save files separately").assertIsEnabled().performClick()
            val completed = runBlocking {
                withTimeout(60_000) {
                    jobs.history.first { rows ->
                        rows.count { it.id !in before && it.kind == mode.kind && it.status in setOf("succeeded","failed","cancelled") } == inputs.size
                    }.filter { it.id !in before && it.kind == mode.kind }
                }
            }
            assertEquals(inputs.size, completed.map { it.output }.distinct().size)
            val byInput = completed.associateBy {
                val uris = JSONArray(it.inputsJson)
                assertEquals(1, uris.length())
                requireNotNull(Uri.parse(uris.getString(0)).lastPathSegment)
            }
            assertEquals(inputs.toSet(), byInput.keys)
            for ((name, job) in byInput) {
                assertEquals(DocumentsContract.getTreeDocumentId(tree), DocumentsContract.getTreeDocumentId(Uri.parse(job.output)))
                // The output filename includes the source stem, and the provider owns collision resolution.
                val outputName = runBlocking { resolveDocumentName(context, Uri.parse(job.output)) }
                assertTrue("Unexpected output name: $outputName", outputName?.startsWith(name.substringBeforeLast('.')) == true)
                checkOutput(name, job)
            }
        }
    }

    private fun header(uri: Uri, offset: Int = 0): List<Int> = resolver.openInputStream(uri)!!.use {
        for (i in 0 until offset) check(it.read() >= 0)
        List(4) { _ -> it.read() }
    }

    private fun checkVideo(name: String, job: JobRecord, matroska: Boolean) {
        assertEquals(job.error, "succeeded", job.status)
        val uri = Uri.parse(job.output)
        if (matroska) assertEquals(listOf(26,69,223,163), header(uri))
        else assertEquals("ftyp".map(Char::code), header(uri, 4))
        val media = MediaMetadataRetriever()
        try {
            media.setDataSource(context, uri)
            val first = name == videos.first()
            val duration = requireNotNull(media.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)).toInt()
            assertTrue("Unexpected duration: $duration", abs(duration - (if (first) 2000 else 1500)) <= 100)
            val frame = requireNotNull(media.getFrameAtTime(200_000, MediaMetadataRetriever.OPTION_CLOSEST))
            try {
                val color = frame.getPixel(frame.width / 4, frame.height / 4)
                if (first) assertTrue(Color.red(color) > 170 && Color.blue(color) < 80)
                else assertTrue(Color.blue(color) > 170 && Color.red(color) < 80)
            } finally { frame.recycle() }
        } finally { media.release() }
    }

    private fun checkAudio(name: String, job: JobRecord, flac: Boolean) {
        assertEquals(job.error, "succeeded", job.status)
        val uri = Uri.parse(job.output)
        if (flac) assertEquals("fLaC".map(Char::code), header(uri))
        else assertEquals("ftyp".map(Char::code), header(uri, 4))
        val player = MediaPlayer()
        try {
            resolver.openFileDescriptor(uri, "r")!!.use { player.setDataSource(it.fileDescriptor) }
            player.prepare()
            val expected = if (name == "levels.flac") 1000 else 250
            assertTrue("Unexpected audio duration: ${player.duration}", abs(player.duration - expected) <= 100)
            player.setVolume(0f, 0f)
            player.start()
            compose.waitUntil(5_000) { player.currentPosition > 0 || !player.isPlaying }
        } finally { player.release() }
    }

    @Test fun compressesSharedVideosToSeparateMp4Files() {
        val mode = SharedMediaBatch.COMPRESS_VIDEOS
        open(mode, videos)
        compose.activityRule.scenario.recreate()
        export(mode, videos) { name, job -> checkVideo(name, job, matroska = false) }
    }

    @Test fun appliesChosenCommonVideoBitrateToBothMp4Exports() {
        val mode = SharedMediaBatch.COMPRESS_VIDEOS
        open(mode, videos)
        click("Video bitrate · Automatic per clip")
        compose.onNodeWithText("512 kb/s").performClick()
        export(mode, videos) { name, job ->
            assertEquals(512, JSONObject(requireNotNull(job.optionsJson)).getInt("bitrateKbps"))
            checkVideo(name, job, matroska = false)
            val extractor = MediaExtractor()
            try {
                resolver.openFileDescriptor(Uri.parse(job.output), "r")!!.use { extractor.setDataSource(it.fileDescriptor) }
                val format = (0 until extractor.trackCount).map(extractor::getTrackFormat)
                    .single { it.getString(MediaFormat.KEY_MIME)?.startsWith("video/") == true }
                assertEquals("video/mp4v-es", format.getString(MediaFormat.KEY_MIME))
                val chart = name == videos.first()
                assertEquals(if (chart) 96 else 64, format.getInteger(MediaFormat.KEY_WIDTH))
                assertEquals(if (chart) 64 else 96, format.getInteger(MediaFormat.KEY_HEIGHT))
            } finally { extractor.release() }
        }
    }

    @Test fun convertsSharedVideosToSeparateMatroskaFiles() {
        val mode = SharedMediaBatch.CONVERT_VIDEOS
        open(mode, videos)
        click("Video format · MP4")
        compose.onNodeWithText("MKV").performClick()
        export(mode, videos) { name, job -> checkVideo(name, job, matroska = true) }
    }

    @Test fun compressesSharedAudioToSeparateAacFiles() {
        val mode = SharedMediaBatch.COMPRESS_AUDIO
        open(mode, audio)
        export(mode, audio) { name, job -> checkAudio(name, job, flac = false) }
    }

    @Test fun appliesChosenFlacCompressionLevelAndPreservesBothPcmStreams() {
        val mode = SharedMediaBatch.COMPRESS_AUDIO
        open(mode, audio)
        click("Audio format · M4A")
        compose.onNodeWithText("FLAC").performClick()
        click("Compression level · 5")
        compose.onNodeWithText("2").performClick()
        export(mode, audio) { name, job ->
            val settings = JSONObject(requireNotNull(job.optionsJson))
            assertEquals("flac", settings.getString("audioFormat"))
            assertEquals(2, settings.getJSONObject("audio").getInt("quality"))
            checkAudio(name, job, flac = true)
            // STREAMINFO ends with the MD5 of all decoded signed PCM samples. These references
            // were computed independently over the fixture WAV data chunks.
            val digest = ByteArray(16)
            DataInputStream(requireNotNull(resolver.openInputStream(Uri.parse(job.output)))).use { stream ->
                stream.readFully(ByteArray(26))
                stream.readFully(digest)
            }
            val expected = if (name == "levels.flac") "566ce8187839dba65ab48694bf3302b1" else "d35dc9d9f87cced4fc32bdd6d0437a71"
            assertEquals(expected, digest.joinToString("") { "%02x".format(it.toInt() and 0xff) })
        }
    }

    @Test fun convertsSharedAudioToSeparateFlacFiles() {
        val mode = SharedMediaBatch.CONVERT_AUDIO
        open(mode, audio)
        click("Audio format · WAV")
        compose.onNodeWithText("FLAC").performClick()
        export(mode, audio) { name, job -> checkAudio(name, job, flac = true) }
    }

    @Test fun oneInvalidInputLeavesTheOtherExportUsable() {
        val mode = SharedMediaBatch.COMPRESS_AUDIO
        val inputs = listOf("Shared-invalid.flac", "Shared-short.wav")
        open(mode, inputs)
        export(mode, inputs) { name, job ->
            if (name == inputs.first()) assertEquals("failed", job.status)
            else checkAudio(name, job, flac = false)
        }
    }

    @Test fun cancellingTheFolderPickerKeepsInputsAndStartsNoJobs() {
        val before = runBlocking { jobs.history.first().map { it.id }.toSet() }
        open(SharedMediaBatch.COMPRESS_VIDEOS, videos)
        openFolderPicker()
        assertTrue(device.wait(Until.hasObject(By.pkg(Pattern.compile(".*[.]documentsui")).depth(0)), 8_000))
        device.pressBack()
        compose.onNode(page).performScrollToNode(hasText(videos.last()))
        assertEquals(before, runBlocking { jobs.history.first().map { it.id }.toSet() })
    }
}
