package dev.toolbox.ui

import android.content.Context
import android.net.Uri
import dev.toolbox.core.jobs.JobRecord
import dev.toolbox.core.jobs.LocalDocuments
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext

internal suspend fun loadJobReport(context: Context, documents: LocalDocuments, record: JobRecord): String =
    withContext(Dispatchers.IO) {
        require(record.hasReadableReport()) { "Choose a completed report." }
        val uri = Uri.parse(record.output)
        documents.requireLocal(uri)
        val stream = requireNotNull(context.contentResolver.openInputStream(uri)) { "Could not open the saved report." }
        stream.bufferedReader(Charsets.UTF_8).use { reader ->
            val limit = 65_536
            val block = CharArray(4_096)
            val preview = StringBuilder()
            while (preview.length < limit) {
                ensureActive()
                val count = reader.read(block, 0, minOf(block.size, limit - preview.length))
                if (count < 0) break
                preview.append(block, 0, count)
            }
            if (preview.length == limit && reader.read() >= 0) {
                preview.append("\n\nPreview limited to 65,536 characters. The saved file contains the complete report.")
            }
            preview.toString()
        }
    }

