package dev.toolbox

import android.Manifest
import android.content.Intent
import android.graphics.BitmapFactory
import android.net.Uri
import android.os.Build
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollToNode
import java.util.UUID
import org.junit.Assert.assertEquals
import org.junit.Test

class ImageUpscaleWorkflowTest : DocumentWorkflowFixture() {
    @Test fun sharesPhotoChangesScaleAndFilterThenSavesPng() {
        if (Build.VERSION.SDK_INT >= 33) instrumentation.uiAutomation.grantRuntimePermission(
            context.packageName, Manifest.permission.POST_NOTIFICATIONS,
        )
        sendSharedFixtures(device, Intent.ACTION_SEND, listOf("Picker-sample.png"))
        val sheet = hasTestTag("shared-file-sheet")
        compose.waitUntil(15_000) { compose.onAllNodes(sheet).fetchSemanticsNodes().isNotEmpty() }
        compose.onNode(sheet).performScrollToNode(hasText("Upscale image"))
        compose.onNode(hasAnyAncestor(sheet) and hasText("Upscale image")).performClick()
        compose.waitUntil(10_000) { compose.onAllNodes(sheet).fetchSemanticsNodes().isEmpty() }
        click("3×")
        click("Pixel art")
        compose.onNode(page).performScrollToNode(hasText("Output · 144 × 96 px · PNG"))
        val job = save("Save PNG…", "Upscale-${UUID.randomUUID()}.png", "image_upscale")
        val uri = Uri.parse(job.output)
        try {
            val image = requireNotNull(resolver.openInputStream(uri)!!.use { BitmapFactory.decodeStream(it) })
            try {
                assertEquals(144, image.width)
                assertEquals(96, image.height)
            } finally { image.recycle() }
        } finally { deleteTestOutput(resolver, uri) }
    }
}
