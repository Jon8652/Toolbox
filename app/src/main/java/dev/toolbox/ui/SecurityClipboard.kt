package dev.toolbox.ui

import android.content.ClipData
import android.content.ClipboardManager
import android.os.Build
import android.os.PersistableBundle

// Android 13 added the public field for this existing ClipDescription extra.
internal const val SENSITIVE_CLIP_EXTRA = "android.content.extra.IS_SENSITIVE"

internal class SecurityClipboard(private val manager: ClipboardManager) {
    fun copyPassword(password: String) {
        val clip = ClipData.newPlainText("Password", password)
        clip.description.extras = PersistableBundle().apply {
            putBoolean(SENSITIVE_CLIP_EXTRA, true)
        }
        manager.setPrimaryClip(clip)
    }

    fun clear() {
        if (Build.VERSION.SDK_INT >= 28) manager.clearPrimaryClip()
        else replaceWithEmptyClip()
    }

    // API 26 and 27 can replace the primary clip but have no removal method.
    internal fun replaceWithEmptyClip() {
        manager.setPrimaryClip(ClipData.newPlainText("", ""))
    }
}
