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
            assertEquals(source, restored.uri)
            assertEquals(Intent.FLAG_GRANT_READ_URI_PERMISSION, restored.flags)
            assertNull(restored.error)
        }
    }

    @Test fun rejectConflictingMissingAndMultipleInputs() {
        val send = Intent(Intent.ACTION_SEND).apply {
            type = "image/png"
            clipData = ClipData.newRawUri("image", source)
            putExtra(Intent.EXTRA_STREAM, other)
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
        fun rejected(intent: Intent) {
            val request = requireNotNull(IncomingShare.from(intent))
            assertNull(request.uri)
            assertNotNull(request.error)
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
    }
}
