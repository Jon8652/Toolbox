package dev.toolbox.feature.pdf

import dev.toolbox.core.processing.parsePdfPages
import dev.toolbox.core.processing.parsePdfGroups
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Test

class PdfPageRangeTest {
    @Test fun expandsInclusiveSpansInSelectionOrder() {
        assertEquals(listOf(4, 1, 2, 3, 8), parsePdfPages("4, 1 - 3, 8", 8))
        assertEquals(listOf(1), parsePdfPages("1-1", 1))
    }

    @Test fun rejectsAmbiguitiesAndInvalidPages() {
        for (bad in listOf("", "1,", ",1", "1,,2", "0", "-1", "+2", "4", "3-1", "1-4", "1-3,2", "all")) {
            assertThrows("Accepted '$bad'", IllegalArgumentException::class.java) { parsePdfPages(bad, 3) }
        }
    }

    @Test fun boundsExpansionAndInputBeforeAllocatingPages() {
        assertEquals(2_000, parsePdfPages("1-2000", 2_000).size)
        for (bad in listOf("1-2147483647", "1-999999999999", "9".repeat(16_385))) {
            assertThrows(IllegalArgumentException::class.java) { parsePdfPages(bad, 2_000) }
        }
        assertThrows(IllegalArgumentException::class.java) { parsePdfPages("1", Int.MAX_VALUE) }
    }

    @Test fun splitGroupsCanSkipPagesAndPreserveOrderButCannotOverlap() {
        assertEquals(listOf(listOf(6, 1), listOf(3, 4)), parsePdfGroups("6,1;3-4", 6))
        for (invalid in listOf("1-3;2,4", ";1", "1;", "1;;2", "1;7", "1 ".repeat(8_193))) {
            assertThrows(IllegalArgumentException::class.java) { parsePdfGroups(invalid, 6) }
        }
    }
}
