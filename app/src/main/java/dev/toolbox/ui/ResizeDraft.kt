package dev.toolbox.ui

import androidx.compose.runtime.saveable.mapSaver
import dev.toolbox.core.processing.SourceAspectRatio

/** Keep the entered side as the anchor when the source, order, or activity changes. */
internal data class ResizeDraft(
    val width: String? = null,
    val height: String? = null,
    val anchor: Axis? = null,
    val locked: Boolean = true,
) {
    enum class Axis { WIDTH, HEIGHT }

    fun editWidth(text: String) = copy(width = text, anchor = Axis.WIDTH)
    fun editHeight(text: String) = copy(height = text, anchor = Axis.HEIGHT)

    fun dimensions(defaultWidth: String, defaultHeight: String, ratio: SourceAspectRatio?, step: Int = 1): Pair<String, String> {
        val w = width ?: defaultWidth
        val h = height ?: defaultHeight
        if (!locked || ratio == null) return w to h
        return when (anchor) {
            Axis.WIDTH -> w to w.toIntOrNull()?.let { ratio.heightForWidth(it, step) }?.toString().orEmpty()
            Axis.HEIGHT -> h.toIntOrNull()?.let { ratio.widthForHeight(it, step) }?.toString().orEmpty() to h
            null -> w to h
        }
    }

    fun toggle(lock: Boolean, displayed: Pair<String, String>): ResizeDraft =
        if (!lock && anchor != null) copy(width = displayed.first, height = displayed.second, locked = false)
        else copy(locked = lock)

    companion object {
        val Saver = mapSaver(
            save = { state: ResizeDraft -> mapOf("width" to state.width, "height" to state.height,
                "anchor" to state.anchor?.name, "locked" to state.locked) },
            restore = { saved -> ResizeDraft(saved["width"] as? String, saved["height"] as? String,
                (saved["anchor"] as? String)?.let(Axis::valueOf), saved["locked"] as Boolean) },
        )
    }
}
