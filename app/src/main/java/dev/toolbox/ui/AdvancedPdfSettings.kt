package dev.toolbox.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.saveable.LocalSaveableStateRegistry
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import dev.toolbox.core.processing.PdfOperation

@Composable
internal fun AdvancedPdfSettings(operation: PdfOperation, draft: PdfDraft, update: (PdfDraft) -> Unit, enabled: Boolean) {
    fun value(text: String) { update(draft.copy(value = text)) }
    fun mode(id: String) { update(draft.copy(mode = id)) }
    when (operation) {
        PdfOperation.EDIT_TEXT -> CompositionLocalProvider(LocalSaveableStateRegistry provides null) {
            ValueField("Find text", draft.findText, "", "Matches case and replaces every occurrence inside a supported text run on the selected pages.", enabled, false) {
                update(draft.copy(findText = it.take(513)))
            }
            ValueField("Replacement text", draft.replacementText, "", "Leave empty to delete the match. The original font and text size are retained. Allow room for longer text.", enabled, false) {
                update(draft.copy(replacementText = it.take(513)))
            }
        }
        PdfOperation.SPLIT_SIZE -> {
            NumberField("Maximum KiB per PDF", draft.value, enabled, change = ::value)
            Supporting("1,024 KiB = 1 MiB. A single page must fit within the target.")
        }
        PdfOperation.METADATA -> ValueField("Metadata assignments", draft.value, "Title=Annual report\nAuthor=Team", "Use one assignment per line. Supported keys are Title, Author, Subject and Keywords. Leave a value empty to clear that field.", enabled, true, ::value)
        PdfOperation.BOOKMARKS -> {
            CheckOption("Remove all bookmarks", draft.clearOutline, enabled) { update(draft.copy(clearOutline = it)) }
            if (!draft.clearOutline) ValueField("Bookmarks", draft.value, "1 | Introduction\n4 | Results", "Enter a page number and title per line. This list replaces the existing outline.", enabled, true, ::value)
        }
        PdfOperation.SIGN -> {
            ChoiceChips("Signature source", draft.mode, listOf("draw" to "Draw", "image" to "Import image"), enabled, ::mode)
            if (draft.mode == "draw") SignaturePad(draft.points, enabled) { update(draft.copy(points = it)) }
            Supporting("The signature is a visible mark. Certificate signing is a separate process.")
        }
        PdfOperation.ANNOTATE -> {
            ChoiceChips("Annotation type", draft.mode, listOf(
                "highlight" to "Highlight", "underline" to "Underline", "strike" to "Strike-through",
                "comment" to "Comment", "rectangle" to "Rectangle", "ellipse" to "Ellipse", "text" to "Text box",
            ), enabled, ::mode)
            if (draft.mode == "comment" || draft.mode == "text") {
                val comment = draft.mode == "comment"
                ValueField(if (comment) "Comment text" else "Text box contents", draft.value, "", if (comment) "Up to 2,048 characters." else "One line, up to 256 characters.", enabled, comment, ::value)
            }
        }
        PdfOperation.WATERMARK -> ValueField("Watermark text", draft.value, "Draft", "One line, up to 256 characters.", enabled, false, ::value)
        PdfOperation.HEADER_FOOTER -> {
            ChoiceChips("Text position", draft.mode, listOf("header" to "Header", "footer" to "Footer"), enabled, ::mode)
            ValueField("Page text", draft.value, "Page {page} of {pages}", "Use {page} for the page number and {pages} for the total.", enabled, false, ::value)
        }
        PdfOperation.FILL_FORM -> CompositionLocalProvider(LocalSaveableStateRegistry provides null) {
            ValueField("Field assignments", draft.value, "name=Alex", "Enter one field.name=value per line. Use true or false for checkboxes. Inspect PDF properties lists field names and types. Re-enter the values if the activity restarts.", enabled, true, ::value)
        }
        else -> Unit
    }
}

@Composable
private fun ValueField(
    label: String, value: String, placeholder: String, hint: String, enabled: Boolean,
    multiline: Boolean, change: (String) -> Unit,
) {
    OutlinedTextField(
        value, { change(it.take(16_385)) }, modifier = Modifier.fillMaxWidth(), enabled = enabled,
        label = { Text(label) }, placeholder = { Text(placeholder) }, supportingText = { Text(hint) },
        minLines = if (multiline) 3 else 1, maxLines = if (multiline) 8 else 1, singleLine = !multiline,
    )
}

@Composable
internal fun PasswordFields(
    operation: PdfOperation, password: String, confirmation: String, enabled: Boolean,
    change: (String) -> Unit, confirm: (String) -> Unit,
) {
    CompositionLocalProvider(LocalSaveableStateRegistry provides null) {
        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            val label = when (operation) {
                PdfOperation.PROTECT -> "New PDF password"
                PdfOperation.UNLOCK -> "Owner password"
                else -> "PDF password (optional)"
            }
            SecretField(label, password, enabled, change)
            if (operation == PdfOperation.PROTECT) SecretField("Confirm new password", confirmation, enabled, confirm)
            Supporting(when (operation) {
                PdfOperation.PROTECT -> "Use 8–127 printable ASCII characters. Keep the password to open the PDF or remove its protection."
                PdfOperation.UNLOCK -> "Enter the document owner password to authorize removal of encryption."
                else -> "For encrypted PDFs, enter the open or owner password to inspect the document."
            })
        }
    }
}

@Composable
private fun SecretField(label: String, value: String, enabled: Boolean, change: (String) -> Unit) {
    OutlinedTextField(
        value, change, modifier = Modifier.fillMaxWidth(), enabled = enabled, label = { Text(label) }, singleLine = true,
        visualTransformation = PasswordVisualTransformation(), keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password),
    )
}
