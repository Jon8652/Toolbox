package dev.toolbox.feature.security

import dev.toolbox.core.catalog.ToolEntry
import dev.toolbox.core.catalog.ToolGroup
import dev.toolbox.core.catalog.ToolStatus

val securityTools = ToolGroup(
    id = "security",
    title = "Security & privacy",
    tools = listOf(
        ToolEntry("Password generator", ToolStatus.AVAILABLE, "Generate a random password with the length and characters you choose.", "security_password"),
        ToolEntry("App lock", ToolStatus.AVAILABLE, "Protect Toolbox with a PIN, pattern or enrolled biometric.", "security_lock"),
        ToolEntry("Secure notes", ToolStatus.AVAILABLE, "Write and unlock notes with a separate password for each note.", "security_notes"),
        ToolEntry("Clipboard clearing", ToolStatus.AVAILABLE, "Clear the system clipboard on this device.", "security_clipboard"),
        ToolEntry("No ads or tracking", ToolStatus.AVAILABLE, "View Toolbox’s advertising and data collection practices.", "security_no_tracking"),
        ToolEntry("Local-only processing", ToolStatus.AVAILABLE, "Review how tools use device storage and permissions.", "security_local"),
    ),
)
