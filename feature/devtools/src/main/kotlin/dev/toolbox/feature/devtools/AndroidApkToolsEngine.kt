package dev.toolbox.feature.devtools

import android.content.Context
import dev.toolbox.core.processing.ApkSource
import dev.toolbox.core.processing.ApkToolsEngine
import java.io.File

class AndroidApkToolsEngine(context: Context) : ApkToolsEngine {
    private val analyzer = AndroidApkAnalyzer(context)
    private val extractor = AndroidApkExtractor(context)

    override suspend fun apps(): List<ApkSource> = extractor.apps()

    override suspend fun analyze(input: File, output: File, onProgress: suspend (Int) -> Unit) =
        analyzer.analyze(input, output, onProgress)

    override suspend fun extract(app: ApkSource, output: File, onProgress: suspend (Int) -> Unit) =
        extractor.extract(app, output, onProgress)
}
