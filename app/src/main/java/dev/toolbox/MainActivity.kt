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
import androidx.core.content.ContextCompat
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dagger.hilt.android.AndroidEntryPoint
import dev.toolbox.security.AppLockModel
import dev.toolbox.ui.AppLockGate
import dev.toolbox.ui.SettingsModel
import dev.toolbox.ui.ToolboxApp
import dev.toolbox.ui.ToolboxTheme
import dev.toolbox.ui.ToolboxViewModel

@AndroidEntryPoint
class MainActivity : ComponentActivity() {
    private val model: ToolboxViewModel by viewModels()
    private val settings: SettingsModel by viewModels()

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
            ToolboxTheme(dark) { AppLockGate(appLock) { ToolboxApp(model, settings) } }
        }
    }
}
