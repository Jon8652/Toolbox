package dev.toolbox.feature.security

enum class LockMethod { PIN, PATTERN }

fun validLockCredential(method: LockMethod, value: String): Boolean = when (method) {
    LockMethod.PIN -> value.length in 6..12 && value.all { it in '0'..'9' }
    LockMethod.PATTERN -> value.length in 4..9 && value.all { it in '1'..'9' } && value.toSet().size == value.length
}

/** Row-major nodes 1–9. A straight line across an unused midpoint includes that node. */
fun extendPattern(current: String, node: Int): String {
    require(node in 1..9)
    val digit = node.digitToChar()
    if (digit in current) return current
    val previous = current.lastOrNull()?.digitToInt() ?: return digit.toString()
    val x = (previous - 1) % 3 + (node - 1) % 3
    val y = (previous - 1) / 3 + (node - 1) / 3
    val middle = if (x % 2 == 0 && y % 2 == 0) (1 + x / 2 + 3 * (y / 2)).digitToChar() else null
    return if (middle != null && middle !in current) current + middle + digit else current + digit
}

fun lockDelayMillis(failures: Int): Long =
    if (failures < 5) 0L else minOf(3_600_000L, 30_000L shl (failures - 5).coerceAtMost(7))
