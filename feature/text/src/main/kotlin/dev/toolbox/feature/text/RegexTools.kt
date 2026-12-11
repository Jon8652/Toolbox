package dev.toolbox.feature.text

import com.google.re2j.Matcher
import com.google.re2j.Pattern
import com.google.re2j.PatternSyntaxException
import dev.toolbox.core.processing.TEXT_INPUT_LIMIT
import dev.toolbox.core.processing.TEXT_OUTPUT_LIMIT

/** RE2/J matching is linear in input size for a given expression. */
object RegexTools {
    fun transform(source: String, find: String, replacement: String, mode: String): String {
        require(source.length <= TEXT_INPUT_LIMIT && find.length in 1..512 && replacement.length <= 1024) {
            "Enter a pattern of 1–512 characters and a replacement of up to 1,024 characters."
        }
        val pattern = try {
            Pattern.compile(find)
        } catch (invalid: PatternSyntaxException) {
            throw IllegalArgumentException("Invalid RE2 expression: ${invalid.description}.")
        }
        val matcher = pattern.matcher(source)
        return when (mode) {
            "Find" -> reportMatches(matcher)
            "Replace" -> replace(source, matcher, replacement)
            else -> throw IllegalArgumentException("Choose Find or Replace.")
        }
    }

    private fun reportMatches(matcher: Matcher): String {
        val result = StringBuilder()
        var count = 0
        while (matcher.find()) {
            require(++count <= 4096) { "The report exceeds 4,096 matches. Narrow the expression." }
            if (count == 1) result.append("Start\tEnd\tMatch\n")
            val escaped = matcher.group().replace("\\", "\\\\").replace("\t", "\\t")
                .replace("\r", "\\r").replace("\n", "\\n")
            result.appendBounded("${matcher.start()}\t${matcher.end()}\t$escaped\n")
        }
        return if (count == 0) "No matches." else result.toString()
    }

    private sealed interface Replacement {
        data class Literal(val value: String) : Replacement
        data class Group(val index: Int) : Replacement
    }

    private fun parseReplacement(input: String, groups: Int): List<Replacement> = buildList {
        val literal = StringBuilder()
        var pos = 0
        while (pos < input.length) {
            val ch = input[pos++]
            if (ch != '$') {
                literal.append(ch)
                continue
            }
            if (pos < input.length && input[pos] == '$') {
                literal.append('$')
                pos++
                continue
            }
            if (literal.isNotEmpty()) {
                add(Replacement.Literal(literal.toString()))
                literal.setLength(0)
            }
            val start = pos
            while (pos < input.length && input[pos] in '0'..'9') pos++
            val index = input.substring(start, pos).toIntOrNull()
            require(index != null && index in 0..groups) {
                "Use a numbered capture such as \$1, \$0 for the whole match, or \$\$ for a dollar sign."
            }
            add(Replacement.Group(index))
        }
        if (literal.isNotEmpty()) add(Replacement.Literal(literal.toString()))
    }

    private fun replace(input: String, matcher: Matcher, template: String): String {
        val parts = parseReplacement(template, matcher.groupCount())
        val result = StringBuilder()
        var offset = 0
        while (matcher.find()) {
            result.appendBounded(input.substring(offset, matcher.start()))
            for (part in parts) {
                when (part) {
                    is Replacement.Literal -> result.appendBounded(part.value)
                    is Replacement.Group -> result.appendBounded(matcher.group(part.index).orEmpty())
                }
            }
            offset = matcher.end()
        }
        result.appendBounded(input.substring(offset))
        return result.toString()
    }

    private fun StringBuilder.appendBounded(value: String) {
        require(length + value.length <= TEXT_OUTPUT_LIMIT) { "The regex result exceeds the output limit." }
        append(value)
    }
}
