package dev.toolbox.ui

import android.content.ClipboardManager
import android.os.Build
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import dev.toolbox.feature.security.PasswordAlphabet

@Composable
internal fun PasswordGeneratorPage(back: () -> Unit) {
    SecureScreen()
    val model: PasswordGeneratorModel = viewModel()
    val state by model.state.collectAsStateWithLifecycle()
    val owner = LocalLifecycleOwner.current
    val clipboard = rememberSecurityClipboard()
    var message by remember { mutableStateOf<String?>(null) }
    DisposableEffect(owner, model) {
        val events = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_PAUSE) {
                model.discard()
                message = null
            }
        }
        owner.lifecycle.addObserver(events)
        onDispose {
            owner.lifecycle.removeObserver(events)
            model.discard()
        }
    }
    Page {
        item { Heading("Password generator", back = back) }
        item {
            OutlinedTextField(state.length, { model.length(it); message = null }, Modifier.fillMaxWidth(),
                label = { Text("Length (12–128)") }, singleLine = true, isError = !state.validLength,
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number))
        }
        item {
            Column {
                SectionTitle("Character groups")
                for (group in PasswordAlphabet.entries) {
                    val selected = group in state.alphabets
                    Row(Modifier.fillMaxWidth().toggleable(value = selected, role = Role.Checkbox,
                        onValueChange = { model.toggle(group); message = null }).padding(vertical = 8.dp),
                        horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.CenterVertically) {
                        Checkbox(selected, null)
                        Text(when (group) {
                            PasswordAlphabet.LOWERCASE -> "Lowercase letters"
                            PasswordAlphabet.UPPERCASE -> "Uppercase letters"
                            PasswordAlphabet.DIGITS -> "Digits"
                            PasswordAlphabet.SYMBOLS -> "Symbols"
                        })
                    }
                }
                if (state.alphabets.isEmpty()) Supporting("Choose at least one character group.")
            }
        }
        item {
            Button({ message = null; model.generate() },
                enabled = !state.busy && state.validLength && state.alphabets.isNotEmpty()) { Text("Generate password") }
        }
        state.password?.let { password ->
            item {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(if (state.revealed) password else "••••••••••••", Modifier.testTag("generatedPassword"),
                        fontFamily = FontFamily.Monospace, style = MaterialTheme.typography.titleMedium)
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        TextButton(model::reveal) { Text(if (state.revealed) "Hide password" else "Show password") }
                        OutlinedButton(onClick = {
                            try {
                                if (clipboard == null) message = "The system clipboard is unavailable."
                                else {
                                    clipboard.copyPassword(password)
                                    message = if (Build.VERSION.SDK_INT < 33) "Password copied." else null
                                }
                            } catch (_: SecurityException) { message = "Android denied clipboard access." }
                        }) { Text("Copy password") }
                    }
                }
            }
        }
        message?.let { item { Supporting(it) } }
    }
}

@Composable
internal fun ClipboardPage(back: () -> Unit) {
    val clipboard = rememberSecurityClipboard()
    var message by remember { mutableStateOf<String?>(null) }
    Page {
        item { Heading("Clipboard clearing", "Clear the current item on the system clipboard.", back) }
        item {
            Button(onClick = {
                message = try {
                    if (clipboard == null) "The system clipboard is unavailable."
                    else {
                        clipboard.clear()
                        if (Build.VERSION.SDK_INT >= 28) "Clipboard cleared." else "Clipboard replaced with empty text."
                    }
                } catch (_: SecurityException) { "Android denied clipboard access." }
            }) { Text("Clear clipboard") }
        }
        message?.let { item { Supporting(it) } }
    }
}

@Composable
private fun rememberSecurityClipboard(): SecurityClipboard? {
    val context = LocalContext.current
    return remember(context) { context.getSystemService(ClipboardManager::class.java)?.let(::SecurityClipboard) }
}
