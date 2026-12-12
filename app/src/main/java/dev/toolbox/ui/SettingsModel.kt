package dev.toolbox.ui

import android.content.Context
import android.content.SharedPreferences
import androidx.annotation.MainThread
import androidx.lifecycle.ViewModel
import dagger.hilt.android.lifecycle.HiltViewModel
import dagger.hilt.android.qualifiers.ApplicationContext
import dev.toolbox.core.catalog.ToolCatalog
import dev.toolbox.core.catalog.ToolEntry
import dev.toolbox.core.catalog.ToolGroup
import dev.toolbox.core.catalog.ToolStatus
import dev.toolbox.core.processing.VideoOperation
import javax.inject.Inject
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow

internal enum class ThemeMode(val title: String) {
    SYSTEM("Follow system"), LIGHT("Light"), DARK("Dark");

    fun isDark(systemDark: Boolean): Boolean = when (this) {
        SYSTEM -> systemDark
        LIGHT -> false
        DARK -> true
    }
}

internal data class SettingsState(
    val theme: ThemeMode,
    val pins: List<String>,
    val rememberLast: Boolean,
    val lastUsed: Map<String, String>,
    val experimentalVideoUpscale: Boolean = false,
) {
    fun enabledTool(kind: String) = experimentalVideoUpscale || kind != VideoOperation.UPSCALE.kind
    val visiblePins get() = pins.filter(::enabledTool)

    fun toolsFor(group: ToolGroup): List<ToolEntry> {
        val tools = if (experimentalVideoUpscale) group.tools else group.tools.filterNot { it.title == VideoOperation.UPSCALE.title }
        val last = lastUsed[group.id]?.takeIf { rememberLast } ?: return tools
        val recent = tools.firstOrNull { it.kind == last && it.status == ToolStatus.AVAILABLE } ?: return tools
        return listOf(recent) + tools.filterNot { it == recent }
    }
}

@HiltViewModel
internal class SettingsModel @Inject constructor(@param:ApplicationContext context: Context) : ViewModel() {
    private val store = context.getSharedPreferences("toolbox_tool_preferences", Context.MODE_PRIVATE)
    private val mutable = MutableStateFlow(readSettings())
    val state = mutable.asStateFlow()
    private val listener = SharedPreferences.OnSharedPreferenceChangeListener { _, _ -> mutable.value = readSettings() }

    init { store.registerOnSharedPreferenceChangeListener(listener) }

    override fun onCleared() { store.unregisterOnSharedPreferenceChangeListener(listener) }

    private fun readSettings(): SettingsState {
        val rememberLast = store.getBoolean("remember_last", false)
        val theme = store.getString("theme", null)
        return SettingsState(
            theme = ThemeMode.entries.firstOrNull { it.name == theme } ?: ThemeMode.SYSTEM,
            pins = store.getString("pins", "pdf,image").orEmpty().split(',').filter(String::isNotBlank).distinct(),
            rememberLast = rememberLast,
            experimentalVideoUpscale = store.getBoolean("experimental_video_upscale", false),
            lastUsed = if (rememberLast) ToolCatalog.groups.mapNotNull { group ->
                store.getString("recent_${group.id}", null)?.let { group.id to it }
            }.toMap() else emptyMap(),
        )
    }

    @MainThread
    fun setTheme(theme: ThemeMode) {
        store.edit().putString("theme", theme.name).apply()
    }

    @MainThread
    fun setExperimentalVideoUpscale(enabled: Boolean) {
        store.edit().putBoolean("experimental_video_upscale", enabled).apply()
    }

    @MainThread
    fun pin(kind: String, pinned: Boolean) {
        val old = mutable.value.pins
        if (pinned == (kind in old) || kind !in ToolCatalog.availableByKind) return
        savePins(if (pinned) old + kind else old - kind)
    }

    @MainThread
    fun movePin(kind: String, direction: Int) {
        val pins = mutable.value.pins.toMutableList()
        val index = pins.indexOf(kind)
        if (index < 0 || kind !in ToolCatalog.availableByKind || direction !in listOf(-1, 1)) return
        val visible = mutable.value.visiblePins.filter { it in ToolCatalog.availableByKind }
        val next = visible.getOrNull(visible.indexOf(kind) + direction) ?: return
        val other = pins.indexOf(next)
        pins[index] = pins[other]
        pins[other] = kind
        savePins(pins)
    }

    private fun savePins(pins: List<String>) {
        store.edit().putString("pins", pins.joinToString(",")).apply()
    }

    @MainThread
    fun setRememberLast(enabled: Boolean) {
        val edit = store.edit().putBoolean("remember_last", enabled)
        if (!enabled) ToolCatalog.groups.forEach { edit.remove("recent_${it.id}") }
        edit.apply()
    }

    @MainThread
    fun opened(groupId: String, kind: String) {
        val current = mutable.value
        if (!current.rememberLast || current.lastUsed[groupId] == kind) return
        store.edit().putString("recent_$groupId", kind).apply()
    }
}
