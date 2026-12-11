package dev.toolbox.feature.convert

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Test

class PortfolioFilenamesTest {
    @Test fun makesLeafNamesUniqueIncludingCaseInsensitivelyConflictingSuffixes() {
        val raw = listOf("../work/résumé.txt", "résumé (2).TXT", "C:\\private\\Résumé.txt", "../..", "a\nb\u202etxt", "photo")
        assertEquals(listOf("résumé.txt", "résumé (2).TXT", "Résumé (3).txt", "Attachment-4", "a_b_txt", "photo"),
            portfolioFilenames(raw))
    }

    @Test fun truncationLeavesWellFormedUnicodeAndResolvesCollisions() {
        val long = "x".repeat(199) + "🐈" + "extra"
        val names = portfolioFilenames(listOf(long, long))
        assertEquals("x".repeat(199), names[0])
        assertEquals(names[0] + " (2)", names[1])
        assertFalse(names.any { it.last().isHighSurrogate() })
    }
}
