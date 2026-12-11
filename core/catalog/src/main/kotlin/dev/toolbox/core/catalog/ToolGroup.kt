package dev.toolbox.core.catalog

enum class ToolStatus { AVAILABLE, PLANNED, UNSUPPORTED }

data class ToolEntry(val title: String, val status: ToolStatus, val detail: String, val kind: String? = null)
data class ToolGroup(val id: String, val title: String, val tools: List<ToolEntry>)
