package dev.toolbox.core.processing

object ProcessingLimits {
    // Streamed media uses Long offsets. Leave headroom for byte-based progress arithmetic.
    // On devices the filesystem, private staging space and provider capacity bind first.
    const val VIDEO_BYTES = Long.MAX_VALUE / 1024
    // PDF stream lengths and several still-image codec offsets use signed 32-bit values.
    const val PDF_BYTES = 2_147_483_647L
    const val IMAGE_BYTES = 2_147_483_647L
    // Classic RIFF, ZIP, and MP4 recording size fields use unsigned 32-bit lengths.
    const val CLASSIC_CONTAINER_BYTES = 0xffff_ffffL
    const val AUDIO_BYTES = CLASSIC_CONTAINER_BYTES
    const val WORKBOOK_BYTES = 6 * 1024 * 1024
    const val PDF_SCRATCH_BYTES = 4L * 1024 * 1024 * 1024
    const val ARCHIVE_PAYLOAD_BYTES = CLASSIC_CONTAINER_BYTES
}
