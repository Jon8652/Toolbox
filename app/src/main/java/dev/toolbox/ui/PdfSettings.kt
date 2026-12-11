package dev.toolbox.ui

import android.net.Uri
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Checkbox
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.selection.toggleable
import androidx.compose.ui.Alignment
import androidx.compose.ui.semantics.Role
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.saveable.listSaver
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import dev.toolbox.core.processing.PdfOperation
import dev.toolbox.core.processing.PdfOptions
import dev.toolbox.core.processing.PdfRunEdit

internal data class PdfDraft(
    val pages: String = "",
    val degrees: Int = 90,
    val position: String = "0",
    val chunk: String = "1",
    val dpi: Int = 72,
    val margins: List<String> = List(4) { "18" },
    val value: String = "",
    val mode: String = "",
    val region: List<String> = listOf("0.15", "0.15", "0.85", "0.30"),
    val points: String = "",
    val allPages: Boolean = false,
    val confirmed: Boolean = false,
    val clearOutline: Boolean = false,
    val findText: String = "",
    val replacementText: String = "",
    val directEdits: List<PdfRunEdit> = emptyList(),
) {
    fun options(operation: PdfOperation): PdfOptions {
        if (operation == PdfOperation.REDACT) {
            require(allPages || pages.isNotBlank()) { "Choose the pages to redact or select All pages." }
            require(confirmed) { "Confirm the redaction region and rasterized output before saving." }
        }
        if (operation == PdfOperation.BOOKMARKS) require(value.isNotBlank() || clearOutline) { "Enter bookmarks or select Remove all bookmarks." }
        val rect = if (operation in regionTools) parsedRegion(region) else listOf(0f, 0f, 1f, 1f)
        val documentPages = if (operation == PdfOperation.REDACT && allPages) "" else pages
        val options = when (operation) {
            PdfOperation.CROP -> PdfOptions(operation, pages, margins = margins.map { value ->
                value.trim().replace(',', '.').toFloatOrNull() ?: throw IllegalArgumentException("Enter a number for each crop margin.")
            })
            PdfOperation.INSERT_BLANK -> PdfOptions(operation, position = position.trim().toIntOrNull()
                ?: throw IllegalArgumentException("Enter a whole page number, or 0 to append."))
            PdfOperation.SPLIT_COUNT -> PdfOptions(operation, chunkSize = chunk.trim().toIntOrNull()
                ?: throw IllegalArgumentException("Enter the number of pages per part."))
            PdfOperation.RENDER -> PdfOptions(operation, pages, dpi = dpi)
            PdfOperation.ROTATE -> PdfOptions(operation, pages, degrees = degrees)
            PdfOperation.EDIT_TEXT -> if (mode == "find") PdfOptions(operation, pages, findText = findText, replacementText = replacementText) else {
                require(directEdits.isNotEmpty()) { "Tap text in the page editor to make a change." }
                PdfOptions(operation, runEdits = directEdits)
            }
            else -> PdfOptions(operation, documentPages, value = if (clearOutline) "" else value, mode = mode, region = rect, points = if (mode == "draw") points else "")
        }
        options.validate()
        return options
    }

    companion object {
        val regionTools = setOf(PdfOperation.REDACT, PdfOperation.SIGN, PdfOperation.ANNOTATE, PdfOperation.WATERMARK)
        fun initial(operation: PdfOperation?) = when (operation) {
            PdfOperation.SPLIT_SIZE -> PdfDraft(value = "1024")
            PdfOperation.SIGN -> PdfDraft(mode = "draw", pages = "1", region = listOf("0.55", "0.78", "0.90", "0.90"))
            PdfOperation.ANNOTATE -> PdfDraft(mode = "highlight", pages = "1")
            PdfOperation.HEADER_FOOTER -> PdfDraft(mode = "footer", value = "Page {page} of {pages}")
            else -> PdfDraft()
        }

        // Signature strokes and form values are deliberately omitted from saved instance state.
        fun saver(operation: PdfOperation?) = listSaver<PdfDraft, String>(
            save = {
                listOf(it.pages, it.degrees.toString(), it.position, it.chunk, it.dpi.toString()) + it.margins +
                    listOf(if (operation == PdfOperation.FILL_FORM) "" else it.value, it.mode) + it.region +
                    listOf(it.allPages.toString(), it.clearOutline.toString())
            },
            restore = {
                // Earlier builds saved the first nine strings for page tools.
                val base = initial(operation).copy(pages = it[0], degrees = it[1].toInt(), position = it[2],
                    chunk = it[3], dpi = it[4].toInt(), margins = it.subList(5, 9))
                if (it.size == 9) base else base.copy(value = it[9], mode = it[10], region = it.subList(11, 15),
                    allPages = it[15].toBoolean(), clearOutline = it[16].toBoolean())
            },
        )
    }
}

@Composable
internal fun PdfSettings(
    operation: PdfOperation,
    draft: PdfDraft,
    update: (PdfDraft) -> Unit,
    error: String?,
    enabled: Boolean,
    source: Uri?,
) {
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        val pagesHelp = when (operation) {
            PdfOperation.EXTRACT -> "List pages in output order, for example 4,1-3."
            PdfOperation.REORDER -> "Include every page exactly once in its new order, for example 3,1-2."
            PdfOperation.DELETE -> "List pages to remove, for example 1,3-5. Keep at least one page."
            PdfOperation.SPLIT_RANGES -> "Separate output PDFs with a semicolon, for example 1-3;4,6. Each page may appear once."
            PdfOperation.REDACT -> if (draft.allPages) null else "List the pages to redact, for example 1,3-5."
            PdfOperation.ROTATE, PdfOperation.CROP, PdfOperation.RENDER, PdfOperation.SIGN, PdfOperation.ANNOTATE,
            PdfOperation.HEADER_FOOTER, PdfOperation.WATERMARK -> "Leave blank for all pages, or enter a selection such as 1,3-5."
            PdfOperation.EDIT_TEXT -> if (draft.mode == "find") "Leave blank for all pages, or enter a selection such as 1,3-5." else null
            else -> null
        }
        if (operation == PdfOperation.REDACT) {
            CheckOption("All pages", draft.allPages, enabled) { update(draft.copy(allPages = it, confirmed = false)) }
        }
        if (pagesHelp != null) {
            OutlinedTextField(
                value = draft.pages,
                // Keep one extra character so an oversized paste remains invalid and gets a visible error.
                onValueChange = { update(draft.copy(pages = it.take(16_385), confirmed = false)) },
                label = { Text(if (operation == PdfOperation.SPLIT_RANGES) "Page groups" else "Pages") },
                supportingText = { Text(pagesHelp) },
                modifier = Modifier.fillMaxWidth(), singleLine = true, enabled = enabled,
            )
        }
        when (operation) {
            PdfOperation.ROTATE -> {
                SectionTitle("Clockwise rotation")
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    listOf(90, 180, 270).forEach { degrees ->
                        FilterChip(draft.degrees == degrees, { update(draft.copy(degrees = degrees)) }, label = { Text("$degrees°") }, enabled = enabled)
                    }
                }
            }
            PdfOperation.CROP -> {
                SectionTitle("Crop margins")
                Supporting("Enter points from the unrotated crop box. There are 72 points in an inch.")
                val labels = listOf("Left", "Bottom", "Right", "Top")
                for (pair in listOf(listOf(0, 2), listOf(3, 1))) {
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        pair.forEach { index ->
                            NumberField(labels[index], draft.margins[index], enabled, Modifier.weight(1f), KeyboardType.Decimal) { text ->
                                val margins = draft.margins.toMutableList()
                                margins[index] = text
                                update(draft.copy(margins = margins))
                            }
                        }
                    }
                }
            }
            PdfOperation.INSERT_BLANK -> {
                NumberField("Insert before page", draft.position, enabled) { update(draft.copy(position = it)) }
                Supporting("Enter an existing page number. Use 0 to append the blank page.")
            }
            PdfOperation.SPLIT_COUNT -> {
                NumberField("Pages per part", draft.chunk, enabled) { update(draft.copy(chunk = it)) }
                Supporting("The final PDF contains the remaining pages.")
            }
            PdfOperation.RENDER -> {
                SectionTitle("Image resolution")
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    listOf(72, 144).forEach { dpi ->
                        FilterChip(draft.dpi == dpi, { update(draft.copy(dpi = dpi)) }, label = { Text("$dpi dpi") }, enabled = enabled)
                    }
                }
            }
            PdfOperation.EDIT_TEXT -> {
                ChoiceChips("Editing mode", if (draft.mode == "find") "find" else "tap",
                    listOf("tap" to "Tap text", "find" to "Find and replace"), enabled) { update(draft.copy(mode = it)) }
                if (draft.mode == "find") AdvancedPdfSettings(operation, draft, update, enabled)
                else DirectPdfTextEditor(source, draft.directEdits, enabled) { update(draft.copy(directEdits = it)) }
            }
            else -> AdvancedPdfSettings(operation, draft, update, enabled)
        }
        if (operation in PdfDraft.regionTools) {
            RegionFields(draft.region, enabled) { update(draft.copy(region = it, confirmed = false)) }
            if (source != null) {
                val first = if (operation == PdfOperation.REDACT && draft.allPages) 1 else
                    draft.pages.trim().substringBefore(',').substringBefore('-').trim().toIntOrNull() ?: 1
                PdfRegionPreview(source, first, draft.region, enabled) { update(draft.copy(region = it, confirmed = false)) }
            }
        }
        if (operation == PdfOperation.REDACT) {
            Supporting("The output rebuilds every page from pixels. Text selection, forms, annotations and document metadata are lost.")
            CheckOption("I checked the pages and rectangle to redact.", draft.confirmed, enabled && source != null) { update(draft.copy(confirmed = it)) }
        }
        if (error != null) {
            Text(
                error, modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite },
                color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodyMedium,
            )
        }
    }
}

@Composable
internal fun NumberField(
    label: String,
    value: String,
    enabled: Boolean,
    modifier: Modifier = Modifier,
    keyboardType: KeyboardType = KeyboardType.Number,
    change: (String) -> Unit,
) {
    OutlinedTextField(
        value = value, onValueChange = { if (it.length <= 32) change(it) }, label = { Text(label) },
        singleLine = true, enabled = enabled, modifier = modifier.fillMaxWidth(),
        keyboardOptions = KeyboardOptions(keyboardType = keyboardType),
    )
}

@Composable
internal fun CheckOption(label: String, checked: Boolean, enabled: Boolean, change: (Boolean) -> Unit) {
    Row(
        Modifier.fillMaxWidth().heightIn(min = 48.dp).toggleable(checked, enabled = enabled, role = Role.Checkbox, onValueChange = change),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Checkbox(checked = checked, onCheckedChange = null, enabled = enabled)
        Text(label)
    }
}

@Composable
internal fun ChoiceChips(label: String, value: String, choices: List<Pair<String, String>>, enabled: Boolean, change: (String) -> Unit) {
    SectionTitle(label)
    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        choices.forEach { (id, title) ->
            FilterChip(value == id, { change(id) }, label = { Text(title) }, enabled = enabled)
        }
    }
}
