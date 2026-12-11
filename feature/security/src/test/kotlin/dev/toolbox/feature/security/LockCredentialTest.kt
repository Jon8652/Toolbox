package dev.toolbox.feature.security

import org.junit.Assert.*
import org.junit.Test

class LockCredentialTest {
    @Test fun pinsUseSixToTwelveAsciiDigits() {
        assertTrue(validLockCredential(LockMethod.PIN, "012345"))
        assertTrue(validLockCredential(LockMethod.PIN, "123456789012"))
        for (value in listOf("12345", "1234567890123", "１２３４５６", "12345 ")) assertFalse(validLockCredential(LockMethod.PIN, value))
    }
    @Test fun patternAddsUnusedMidpointsAndPreservesEarlierVisits() {
        assertEquals("123", extendPattern("1", 3))
        assertEquals("159", extendPattern("1", 9))
        assertEquals("258", extendPattern("2", 8))
        assertEquals("213", extendPattern("21", 3))
        assertEquals("123", extendPattern("123", 1))
        assertFalse(validLockCredential(LockMethod.PATTERN, "123"))
        assertFalse(validLockCredential(LockMethod.PATTERN, "1231"))
        assertTrue(validLockCredential(LockMethod.PATTERN, "1856"))
    }
    @Test fun cooldownEscalatesFromFifthFailureWithOneHourMaximum() {
        assertEquals(0L, lockDelayMillis(4)); assertEquals(30_000L, lockDelayMillis(5))
        assertEquals(60_000L, lockDelayMillis(6)); assertEquals(3_600_000L, lockDelayMillis(18))
    }
}
