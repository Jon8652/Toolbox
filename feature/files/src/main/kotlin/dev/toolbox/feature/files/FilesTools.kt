package dev.toolbox.feature.files

import dev.toolbox.core.catalog.ToolEntry
import dev.toolbox.core.catalog.ToolGroup
import dev.toolbox.core.catalog.ToolStatus

val filesTools = ToolGroup("files", "Files", listOf(
    ToolEntry("Files used by Toolbox", ToolStatus.AVAILABLE,
        "Find an imported document, submitted source or completed output and open it with read access.", "files_recent"),
))
