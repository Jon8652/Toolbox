package dev.toolbox.feature.audio

import android.graphics.BitmapFactory
import android.graphics.Color
import android.media.MediaMetadataRetriever
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import dev.toolbox.core.processing.ConvertOperation.*
import dev.toolbox.core.processing.ConvertOptions
import java.io.File
import java.nio.file.Files
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class AudioCompanionTest {
    private val instrumentation = InstrumentationRegistry.getInstrumentation()
    private val dir = Files.createTempDirectory(instrumentation.targetContext.cacheDir.toPath(), "companion-").toFile()
    private val engine = AudioCompanionTools()
    private fun fixture(ext: String) = File(dir, "source.$ext").also { f ->
        instrumentation.context.assets.open("levels.$ext").use { stream -> f.outputStream().use(stream::copyTo) }
    }
    @After fun clean() { dir.deleteRecursively() }

    @Test fun editedMp3ReopensInAndroidAndRetainsEveryAudioByte() = runBlocking {
        val source = fixture("mp3")
        val original = source.readBytes()
        val output = File(dir, "edited.mp3")
        val steps = mutableListOf<Int>()
        engine.process(ConvertOptions(AUDIO_TAGS, audioTags = "title=Résumé\nartist=李"), source, output) { steps += it }
        val reader = MediaMetadataRetriever()
        try {
            output.inputStream().use { reader.setDataSource(it.fd) }
            assertEquals("Résumé", reader.extractMetadata(MediaMetadataRetriever.METADATA_KEY_TITLE))
            assertEquals("李", reader.extractMetadata(MediaMetadataRetriever.METADATA_KEY_ARTIST))
        } finally { reader.release() }
        fun payload(bytes: ByteArray): ByteArray {
            val size = (6..9).fold(0) { n, i -> 128 * n + bytes[i].toInt() }
            return bytes.copyOfRange(size + 10, bytes.size)
        }
        assertArrayEquals(payload(original), payload(output.readBytes()))
        assertArrayEquals(original, source.readBytes())
        assertEquals(100, steps.last())
    }

    @Test fun taglessMp3GetsReadableUnicodeMetadata() = runBlocking {
        val source = fixture("mp3")
        val bytes = source.readBytes()
        val size = (6..9).fold(0) { n, i -> 128 * n + bytes[i].toInt() }
        source.writeBytes(bytes.copyOfRange(10 + size, bytes.size))
        val out = File(dir, "new-id3.mp3")
        engine.process(ConvertOptions(AUDIO_TAGS, audioTags = "title=Résumé\nartist=李"), source, out) {}
        val reader = MediaMetadataRetriever()
        try {
            out.inputStream().use { reader.setDataSource(it.fd) }
            assertEquals("Résumé",reader.extractMetadata(MediaMetadataRetriever.METADATA_KEY_TITLE))
            assertEquals("李",reader.extractMetadata(MediaMetadataRetriever.METADATA_KEY_ARTIST))
        } finally { reader.release() }
    }

    @Test fun unicodeEditPromotesExistingV23AndPreservesItsArtistAndYear() = runBlocking {
        val source = fixture("mp3")
        val bytes = source.readBytes()
        val size = (6..9).fold(0) { n, i -> 128 * n + bytes[i].toInt() }
        fun frame(id: String, value: String): ByteArray {
            val payload = value.toByteArray(Charsets.ISO_8859_1)
            return id.toByteArray() + byteArrayOf(0,0,0,(payload.size+1).toByte(),0,0,0) + payload
        }
        val old = frame("TPE1","Müller") + frame("TYER","2001")
        source.writeBytes("ID3".toByteArray() + byteArrayOf(3,0,0,0,0,0,old.size.toByte()) + old + bytes.copyOfRange(10+size,bytes.size))
        val out = File(dir,"v23-edited.mp3")
        engine.process(ConvertOptions(AUDIO_TAGS, audioTags = "title=Résumé 李"),source,out) {}
        assertEquals("2001",out.inputStream().use(::readMp3Fields)["year"])
        val reader = MediaMetadataRetriever()
        try {
            out.inputStream().use { reader.setDataSource(it.fd) }
            assertEquals("Résumé 李",reader.extractMetadata(MediaMetadataRetriever.METADATA_KEY_TITLE))
            assertEquals("Müller",reader.extractMetadata(MediaMetadataRetriever.METADATA_KEY_ARTIST))
        } finally { reader.release() }
    }

    @Test fun waveformIsDecodableAndTracksBothMeasuredSignalLevels() = runBlocking {
        val out = File(dir, "wave.png")
        val steps = mutableListOf<Int>()
        engine.process(ConvertOptions(AUDIO_WAVEFORM), fixture("wav"), out) { steps += it }
        val bitmap = requireNotNull(BitmapFactory.decodeFile(out.path))
        try {
            assertEquals(1200,bitmap.width)
            assertEquals(300,bitmap.height)
            val ink = Color.rgb(0,102,101)
            fun heightAt(x: Int) = (10..240).count { bitmap.getPixel(x,it) == ink }
            val quiet = (335..385).sumOf(::heightAt)
            val loud = (875..925).sumOf(::heightAt)
            assertTrue("Expected quiet signal, saw $quiet",quiet > 100)
            assertTrue("Expected louder second half, saw $quiet then $loud",loud > 2 * quiet)
            assertTrue(steps.zipWithNext().all { (a,b) -> a <= b })
            assertEquals(100, steps.last())
        } finally { bitmap.recycle() }
    }

    @Test fun notesExportExactUtf8AndRejectCuesAtOrBeyondDecodedEnd() = runBlocking {
        val source = fixture("wav")
        val original = source.readBytes()
        val out = File(dir,"notes.txt")
        val valid = ConvertOptions(AUDIO_NOTES,audioNotes = "0 | Début\n999 | 終わり")
        engine.process(valid,source,out) {}
        assertArrayEquals("00:00:00.000\tDébut\n00:00:00.999\t終わり\n".toByteArray(), out.readBytes())
        val bad = File(dir, "failed.txt")
        val failure = runCatching { engine.process(valid.copy(audioNotes = "1000 | End"),source,bad) {} }.exceptionOrNull()
        assertTrue(failure?.message, failure is IllegalArgumentException)
        assertFalse(bad.exists())
        assertArrayEquals(original, source.readBytes())
    }

    @Test fun cancellationRemovesPcmAndPartialOutputsAndWrongInputCannotOverwriteSource() = runBlocking {
        val source = fixture("wav")
        val output = File(dir, "result")
        val wave = ConvertOptions(AUDIO_WAVEFORM)
        val failure = runCatching { engine.process(wave,source,output) { if (it >= 72) throw CancellationException() } }.exceptionOrNull()
        assertTrue(failure is CancellationException)
        assertEquals(listOf(source), dir.listFiles()!!.toList())
        assertTrue(runCatching { engine.process(wave,source,source) {} }.isFailure)
        assertTrue(runCatching { engine.process(ConvertOptions(AUDIO_TAGS,audioTags = "title=no"),source,output) {} }.isFailure)
        assertFalse(output.exists())
    }
}
