package dev.toolbox.feature.text

import dev.toolbox.core.processing.SubtitleCue
import dev.toolbox.core.processing.Subtitles
import dev.toolbox.core.processing.TextOperation.SUBTITLES
import dev.toolbox.core.processing.TextRequest
import org.junit.Assert.*
import org.junit.Test

class SubtitleTest {
    @Test fun editorRoundTripsCueTimesUnicodeAndMultilineText() {
        val cues = listOf(SubtitleCue(20,1000,"東京 & me\nSecond line"), SubtitleCue(2000,3010,"Bye"))
        val srt = Subtitles.render(cues, false)
        val web = LocalTextProcessor().transform(TextRequest(SUBTITLES,srt,mode="WebVTT"))
        assertTrue(web.startsWith("WEBVTT\n\n00:00:00.020 --> 00:00:01.000"))
        assertTrue(web.contains("東京 &amp; me\nSecond line"))
        assertEquals(cues, Subtitles.read(web))
        assertEquals(srt, LocalTextProcessor().transform(TextRequest(SUBTITLES,web,mode="SRT")))
        assertEquals("text/vtt", TextRequest(SUBTITLES,web,mode="WebVTT").outputMime)
    }

    @Test fun rejectsInvalidOrderingMarkupAndUnsupportedTimingSettings() {
        for (text in listOf("00:00:00,200 --> 00:00:00,100\nlate", "00:00:00,000 --> 00:00:01,000\n<i>text",
            "WEBVTT\n\n00:00.000 --> 00:01.000 line:0\nhello")) {
            assertTrue(runCatching { Subtitles.read(text) }.isFailure)
        }
        assertTrue(runCatching { Subtitles.render(listOf(SubtitleCue(-2, 0, "hey")),false) }.isFailure)
    }
}
