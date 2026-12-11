package dev.toolbox.core.processing

/** Fraction of the available crop on each axis, in display-oriented image coordinates. */
data class CollagePlacement(val x: Float = .5f, val y: Float = .5f, val zoom: Float = 1f) {
    init {
        require(x in 0f..1f && y in 0f..1f && zoom in 1f..4f) { "Invalid collage framing." }
    }

    fun frame(sourceWidth: Int, sourceHeight: Int, tileWidth: Float, tileHeight: Float): CollageFrame {
        require(sourceWidth > 0 && sourceHeight > 0 && tileWidth > 0 && tileHeight > 0)
        val scale = maxOf(tileWidth / sourceWidth, tileHeight / sourceHeight) * zoom
        val width = maxOf(tileWidth, sourceWidth * scale)
        val height = maxOf(tileHeight, sourceHeight * scale)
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
