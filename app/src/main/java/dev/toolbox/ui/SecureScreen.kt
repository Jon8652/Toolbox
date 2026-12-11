package dev.toolbox.ui

import android.view.Window
import android.view.WindowManager
import androidx.activity.compose.LocalActivity
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import java.util.WeakHashMap

private class SecureOwners(val previouslySecure: Boolean, var count: Int = 0)
private val secureWindows = WeakHashMap<Window, SecureOwners>()

/** An outgoing navigation transition can overlap an incoming secure page or the lock gate. */
@Composable
internal fun SecureScreen() {
    val window = LocalActivity.current?.window ?: return
    DisposableEffect(window) {
        val flag = WindowManager.LayoutParams.FLAG_SECURE
        val owners = secureWindows.getOrPut(window) { SecureOwners(window.attributes.flags and flag != 0) }
        owners.count++
        window.addFlags(flag)
        onDispose {
            if (--owners.count == 0) {
                secureWindows.remove(window)
                if (!owners.previouslySecure) window.clearFlags(flag)
            }
        }
    }
}
