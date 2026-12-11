package dev.toolbox.ui

import android.os.Build
import androidx.activity.compose.LocalActivity
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveableStateHolder
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dev.toolbox.MainActivity
import dev.toolbox.feature.security.LockMethod
import dev.toolbox.feature.security.validLockCredential
import dev.toolbox.security.AppLockModel
import dev.toolbox.security.GateState
import dev.toolbox.security.LockBiometrics
import kotlinx.coroutines.delay

@Composable
internal fun AppLockGate(model: AppLockModel, content: @Composable () -> Unit) {
    // Observe the gate even when the activity is stopped behind Android's document picker.
    val state by model.state.collectAsState()
    val retained = rememberSaveableStateHolder()
    if (state.config != null || state.unavailable) SecureScreen()
    if (!state.gated) {
        retained.SaveableStateProvider("toolbox-content") { content() }
    } else {
        val activity = LocalActivity.current as MainActivity
        Surface(Modifier.fillMaxSize()) {
            Column(Modifier.systemBarsPadding().fillMaxSize().verticalScroll(rememberScrollState()).padding(24.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                Text("Toolbox is locked", style = MaterialTheme.typography.headlineMedium)
                if (state.unavailable) Supporting("Lock settings could not be read. Reopen Toolbox to try again.")
                state.config?.let { config ->
                    key(state.epoch, config.id) {
                        var input by remember { mutableStateOf("") }
                        val remaining = cooldown(model, state)
                        val enabled = !state.working && !state.biometricPrompt && remaining == 0L
                        LockInput(config.method, input, enabled, { input = it })
                        if (remaining > 0L) Supporting("Try again in ${(remaining + 999) / 1000} seconds.")
                        Button({
                            model.unlock(input)
                            input = ""
                        }, enabled = enabled && validLockCredential(config.method, input)) { Text("Unlock") }
                        if (config.biometric != null && !state.biometricPrompt) {
                            OutlinedButton({ model.useBiometric(activity) }, enabled = !state.working) { Text("Unlock with biometrics") }
                        }
                        if (state.biometricPrompt && Build.VERSION.SDK_INT < 28) {
                            Supporting("Touch the fingerprint sensor.")
                            TextButton(model::cancelPrompt) { Text("Use app credential") }
                        }
                        state.message?.let { Supporting(it) }
                    }
                }
            }
        }
    }
}

@Composable
private fun cooldown(model: AppLockModel, state: GateState): Long {
    var remaining by remember { mutableLongStateOf(0L) }
    LaunchedEffect(state.epoch, state.working, state.message) {
        do {
            remaining = model.delayRemaining()
            if (remaining > 0) delay(minOf(1000, remaining))
        } while (remaining > 0)
    }
    return remaining
}

private enum class Stage { OVERVIEW, VERIFY, METHOD, NEW, CONFIRM }

@Composable
internal fun AppLockSettings(back: () -> Unit) {
    SecureScreen()
    val activity = LocalActivity.current as MainActivity
    val model = activity.appLock
    val state by model.state.collectAsStateWithLifecycle()
    key(state.epoch, state.config?.id) {
        val config = state.config
        var stage by remember { mutableStateOf(Stage.OVERVIEW) }
        var method by remember { mutableStateOf(LockMethod.PIN) }
        var old by remember { mutableStateOf("") }
        var chosen by remember { mutableStateOf("") }
        var input by remember { mutableStateOf("") }
        var removing by remember { mutableStateOf(false) }
        var biometrics by remember { mutableStateOf(config?.biometric != null) }
        var issue by remember { mutableStateOf<String?>(null) }
        val biometricReady = remember(state.epoch) { LockBiometrics.available(activity) }
        val remaining = cooldown(model, state)
        fun reset() {
            old = ""; chosen = ""; input = ""; issue = null
            biometrics = config?.biometric != null
            stage = Stage.OVERVIEW
        }
        LaunchedEffect(state.message, state.working) {
            if (!state.working && state.message != null && (stage == Stage.CONFIRM || stage == Stage.VERIFY)) {
                old = ""; chosen = ""; input = ""
                stage = if (config == null) Stage.METHOD else Stage.VERIFY
            }
        }
        Page {
            item { Heading("App lock", back = back) }
            when (stage) {
                Stage.OVERVIEW -> item {
                    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                        Supporting(if (config == null) "Require a credential when opening Toolbox or returning from another app."
                            else "Toolbox locks when it leaves the screen. Your ${config.method.label} can always unlock it.")
                        if (config == null) Button({ stage = Stage.METHOD }) { Text("Set up app lock") }
                        else {
                            Button(model::lock) { Text("Lock now") }
                            OutlinedButton({ removing = false; stage = Stage.VERIFY }) { Text("Change app lock") }
                            OutlinedButton({ removing = true; stage = Stage.VERIFY }) { Text("Turn off app lock") }
                        }
                    }
                }
                Stage.METHOD -> item {
                    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                        Text("Choose an app credential")
                        if (biometricReady) {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Checkbox(biometrics, { biometrics = it })
                                Text("Allow biometric unlock")
                            }
                        } else Supporting("Biometric unlock requires an enrolled, supported biometric in Android settings.")
                        Button({ method = LockMethod.PIN; stage = Stage.NEW }) { Text("Use PIN") }
                        OutlinedButton({ method = LockMethod.PATTERN; stage = Stage.NEW }) { Text("Use pattern") }
                    }
                }
                else -> item {
                    val selected = if (stage == Stage.VERIFY) requireNotNull(config).method else method
                    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                        Text(when (stage) {
                            Stage.VERIFY -> "Enter current ${selected.label}"
                            Stage.NEW -> "Choose new ${selected.label}"
                            else -> "Confirm new ${selected.label}"
                        }, style = MaterialTheme.typography.titleMedium)
                        LockInput(selected, input, !state.working) { input = it; issue = null }
                        if (remaining > 0) Supporting("Try again in ${(remaining + 999) / 1000} seconds.")
                        Button({
                            when (stage) {
                                Stage.VERIFY -> {
                                    if (removing) model.disable(input)
                                    else { old = input; stage = Stage.METHOD }
                                }
                                Stage.NEW -> { chosen = input; stage = Stage.CONFIRM }
                                Stage.CONFIRM -> {
                                    if (chosen == input) model.save(old, method, input, biometricReady && biometrics)
                                    else { chosen = ""; stage = Stage.NEW; issue = "The entries differed. Choose the credential again." }
                                }
                                else -> Unit
                            }
                            input = ""
                        }, enabled = !state.working && remaining == 0L && validLockCredential(selected, input)) {
                            Text(when {
                                removing && stage == Stage.VERIFY -> "Confirm turn off"
                                stage == Stage.CONFIRM -> "Save app lock"
                                else -> "Continue"
                            })
                        }
                        (issue ?: state.message)?.let { Supporting(it) }
                    }
                }
            }
            if (stage != Stage.OVERVIEW) item { TextButton({ reset() }, enabled = !state.working) { Text("Cancel setup") } }
        }
    }
}
private val LockMethod.label get() = if (this == LockMethod.PIN) "PIN" else "pattern"
