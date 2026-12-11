package dev.toolbox.feature.pdf

import dev.toolbox.core.processing.PdfOperation
import dev.toolbox.core.processing.PdfOptions
import dev.toolbox.core.processing.validatePassword
import org.junit.Assert.assertFalse
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

class PdfSecurityOptionsTest {
    @Test fun validatesCredentialLengthBeforeStartingWork() {
        for (invalid in listOf(null, "", "short", " ".repeat(10), "1234\n5678", "x".repeat(128))) {
            assertThrows(IllegalArgumentException::class.java) { PdfOperation.PROTECT.validatePassword(invalid) }
        }
        PdfOperation.PROTECT.validatePassword("a passphrase!")
        PdfOperation.PROPERTIES.validatePassword(null)
        PdfOperation.UNLOCK.validatePassword("a")
        assertThrows(IllegalArgumentException::class.java) { PdfOperation.UNLOCK.validatePassword("") }
    }
    @Test fun validatesVisibleGeometryAndSelectsSecondaryInputsByMode() {
        assertTrue(PdfOptions(PdfOperation.COMPARE).requiresAdditionalInput)
        assertTrue(PdfOptions(PdfOperation.SIGN, mode = "image").requiresAdditionalInput)
        assertFalse(PdfOptions(PdfOperation.SIGN, mode = "draw").requiresAdditionalInput)
        assertThrows(IllegalArgumentException::class.java) {
            PdfOptions(PdfOperation.REDACT, region = listOf(0f, 0.3f, 1.1f, 0.4f)).validate()
        }
        assertThrows(IllegalArgumentException::class.java) {
            PdfOptions(PdfOperation.WATERMARK, value = "Draft", region = listOf(0f, Float.NaN, 1f, 1f)).validate()
        }
    }
}
