package dev.toolbox.feature.security

import org.junit.Assert.*
import org.junit.Test
import java.util.UUID

class NoteCipherTest {
    private val id = UUID.randomUUID()
    private val password = "étoile 54雲𐐷 sécurisée".toCharArray()
    private val note = NoteText("Café ☕", "A private body\nwith Unicode 雲🔒.")

    @Test fun freshSaltAndNonceOnEveryRevisionAndUnicodeRoundTrip() {
        val first = NoteCipher.seal(id, password, note)
        val second = NoteCipher.seal(id, password, note)
        assertFalse(first.copyOfRange(1, 17).contentEquals(second.copyOfRange(1, 17)))
        assertFalse(first.copyOfRange(17, 29).contentEquals(second.copyOfRange(17, 29)))
        assertEquals(note, NoteCipher.open(id, password, first))
        assertEquals(note, NoteCipher.open(id, password, second))
        assertFalse(String(first, Charsets.ISO_8859_1).contains("private body"))
    }

    @Test fun rejectsIncorrectCredentialIdentityTamperedCipherAndMalformedEnvelope() {
        val blob = NoteCipher.seal(id, password, note)
        assertThrows(CannotOpenNote::class.java) { NoteCipher.open(id, "incorrect-credential".toCharArray(), blob) }
        assertThrows(CannotOpenNote::class.java) { NoteCipher.open(UUID.randomUUID(), password, blob) }
        for (position in listOf(0, 5, 19, 33, blob.lastIndex)) {
            val altered = blob.clone().apply { this[position] = (this[position].toInt() xor 1).toByte() }
            assertThrows(CannotOpenNote::class.java) { NoteCipher.open(id, password, altered) }
        }
        assertThrows(CannotOpenNote::class.java) { NoteCipher.open(id, password, blob.copyOf(32)) }
    }

    @Test fun enforcesPasswordAndNoteSizeLimitsBeforeDerivation() {
        assertThrows(IllegalArgumentException::class.java) { NoteCipher.seal(id, "short".toCharArray(), note) }
        assertThrows(IllegalArgumentException::class.java) { NoteCipher.seal(id, CharArray(129) { 'x' }, note) }
        assertThrows(IllegalArgumentException::class.java) { NoteText(" ", "body") }
        assertThrows(IllegalArgumentException::class.java) { NoteText("x".repeat(121), "") }
        assertThrows(IllegalArgumentException::class.java) { NoteText("title", "x".repeat(32_769)) }
    }
}
