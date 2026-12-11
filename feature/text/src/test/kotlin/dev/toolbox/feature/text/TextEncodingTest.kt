package dev.toolbox.feature.text

import dev.toolbox.core.processing.TextOperation
import dev.toolbox.core.processing.TextRequest
import dev.toolbox.core.processing.textEncodings
import org.junit.Assert.*
import org.junit.Test
import java.io.File

class TextEncodingTest {
    @Test fun eachEncodingRoundTripsWithExpectedFileSignature() {
        val engine = LocalTextProcessor()
        val output = File.createTempFile("text-encoding", ".txt")
        try {
            for (charset in textEncodings) {
                val source = when (charset) {
                    "US-ASCII" -> "Plain \r\n"
                    "windows-1252" -> "Café €"
                    "ISO-8859-1" -> "Café"
                    else -> "Café 東京 🎵"
                }
                val request = TextRequest(TextOperation.ENCODING, source, mode = charset)
                engine.writeResult(request, output)
                val data = output.readBytes()
                val prefix = when (charset) {
                    "UTF-16LE" -> byteArrayOf(-1, -2)
                    "UTF-16BE" -> byteArrayOf(-2, -1)
                    else -> byteArrayOf()
                }
                assertArrayEquals(prefix + source.toByteArray(java.nio.charset.Charset.forName(charset)), data)
                assertEquals(source, decodeText(data, charset))
            }
        } finally { output.delete() }
    }

    @Test fun checksMalformedInputsAndUnrepresentableOutputs() {
        assertEquals("A", decodeText(byteArrayOf(-17, -69, -65, 65), "UTF-8"))
        assertEquals("€", decodeText(byteArrayOf(-128), "windows-1252"))
        assertThrows(IllegalArgumentException::class.java) { decodeText(byteArrayOf(-1), "UTF-8") }
        assertThrows(IllegalArgumentException::class.java) { decodeText(byteArrayOf(65), "UTF-16BE") }
        assertThrows(IllegalArgumentException::class.java) { decodeText(byteArrayOf(-1,-2,65,0), "UTF-16BE") }
        assertThrows(IllegalArgumentException::class.java) { encodeText("☃", "ISO-8859-1") }
    }
}
