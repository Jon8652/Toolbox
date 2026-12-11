package dev.toolbox.feature.pdf

import dev.toolbox.core.processing.PdfOperation
import dev.toolbox.core.processing.PdfOptions
import dev.toolbox.core.processing.PdfRunEdit
import org.junit.Assert.assertThrows
import org.junit.Test

class PdfTextEditOptionsTest {
    @Test fun directEditsRequireUniqueValidTargetsAndAllowDeletion() {
        val target = PdfRunEdit(1, 2, 0, "old", "")
        val options = PdfOptions(PdfOperation.EDIT_TEXT, runEdits = listOf(target))
        options.validate()
        options.copy(runEdits = listOf(target, target.copy(page = 2))).validate()
        for (invalid in listOf(options.copy(runEdits = listOf(target, target.copy(replacement = "other"))),
            options.copy(findText = "ambiguous"), options.copy(runEdits = listOf(target.copy(page = 0))),
            options.copy(runEdits = listOf(target.copy(replacement = "\n"))))) {
            assertThrows(IllegalArgumentException::class.java) { invalid.validate() }
        }
    }

    @Test fun validatesFindReplacementAndPageSelections() {
        val edit = PdfOptions(PdfOperation.EDIT_TEXT, pages = "1,3-4", findText = "June", replacementText = "")
        edit.validate()
        edit.copy(replacementText = "July").validate()
        for (invalid in listOf(edit.copy(findText = " "), edit.copy(findText = "a\nb"),
            edit.copy(replacementText = "x".repeat(513)), edit.copy(replacementText = "June"), edit.copy(pages = "1,1"))) {
            assertThrows(IllegalArgumentException::class.java) { invalid.validate() }
        }
    }
}
