package dev.toolbox.core.processing

import java.io.File

const val APK_ANALYZE = "apk_analyze"
const val APK_EXTRACT = "apk_extract"
const val APK_MAX_BYTES = ProcessingLimits.CLASSIC_CONTAINER_BYTES

/** Snapshot of a user-selectable installed app. The engine resolves its paths at export time. */
data class ApkSource(
    val packageName: String,
    val label: String,
    val versionCode: Long,
    val lastUpdateTime: Long,
    val splitNames: List<String>,
) {
    val isSplit: Boolean get() = splitNames.isNotEmpty()
}

interface ApkToolsEngine {
    suspend fun apps(): List<ApkSource>
    suspend fun analyze(input: File, output: File, onProgress: suspend (Int) -> Unit)
    suspend fun extract(app: ApkSource, output: File, onProgress: suspend (Int) -> Unit)
}
