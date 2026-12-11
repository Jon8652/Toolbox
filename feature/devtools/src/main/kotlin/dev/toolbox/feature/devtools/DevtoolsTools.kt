package dev.toolbox.feature.devtools

import dev.toolbox.core.catalog.ToolEntry
import dev.toolbox.core.catalog.ToolGroup
import dev.toolbox.core.catalog.ToolStatus
import dev.toolbox.core.processing.APK_ANALYZE
import dev.toolbox.core.processing.APK_EXTRACT

val devtoolsTools = ToolGroup(
    id = "devtools",
    title = "Developer tools",
    tools = listOf(
        ToolEntry("APK analyzer", ToolStatus.AVAILABLE, "Inspect an Android app package and save its details.", APK_ANALYZE),
        ToolEntry("APK extractor", ToolStatus.AVAILABLE, "Save a copy of an installed app’s APK files.", APK_EXTRACT),
    ),
)
