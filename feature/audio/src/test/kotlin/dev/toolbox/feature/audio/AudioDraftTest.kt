package dev.toolbox.feature.audio

import java.io.File
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class AudioDraftTest {
    @get:Rule val dir = TemporaryFolder()

    @Test fun manualNotesKeepUnicodeDelimitersAndMillisecondPrecision() {
        assertEquals(listOf(TimedNote(0, "Résumé"), TimedNote(61_234, "聞く | again")),
            parseAudioNotes("0 | Résumé\n61234 | 聞く | again\n"))
        assertEquals("01:01:01.001", formatAudioTime(3_661_001))
    }

    @Test fun malformedEmptyOutOfOrderAndOversizedNotesAreRejected() {
        for (text in listOf("", "-1 | a", "0 |  ", "not a cue", "55 | b\n4 | a", "1800001 | late",
                "0 | a\u0000b", "0 | " + "x".repeat(65_536))) {
            assertThrows(IllegalArgumentException::class.java) { parseAudioNotes(text) }
        }
    }

    private val packet = byteArrayOf(0xff.toByte(), 0xfb.toByte(), 0x58, 0xc0.toByte()) + ByteArray(250) { it.toByte() }

    @Test fun taglessMp3CanSetUpdateAndClearFieldsWithoutChangingPayload() = runBlocking {
        val source = dir.newFile().apply { writeBytes(packet) }
        val first = dir.newFile()
        editMp3(source, first, "title=Café\nartist=東京\nalbum=A=B\nyear=2026\ntrack=2/3\ngenre=Folk") {}
        assertEquals("A=B", first.inputStream().use(::readMp3Fields)["album"])
        assertEquals("東京", first.inputStream().use(::readMp3Fields)["artist"])
        val second = dir.newFile()
        editMp3(first, second, "title=\ntrack=3/3") {}
        assertEquals(mapOf("artist" to "東京", "album" to "A=B", "year" to "2026", "track" to "3/3", "genre" to "Folk"),
            second.inputStream().use(::readMp3Fields))
        assertArrayEquals(packet, second.readBytes().takeLast(packet.size).toByteArray())
        assertArrayEquals(packet, source.readBytes())
    }

    @Test fun v24OpaqueFrameAndId3v1CommentSurviveSelectiveEdits() = runBlocking {
        val image = byteArrayOf(1, 2, 3)
        val frame = "APIC".toByteArray() + byteArrayOf(0,0,0,3,0,0) + image
        val header = "ID3".toByteArray() + byteArrayOf(4,0,0,0,0,0,frame.size.toByte())
        val v1 = ByteArray(128)
        "TAGOld".toByteArray().copyInto(v1)
        "Notes".toByteArray().copyInto(v1,97)
        val source = dir.newFile().apply { writeBytes(header + frame + packet + v1) }
        val output = dir.newFile()
        editMp3(source, output, "title=New\ntrack=9\ngenre=43") {}
        val bytes = output.readBytes()
        assertEquals(4, bytes[3].toInt())
        assertArrayEquals(frame, bytes.copyOfRange(10, 10 + frame.size))
        assertArrayEquals(packet, bytes.copyOfRange(bytes.size - 128 - packet.size, bytes.size - 128))
        val tail = bytes.takeLast(128).toByteArray()
        assertEquals("TAGNew", String(tail,0,6,Charsets.US_ASCII))
        assertEquals("Notes", String(tail,97,5,Charsets.US_ASCII))
        assertEquals(9, tail[126].toInt())
        assertEquals(43, tail[127].toInt())
    }

    @Test fun badEditsUnsafeHeadersAndInvalidFrameLengthsFailBeforeWriting() {
        val source = dir.newFile().apply { writeBytes(packet) }
        val result = dir.newFile()
        for (edit in listOf("title", "x=val", "title=a\ntitle=b", "artist=" + "x".repeat(1025))) {
            assertThrows(IllegalArgumentException::class.java) { runBlocking { editMp3(source, result, edit) {} } }
        }
        for (header in listOf(byteArrayOf(2,0,0,0,0,0,0), byteArrayOf(3,0,0x40,0,0,0,0),
                byteArrayOf(4,0,0,0,0,0,10) + "TIT2".toByteArray() + byteArrayOf(0,0,127,127,0,0))) {
            source.writeBytes("ID3".toByteArray() + header + packet)
            assertThrows(IllegalArgumentException::class.java) { runBlocking { editMp3(source, result,"title=a") {} } }
        }
        val opaque = "XABC".toByteArray() + byteArrayOf(0,0,0,2,0,0,100,5)
        source.writeBytes("ID3".toByteArray() + byteArrayOf(3,0,0,0,0,0,opaque.size.toByte()) + opaque + packet)
        assertThrows(IllegalArgumentException::class.java) { runBlocking { editMp3(source,result,"title=東京") {} } }
        assertEquals(0L, result.length())
        runBlocking { editMp3(source,result,"title=Hello") {} }
        assertArrayEquals(opaque,result.readBytes().copyOfRange(10,10+opaque.size))
    }
}
