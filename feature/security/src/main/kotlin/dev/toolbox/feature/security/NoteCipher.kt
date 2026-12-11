package dev.toolbox.feature.security

import java.nio.ByteBuffer
import java.security.GeneralSecurityException
import java.security.SecureRandom
import java.util.UUID
import javax.crypto.Cipher
import javax.crypto.SecretKeyFactory
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.PBEKeySpec
import javax.crypto.spec.SecretKeySpec

data class NoteText(val title: String, val body: String) {
    init {
        require(title.isNotBlank() && title.length <= MAX_TITLE) { "Enter a title of up to 120 characters." }
        require(body.length <= MAX_BODY) { "The note exceeds 32,768 characters." }
    }

    companion object {
        const val MAX_TITLE = 120
        const val MAX_BODY = 32_768
    }
}

class CannotOpenNote : Exception("The password is incorrect or this note is damaged.")

/** Version 1 stores version || PBKDF2 salt || GCM nonce || ciphertext and authentication tag. */
object NoteCipher {
    const val MIN_PASSWORD = 12
    const val MAX_PASSWORD = 128
    private const val VERSION: Byte = 1
    private const val SALT = 16
    private const val NONCE = 12
    private const val HEADER = 1 + SALT + NONCE
    private const val TAG = 16
    private const val MAX_ENVELOPE = HEADER + TAG + 4 + (NoteText.MAX_TITLE + NoteText.MAX_BODY) * 4
    private val random = SecureRandom()

    fun seal(id: UUID, password: CharArray, text: NoteText): ByteArray {
        require(password.size in MIN_PASSWORD..MAX_PASSWORD) { "Use a password of 12–128 characters." }
        val salt = ByteArray(SALT).also(random::nextBytes)
        val nonce = ByteArray(NONCE).also(random::nextBytes)
        val title = text.title.toByteArray(Charsets.UTF_8)
        val body = text.body.toByteArray(Charsets.UTF_8)
        val clear = ByteBuffer.allocate(4 + title.size + body.size).putInt(title.size).put(title).put(body).array()
        try {
            val cipher = cipher(Cipher.ENCRYPT_MODE, id, password, salt, nonce)
            return ByteBuffer.allocate(HEADER + cipher.getOutputSize(clear.size))
                .put(VERSION).put(salt).put(nonce).put(cipher.doFinal(clear)).array()
        } finally {
            title.fill(0)
            body.fill(0)
            clear.fill(0)
        }
    }

    fun open(id: UUID, password: CharArray, envelope: ByteArray): NoteText {
        if (password.size !in MIN_PASSWORD..MAX_PASSWORD || envelope.size !in (HEADER + TAG + 4)..MAX_ENVELOPE ||
            envelope[0] != VERSION) throw CannotOpenNote()
        val salt = envelope.copyOfRange(1, 1 + SALT)
        val nonce = envelope.copyOfRange(1 + SALT, HEADER)
        val clear = try {
            cipher(Cipher.DECRYPT_MODE, id, password, salt, nonce).doFinal(envelope, HEADER, envelope.size - HEADER)
        } catch (_: GeneralSecurityException) {
            throw CannotOpenNote()
        }
        try {
            val size = ByteBuffer.wrap(clear).int
            if (size !in 1..(clear.size - 4) || size > NoteText.MAX_TITLE * 4) throw CannotOpenNote()
            return NoteText(String(clear, 4, size, Charsets.UTF_8), String(clear, 4 + size, clear.size - 4 - size, Charsets.UTF_8))
        } catch (_: IllegalArgumentException) {
            throw CannotOpenNote()
        } finally {
            clear.fill(0)
        }
    }

    private fun cipher(mode: Int, id: UUID, password: CharArray, salt: ByteArray, nonce: ByteArray): Cipher {
        val spec = PBEKeySpec(password, salt, 600_000, 256)
        val key = try { SecretKeyFactory.getInstance("PBKDF2WithHmacSHA256").generateSecret(spec).encoded }
        finally { spec.clearPassword() }
        try {
            return Cipher.getInstance("AES/GCM/NoPadding").apply {
                init(mode, SecretKeySpec(key, "AES"), GCMParameterSpec(TAG * 8, nonce))
                updateAAD("Toolbox secure note".toByteArray(Charsets.US_ASCII))
                updateAAD(ByteBuffer.allocate(17).put(VERSION).putLong(id.mostSignificantBits).putLong(id.leastSignificantBits).array())
            }
        } finally { key.fill(0) }
    }
}
