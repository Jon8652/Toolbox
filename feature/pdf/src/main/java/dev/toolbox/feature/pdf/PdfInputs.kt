package dev.toolbox.feature.pdf

import dev.toolbox.core.processing.ProcessingLimits
import java.io.File

internal fun validatePdfInputs(inputs: List<File>, output: File, merge: Boolean = true) {
    if (merge) require(inputs.size in 2..32) { "Choose between 2 and 32 PDFs." }
    else require(inputs.size == 1) { "Choose one PDF." }
    val destination = output.canonicalFile
    var remainingBytes = ProcessingLimits.PDF_BYTES
    for (input in inputs) {
        require(input.canonicalFile != destination) { "Choose a separate output document." }
        val bytes = input.length()
        require(input.isFile && bytes > 0) { "A selected PDF is empty or unavailable." }
        require(bytes <= remainingBytes) { "Selected PDFs must total less than 2 GiB." }
        remainingBytes -= bytes
    }
    require(!output.exists() || (output.isFile && output.length() == 0L)) {
        "The staged output must be empty."
    }
}
