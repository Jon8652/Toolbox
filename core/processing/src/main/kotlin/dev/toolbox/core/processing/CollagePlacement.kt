package dev.toolbox.core.processing

/** Fraction of the available crop on each axis after EXIF orientation and clockwise quarter turns. */
data class CollagePlacement(val x: Float = .5f, val y: Float = .5f, val zoom: Float = 1f, val quarterTurns: Int = 0) {
    init {
        require(x in 0f..1f && y in 0f..1f && zoom in 1f..4f && quarterTurns in 0..3) { "Invalid collage framing." }
    }

    val swapsAxes get() = quarterTurns % 2 != 0

    fun rotated(clockwise: Boolean): CollagePlacement = if (clockwise) {
        copy(x = 1f - y, y = x, quarterTurns = (quarterTurns + 1) % 4)
    } else {
        copy(x = y, y = 1f - x, quarterTurns = (quarterTurns + 3) % 4)
    }

    fun frame(sourceWidth: Int, sourceHeight: Int, tileWidth: Float, tileHeight: Float): CollageFrame {
        require(sourceWidth > 0 && sourceHeight > 0 && tileWidth > 0 && tileHeight > 0)
        val orientedWidth = if (swapsAxes) sourceHeight else sourceWidth
        val orientedHeight = if (swapsAxes) sourceWidth else sourceHeight
        val scale = maxOf(tileWidth / orientedWidth, tileHeight / orientedHeight) * zoom
        val width = maxOf(tileWidth, orientedWidth * scale)
        val height = maxOf(tileHeight, orientedHeight * scale)
        val overflowX = width - tileWidth
        val overflowY = height - tileHeight
        return CollageFrame(-overflowX * x, -overflowY * y, width, height, overflowX, overflowY)
    }
}

data class CollageFrame(
    val left: Float, val top: Float, val width: Float, val height: Float,
    val overflowX: Float, val overflowY: Float,
) {
    fun drag(placement: CollagePlacement, dx: Float, dy: Float) = placement.copy(
        x = if (overflowX >= .01f) (placement.x - dx / overflowX).coerceIn(0f, 1f) else placement.x,
        y = if (overflowY >= .01f) (placement.y - dy / overflowY).coerceIn(0f, 1f) else placement.y,
    )
}
