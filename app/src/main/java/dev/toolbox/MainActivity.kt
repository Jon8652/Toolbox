package dev.toolbox

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.graphics.Color
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.viewModels
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.core.content.ContextCompat
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dagger.hilt.android.AndroidEntryPoint
import dev.toolbox.core.jobs.LocalDocuments
import dev.toolbox.security.AppLockModel
import dev.toolbox.ui.AppLockGate
import dev.toolbox.ui.IncomingShare
import dev.toolbox.ui.SettingsModel
import dev.toolbox.ui.SharedFileEntry
import dev.toolbox.ui.ToolboxApp
import dev.toolbox.ui.ToolboxTheme
import dev.toolbox.ui.ToolboxViewModel
import javax.inject.Inject

@AndroidEntryPoint
class MainActivity : ComponentActivity() {
    private val model: ToolboxViewModel by viewModels()
    private val settings: SettingsModel by viewModels()
    @Inject lateinit var documents: LocalDocuments
    private var incomingShare by mutableStateOf<IncomingShare?>(null)

    internal val appLock: AppLockModel by viewModels()
    private val screenOff = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) { appLock.lock() }
    }

    override fun onStart() {
        super.onStart()
        appLock.reload()
        ContextCompat.registerReceiver(this, screenOff, IntentFilter(Intent.ACTION_SCREEN_OFF), ContextCompat.RECEIVER_NOT_EXPORTED)
    }

    override fun onStop() {
        if (!isChangingConfigurations) appLock.lock() else appLock.cancelPrompt()
        unregisterReceiver(screenOff)
        super.onStop()
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        incomingShare = if (savedInstanceState != null) {
            savedInstanceState.getBundle(SHARE_STATE)?.let(IncomingShare::restore)
        } else if (intent.flags and Intent.FLAG_ACTIVITY_LAUNCHED_FROM_HISTORY == 0) IncomingShare.from(intent) else null
        setIntent(safeActivityIntent(intent))
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        setContent {
            val preferences by settings.state.collectAsStateWithLifecycle()
            val dark = preferences.theme.isDark(isSystemInDarkTheme())
            LaunchedEffect(dark) {
                enableEdgeToEdge(
                    statusBarStyle = SystemBarStyle.auto(Color.TRANSPARENT, Color.TRANSPARENT) { dark },
                    navigationBarStyle = SystemBarStyle.auto(0xE6FFFFFF.toInt(), 0x801B1B1B.toInt()) { dark },
                )
            }
            ToolboxTheme(dark) {
                AppLockGate(appLock) {
                    val request = incomingShare
                    fun dismiss() { if (incomingShare === request) incomingShare = null }
                    SharedFileEntry(request, documents, ::dismiss) { files ->
                        ToolboxApp(model, settings, files) { handled -> if (handled === files) dismiss() }
                    }
                }
            }
        }
    }

    override fun onNewIntent(intent: Intent) {
        val clean = safeActivityIntent(intent)
        setIntent(clean)
        super.onNewIntent(clean)
        IncomingShare.from(intent)?.let { incomingShare = it }
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        incomingShare?.let { outState.putBundle(SHARE_STATE, it.save()) }
    }

    private fun safeActivityIntent(source: Intent): Intent =
        if (source.action == Intent.ACTION_MAIN && source.data == null && source.type == null) {
            // Keep launcher categories and task flags; no sender extras or ClipData enter navigation.
            source.cloneFilter().setFlags(source.flags)
        } else {
            Intent(Intent.ACTION_MAIN, null, this, MainActivity::class.java).addCategory(Intent.CATEGORY_LAUNCHER)
        }

    private companion object {
        const val SHARE_STATE = "dev.toolbox.incomingShare"
    }
}
