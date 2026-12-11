package dev.toolbox.di

import android.content.Context
import dagger.Module
import dagger.Provides
import dagger.hilt.InstallIn
import dagger.hilt.android.qualifiers.ApplicationContext
import dagger.hilt.components.SingletonComponent
import dev.toolbox.core.processing.ProcessingEngine
import dev.toolbox.core.processing.ApkToolsEngine
import dev.toolbox.feature.devtools.AndroidApkToolsEngine
import dev.toolbox.core.processing.PdfProcessor
import dev.toolbox.core.processing.ImageProcessor
import dev.toolbox.core.processing.TextProcessor
import dev.toolbox.core.processing.VideoProcessor
import dev.toolbox.core.processing.ConvertProcessor
import dev.toolbox.feature.audio.AudioFileProcessor
import dev.toolbox.feature.convert.DocumentConversions
import dev.toolbox.feature.video.ToolboxVideoProcessor
import dev.toolbox.feature.text.LocalTextProcessor
import dev.toolbox.feature.pdf.PdfDocumentEngine
import dev.toolbox.feature.image.ImageCompressionEngine
import dev.toolbox.feature.pdf.PdfMergeEngine
import javax.inject.Named

@Module
@InstallIn(SingletonComponent::class)
object EngineModule {
    @Provides
    fun apkTools(@ApplicationContext context: Context): ApkToolsEngine = AndroidApkToolsEngine(context)

    @Provides
    fun conversions(@ApplicationContext context: Context, pdf: PdfProcessor, image: ImageProcessor,
                    video: VideoProcessor, text: TextProcessor): ConvertProcessor =
        LocalConvertProcessor(DocumentConversions(context), AudioFileProcessor(), pdf, image, video, text)

    @Provides
    fun video(): VideoProcessor = ToolboxVideoProcessor()

    @Provides
    fun text(): TextProcessor = LocalTextProcessor()

    @Provides @Named("pdf")
    fun pdf(@ApplicationContext context: Context): ProcessingEngine = PdfMergeEngine(context)

    @Provides @Named("image")
    fun image(): ProcessingEngine = ImageCompressionEngine()

    @Provides
    fun imageDocuments(): ImageProcessor = ImageCompressionEngine()

    @Provides
    fun pdfDocuments(@ApplicationContext context: Context): PdfProcessor = PdfDocumentEngine(context)
}
