package dev.toolbox.ui

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import dev.toolbox.feature.security.PasswordAlphabet
import dev.toolbox.feature.security.PasswordGenerator
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

internal data class PasswordToolState(
    val length: String = PasswordGenerator.DEFAULT_LENGTH.toString(),
    val alphabets: Set<PasswordAlphabet> = PasswordAlphabet.entries.toSet(),
    val password: String? = null,
    val busy: Boolean = false,
    val revealed: Boolean = false,
) {
    val validLength get() = length.toIntOrNull()?.let { it in PasswordGenerator.lengths } == true
    override fun toString() = "PasswordToolState(length=$length, alphabets=$alphabets, busy=$busy)"
}

internal class PasswordGeneratorModel : ViewModel() {
    private val generator = PasswordGenerator()
    private val mutable = MutableStateFlow(PasswordToolState())
    val state = mutable.asStateFlow()
    private var generation: Job? = null

    fun length(value: String) {
        if (value.length > 3 || value.any { it !in '0'..'9' }) return
        discard()
        mutable.update { it.copy(length = value) }
    }

    fun toggle(group: PasswordAlphabet) {
        discard()
        mutable.update { it.copy(alphabets = if (group in it.alphabets) it.alphabets - group else it.alphabets + group) }
    }

    fun generate() {
        val options = mutable.value
        if (!options.validLength || options.alphabets.isEmpty() || options.busy) return
        mutable.update { it.copy(busy = true, password = null, revealed = false) }
        generation = viewModelScope.launch {
            val value = withContext(Dispatchers.Default) { generator.generate(options.length.toInt(), options.alphabets) }
            mutable.update { it.copy(busy = false, password = value) }
        }
    }

    fun reveal() {
        mutable.update { it.copy(revealed = it.password != null && !it.revealed) }
    }

    fun discard() {
        generation?.cancel()
        mutable.update { it.copy(busy = false, password = null, revealed = false) }
    }
}
