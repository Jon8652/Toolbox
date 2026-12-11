package dev.toolbox.feature.security

import java.security.SecureRandom

enum class PasswordAlphabet(val characters: String) {
    LOWERCASE("abcdefghijklmnopqrstuvwxyz"),
    UPPERCASE("ABCDEFGHIJKLMNOPQRSTUVWXYZ"),
    DIGITS("0123456789"),
    SYMBOLS(('!'..'~').filterNot(Char::isLetterOrDigit).joinToString("")),
}

class PasswordGenerator(private val random: SecureRandom = SecureRandom()) {
    fun generate(length: Int, alphabets: Set<PasswordAlphabet>): String {
        require(length in lengths) { "Choose a password length from 12 to 128." }
        require(alphabets.isNotEmpty()) { "Choose at least one character group." }
        val pool = alphabets.joinToString("") { it.characters }
        val candidate = CharArray(length)
        try {
            // Reject incomplete samples so every password satisfying the choices is equally likely.
            do {
                for (i in candidate.indices) candidate[i] = pool[random.nextInt(pool.length)]
            } while (alphabets.any { alphabet -> candidate.none { it in alphabet.characters } })
            return candidate.concatToString()
        } finally {
            candidate.fill('\u0000')
        }
    }

    companion object {
        val lengths = 12..128
        const val DEFAULT_LENGTH = 24
    }
}
