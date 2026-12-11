package dev.toolbox.core.processing

import java.io.File

/** Processes ordered, private seekable files. The caller owns scratch cleanup and SAF publication. */
fun interface ProcessingEngine {
    suspend fun process(
        inputs: List<File>,
        output: File,
        quality: Int,
        onProgress: suspend (Int) -> Unit,
    )
}
