package dev.toolbox.feature.security

import java.security.SecureRandom
import org.junit.Assert.*
import org.junit.Test

class PasswordGeneratorTest {
    @Test fun allFifteenGroupCombinationsMeetTheirLengthAndAlphabet() {
        val generator = PasswordGenerator()
        val all = PasswordAlphabet.entries
        for (mask in 1 until (1 shl all.size)) {
            val groups = all.filterIndexed { index, _ -> mask and (1 shl index) != 0 }.toSet()
            for (length in listOf(12, PasswordGenerator.DEFAULT_LENGTH, 128)) {
                val value = generator.generate(length, groups)
                assertEquals(length, value.length)
                assertTrue(value.all { c -> groups.any { c in it.characters } })
                assertTrue(groups.all { group -> value.any { it in group.characters } })
            }
        }
    }

    @Test fun aMissingGroupTriggersACompleteNewSample() {
        val values = List(12) { 0 } + List(11) { 1 } + 26
        var used = 0
        val random = object : SecureRandom() {
            override fun nextInt(bound: Int): Int {
                assertEquals(36, bound)
                return values[used++]
            }
        }
        val result = PasswordGenerator(random).generate(12, linkedSetOf(PasswordAlphabet.LOWERCASE, PasswordAlphabet.DIGITS))
        assertEquals("b".repeat(11) + "0", result)
        assertEquals(values.size, used)
    }

    @Test fun invalidLengthsAndEmptyGroupSelectionAreRejected() {
        val generator = PasswordGenerator()
        for (n in listOf(-1, 0, 11, 129, Int.MAX_VALUE))
            assertThrows(IllegalArgumentException::class.java) { generator.generate(n, setOf(PasswordAlphabet.DIGITS)) }
        assertThrows(IllegalArgumentException::class.java) { generator.generate(24, emptySet()) }
    }
}
