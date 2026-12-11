package dev.toolbox.core.catalog

import dev.toolbox.feature.pdf.pdfTools
import dev.toolbox.feature.image.imageTools
import dev.toolbox.feature.text.textTools
import dev.toolbox.feature.video.videoTools
import dev.toolbox.feature.convert.convertTools
import dev.toolbox.feature.audio.audioTools
import dev.toolbox.feature.files.filesTools
import dev.toolbox.feature.security.securityTools
import dev.toolbox.feature.devtools.devtoolsTools
import dev.toolbox.feature.media.mediaTools
import dev.toolbox.core.processing.VideoOperation
import dev.toolbox.core.processing.ConvertOperation

object ToolCatalog {
    val groups = listOf(
        pdfTools.copy(tools = pdfTools.tools + convertTools.tools.single { it.kind == ConvertOperation.PDF_MARKDOWN.kind }),
        imageTools, textTools, videoTools, convertTools,
        audioTools.copy(tools = audioTools.tools + videoTools.tools.single { it.title == VideoOperation.EXTRACT_AUDIO.title }),
        filesTools, securityTools, devtoolsTools, mediaTools(imageTools, videoTools, audioTools),
    )

    val availableByKind: Map<String, ToolEntry> = groups.flatMap { it.tools }
        .filter { it.status == ToolStatus.AVAILABLE && it.kind != null }
        .distinctBy { it.kind }
        .associateBy { requireNotNull(it.kind) }

    fun primaryGroup(kind: String): ToolGroup {
        val matches = groups.filter { group -> group.tools.any { it.kind == kind } }
        return matches.firstOrNull { it.id == kind || kind.startsWith(it.id + "_") } ?: matches.first()
    }
}
