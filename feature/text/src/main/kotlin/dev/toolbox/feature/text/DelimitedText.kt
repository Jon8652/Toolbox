package dev.toolbox.feature.text

/** Read one field at a time. Quoted line endings and doubled quotes belong to the field. */
internal fun convertDelimiter(source: String, mode: String): String {
    if (source.isEmpty()) return ""
    val from =
        when (mode) {
            "TSV to CSV" -> '\t'
            "Semicolon to CSV" -> ';'
            else -> ','
        }
    val to =
        when (mode) {
            "CSV to TSV" -> '\t'
            "CSV to semicolon" -> ';'
            else -> ','
        }
    return buildString {
        var pos = 0
        var fields = 0
        while (true) {
            require(++fields <= 16_384) { "A table may contain up to 16,384 cells." }
            val quoted = source.getOrNull(pos) == '"'
            val field = StringBuilder()
            if (quoted) {
                pos++
                var closed = false
                while (pos < source.length) {
                    val c = source[pos++]
                    if (c != '"') field.append(c)
                    else if (source.getOrNull(pos) == '"') {
                        field.append('"')
                        pos++
                    } else {
                        closed = true
                        break
                    }
                }
                require(closed) { "A quoted field was left open." }
            } else {
                while (
                    pos < source.length &&
                        source[pos] != from &&
                        source[pos] != '\r' &&
                        source[pos] != '\n'
                ) {
                    require(source[pos] != '"') { "Quotes must enclose the entire field." }
                    field.append(source[pos++])
                }
            }
            if (
                field.any { it == to || it == '\r' || it == '\n' || it == '"' } ||
                    quoted && field.isEmpty()
            ) {
                append('"')
                for (c in field) {
                    if (c == '"') append('"')
                    append(c)
                }
                append('"')
            } else append(field)
            if (pos == source.length) break
            when (val c = source[pos++]) {
                from -> append(to)
                '\r',
                '\n' -> {
                    if (c == '\r' && source.getOrNull(pos) == '\n') pos++
                    append("\r\n")
                    if (pos == source.length) break
                }
                else -> throw IllegalArgumentException("Unexpected text after a closing quote.")
            }
        }
    }
}
