package dev.toolbox

import android.content.ClipData
import android.content.Intent
import android.net.Uri
import androidx.test.ext.junit.runners.AndroidJUnit4
import dev.toolbox.ui.IncomingShare
import dev.toolbox.ui.sharedMime
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class SharedIntakeTest {
    private val source = Uri.parse("content://example.files/shared/1")
    private val other = Uri.parse("content://example.files/shared/2")

    private fun multi(uris: List<Uri>, streams: List<Uri>? = uris): Intent =
        Intent(Intent.ACTION_SEND_MULTIPLE).apply {
            type = "*/*"
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            clipData = ClipData.newRawUri("items", uris.first()).apply {
                uris.drop(1).forEach { addItem(ClipData.Item(it)) }
            }
            if (streams != null) putParcelableArrayListExtra(Intent.EXTRA_STREAM, ArrayList(streams))
        }

    private fun rejected(intent: Intent) {
        val request = requireNotNull(IncomingShare.from(intent))
        assertTrue(request.uris.isEmpty())
        assertNotNull(request.error)
    }

    @Test fun singleClipOnlyAndViewSaveOnlyReadAccess() {
        val send = Intent(Intent.ACTION_SEND).apply {
            type = "image/jpeg"
            clipData = ClipData.newRawUri("image", source)
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION)
        }
        val view = Intent(Intent.ACTION_VIEW).setDataAndType(source, "application/pdf")
            .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        for (intent in listOf(send, view)) {
            val restored = IncomingShare.restore(requireNotNull(IncomingShare.from(intent)).save())
            assertEquals(listOf(source), restored.uris)
            assertEquals(Intent.FLAG_GRANT_READ_URI_PERMISSION, restored.flags)
            assertNull(restored.error)
        }
    }

    @Test fun rejectConflictingOrMissingInputsAndMultipleFilesInSingleSend() {
        val send = Intent(Intent.ACTION_SEND).apply {
            type = "image/png"
            clipData = ClipData.newRawUri("image", source)
            putExtra(Intent.EXTRA_STREAM, other)
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
        rejected(send)
        send.removeExtra(Intent.EXTRA_STREAM)
        send.clipData!!.addItem(ClipData.Item(other))
        rejected(send)
        rejected(Intent(Intent.ACTION_SEND_MULTIPLE))
        rejected(Intent(Intent.ACTION_VIEW).setDataAndType(source, "image/png"))
        rejected(Intent(Intent.ACTION_VIEW, Uri.parse("https://example.com/image.png"))
            .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION))
        rejected(Intent(Intent.ACTION_VIEW, Uri.parse("content://example.files/" + "a".repeat(20_000)))
            .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION))
        assertNull(IncomingShare.from(Intent(Intent.ACTION_MAIN)))
    }

    @Test fun multipleKeepsStreamOrderWithMatchingGrantsAndSurvivesRecreation() {
        val uris = listOf(other, source)
        for (input in listOf(multi(uris, null), multi(uris.reversed(), uris))) {
            input.addFlags(Intent.FLAG_GRANT_WRITE_URI_PERMISSION)
            val parsed = requireNotNull(IncomingShare.from(input))
            assertNull(parsed.error)
            assertEquals(uris, parsed.uris)
            val restored = IncomingShare.restore(parsed.save())
            assertEquals(uris, restored.uris)
            assertEquals(Intent.FLAG_GRANT_READ_URI_PERMISSION, restored.flags)
        }
    }

    @Test fun refusesTheWholeDeliveryForDuplicateUngrantedOrNonFileItems() {
        val uris = listOf(source, other)
        rejected(multi(listOf(source, source)))
        rejected(multi(uris, listOf(source)))
        rejected(multi(listOf(source), uris))
        rejected(multi(uris, emptyList()))
        rejected(multi(uris).apply { clipData = null })
        rejected(multi(uris).apply { clipData!!.addItem(ClipData.Item("caption without a file")) })
        rejected(multi(uris).setFlags(0))
        rejected(multi(listOf(source, Uri.parse("https://example.com/photo.png"))))
    }

    @Test fun boundsMultiFileCountAndSavedStateSize() {
        val uris = (1..33).map { Uri.parse("content://example.files/test/$it") }
        assertEquals(32, requireNotNull(IncomingShare.from(multi(uris.take(32)))).uris.size)
        rejected(multi(uris))
        val big = (1..8).map { Uri.parse("content://example.files/" + "a".repeat(9000) + it) }
        rejected(multi(big))
    }

    @Test fun mimeResolutionUsesProviderTypeAndHandlesGenericSenderTypes() {
        assertEquals("image/jpeg", sharedMime("IMAGE/JPEG; x=1", "video/mp4", null))
        assertNull(sharedMime("text/plain", "application/pdf", "invoice.pdf"))
        assertNull(sharedMime("vnd.android.document/directory", "image/*", "photos.png"))
        assertEquals("application/pdf", sharedMime("application/octet-stream", "*/*", "invoice.PDF"))
        assertEquals("image/png", sharedMime("image/*", "video/mp4", "photo.png"))
        assertEquals("audio/ogg", sharedMime("application/ogg", null, null))
        assertEquals("audio/mpeg", sharedMime("audio/mp3", null, null))
        assertEquals("video/x-matroska", sharedMime("video/matroska", null, null))
        assertEquals("video/*", sharedMime(null, "video/*", null))
        assertEquals("image/png", sharedMime(null, "application/pdf", "second.png", multiple = true))
        assertEquals("video/mp4", sharedMime("application/octet-stream", "video/*", "second.mp4", multiple = true))
        assertEquals("audio/mpeg", sharedMime(null, "*/*", "track.MP3", multiple = true))
        assertNull(sharedMime(null, "image/*", "notes.txt", multiple = true))
    }
}
