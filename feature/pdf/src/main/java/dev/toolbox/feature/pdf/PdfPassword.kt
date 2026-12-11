package dev.toolbox.feature.pdf

import com.tom_roush.pdfbox.io.MemoryUsageSetting
import com.tom_roush.pdfbox.pdmodel.PDDocument
import com.tom_roush.pdfbox.pdmodel.encryption.AccessPermission
import com.tom_roush.pdfbox.pdmodel.encryption.InvalidPasswordException
import com.tom_roush.pdfbox.pdmodel.encryption.StandardProtectionPolicy
import dev.toolbox.core.processing.PdfOperation
import java.io.File
import java.io.IOException
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive

internal suspend fun processPdfPassword(
    operation: PdfOperation, input: File, output: File, password: String,
    scratch: MemoryUsageSetting, progress: suspend (Int) -> Unit,
) {
    val unlocking = operation == PdfOperation.UNLOCK
    val source = try {
        PDDocument.load(input, if (unlocking) password else "", scratch)
    } catch (ex: InvalidPasswordException) {
        throw IOException(if (unlocking) "The owner password was not accepted." else "Choose an unencrypted PDF.", ex)
    }
    source.use { pdf ->
        validatePdfPageTree(pdf)
        checkMarkupFormTree(pdf)
        require(pdf.documentCatalog.cosObject.getDictionaryObject("Perms") == null && pdf.signatureDictionaries.isEmpty()) {
            "Changing protection would invalidate a document signature."
        }
        progress(25)
        if (unlocking) {
            require(pdf.isEncrypted) { "This PDF is already unencrypted." }
            // PDFBox marks every user-authenticated permission object read-only, including one
            // with all individual permissions enabled. Only owner authentication grants a mutable object.
            val access = pdf.currentAccessPermission
            require(access.isOwnerPermission && !access.isReadOnly) { "Removing protection requires the owner password." }
            pdf.isAllSecurityToBeRemoved = true
        } else {
            require(!pdf.isEncrypted) { "Choose an unencrypted PDF." }
            pdf.protect(StandardProtectionPolicy(password, password, AccessPermission()).apply {
                encryptionKeyLength = 256
                isPreferAES = true
            })
        }
        progress(50)
        currentCoroutineContext().ensureActive()
        pdf.saveWithCancellation(output)
    }
}
