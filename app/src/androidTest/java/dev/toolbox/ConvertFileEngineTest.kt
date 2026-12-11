package dev.toolbox

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Color
import android.media.MediaExtractor
import android.media.MediaFormat
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import dev.toolbox.core.processing.ConvertOperation.*
import dev.toolbox.core.processing.ConvertOptions
import dev.toolbox.di.EngineModule
import java.io.File
import java.nio.file.Files
import java.util.zip.ZipFile
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class ConvertFileEngineTest {
    private val instrumentation = InstrumentationRegistry.getInstrumentation()
    private val context = instrumentation.targetContext
    private val dir = Files.createTempDirectory(context.cacheDir.toPath(), "file-conversions-").toFile()
    private val engine = EngineModule.conversions(context, EngineModule.pdfDocuments(context), EngineModule.imageDocuments(),
        EngineModule.video(), EngineModule.text())

    @After fun clean() { dir.deleteRecursively() }

    private suspend fun convert(options: ConvertOptions, source: File): File {
        val output = File(dir, options.operation.kind + "." + options.outputExtension)
        val steps = mutableListOf<Int>()
        engine.process(options, listOf(source), output) { steps += it }
        assertEquals(100, steps.last())
        return output
    }

    @Test fun markupFileConversionsProduceRequestedFormatAndPreserveUnicode() = runBlocking {
        val markdown = File(dir, "note.md").apply { writeText("# Café\n\n**Résumé**") }
        val html = convert(ConvertOptions(MARKDOWN_HTML), markdown)
        assertTrue(html.readText().contains("<h1>Café</h1>"))
        assertTrue(html.readText().contains("<strong>Résumé</strong>"))
        assertEquals("Café\n\nRésumé", convert(ConvertOptions(MARKDOWN_TEXT), markdown).readText().trim())
        val roundTrip = convert(ConvertOptions(HTML_MARKDOWN), html).readText()
        assertTrue(roundTrip.contains("# Café") && roundTrip.contains("**Résumé**"))
        assertTrue(convert(ConvertOptions(HTML_TEXT), html).readText().contains("Résumé"))
    }

    @Test fun sharedPdfRendererAndTextExtractorReopenConvertedPdf() = runBlocking {
        val source = File(dir, "plain.html").apply { writeText("<p>Visible text</p>") }
        val pdf = convert(ConvertOptions(HTML_PDF), source)
        assertTrue(convert(ConvertOptions(PDF_TEXT), pdf).readText().contains("Visible text"))
        val markdown = ConvertOptions(PDF_MARKDOWN)
        assertEquals("text/markdown", markdown.outputMime)
        assertEquals("converted.md", markdown.outputName)
        assertEquals("## Page 1\n\nVisible text\n", convert(markdown, pdf).readText())
        ZipFile(convert(ConvertOptions(PDF_IMAGES), pdf)).use { zip ->
            assertEquals(1, zip.size())
            val image = zip.getInputStream(zip.entries().nextElement()).use(BitmapFactory::decodeStream)
            assertNotNull(image)
            assertTrue(image.width > 100 && image.height > 100)
            image.recycle()
        }
    }

    @Test fun imageFileConversionProducesADecodableSelectedFormat() = runBlocking {
        val source = File(dir, "green.png")
        val image = Bitmap.createBitmap(11, 13, Bitmap.Config.ARGB_8888)
        try {
            image.eraseColor(Color.GREEN)
            source.outputStream().use { assertTrue(image.compress(Bitmap.CompressFormat.PNG, 100, it)) }
        } finally { image.recycle() }
        val converted = convert(ConvertOptions(IMAGE_FORMAT, imageFormat = "bmp"), source)
        val header = converted.inputStream().use { it.read() to it.read() }
        assertEquals('B'.code to 'M'.code, header)
        val bmp = requireNotNull(BitmapFactory.decodeFile(converted.path))
        try { assertEquals(11, bmp.width); assertEquals(13, bmp.height); assertEquals(Color.GREEN, bmp.getPixel(4,4)) }
        finally { bmp.recycle() }
    }

    @Test fun videoFileConversionWritesMatroskaAndPreservesPicture() = runBlocking {
        val source = File(dir, "clip.mp4")
        instrumentation.context.assets.open("convert-blue.mp4").use { input -> source.outputStream().use(input::copyTo) }
        val converted = convert(ConvertOptions(VIDEO_FORMAT, videoFormat = "mkv"), source)
        val magic = converted.inputStream().use { List(4) { _ -> it.read() } }
        assertEquals(listOf(0x1a,0x45,0xdf,0xa3), magic)
        val extractor = MediaExtractor()
        try {
            converted.inputStream().use { extractor.setDataSource(it.fd) }
            val picture = extractor.getTrackFormat(0)
            assertEquals("video/mp4v-es", picture.getString(MediaFormat.KEY_MIME))
            assertEquals(64, picture.getInteger(MediaFormat.KEY_WIDTH))
            assertEquals(96, picture.getInteger(MediaFormat.KEY_HEIGHT))
            extractor.selectTrack(0)
            assertTrue(extractor.sampleTime >= 0)
        } finally { extractor.release() }
    }
}
