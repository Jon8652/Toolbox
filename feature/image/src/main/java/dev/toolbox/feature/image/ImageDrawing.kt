package dev.toolbox.feature.image

import android.graphics.Bitmap
import android.graphics.BitmapShader
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.ColorMatrix
import android.graphics.ColorMatrixColorFilter
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.Path
import android.graphics.PorterDuff
import android.graphics.PorterDuffXfermode
import android.graphics.Rect
import android.graphics.RectF
import android.graphics.Shader
import android.graphics.Typeface
import dev.toolbox.core.processing.ImageOperation
import dev.toolbox.core.processing.ImageOptions
import dev.toolbox.core.processing.validateRegion
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlin.math.abs
import kotlin.math.hypot
import kotlin.math.roundToInt

internal data class ImagePoint(val x: Float, val y: Float)

internal fun editPoints(spec: String, minPoints: Int, maxPoints: Int): List<ImagePoint> {
    require(spec.isNotBlank() && spec.length <= 65_536) { "Enter normalized x,y points within the image." }
    val points = ArrayList<ImagePoint>()
    for (token in spec.trim().splitToSequence(Regex("\\s+"))) {
        require(points.size < maxPoints) { "Too many points for this tool." }
        val xy = token.split(',')
        require(xy.size == 2) { "Enter each point as x,y." }
        fun coordinate(i: Int): Float {
            val value = xy[i].toFloatOrNull()
            require(value != null && value.isFinite() && value in 0f..1f) { "Point coordinates must be between 0 and 1." }
            return value
        }
        points.add(ImagePoint(coordinate(0), coordinate(1)))
    }
    require(points.size >= minPoints) { "Choose at least $minPoints points." }
    return points
}

internal data class PerspectiveGeometry(val size: Pair<Int, Int>, val transform: Matrix)

/** Shared by the settings UI and processor, including the order of points on the displayed image. */
fun validateImagePoints(operation: ImageOperation, spec: String) {
    when (operation) {
        ImageOperation.MASK -> lassoPoints(spec)
        ImageOperation.DRAW -> drawingStrokes(spec)
        ImageOperation.COLOR_PICKER -> editPoints(spec, 1, 1)
        ImageOperation.PERSPECTIVE, ImageOperation.SCAN -> perspectivePoints(spec)
        else -> Unit
    }
}

private fun perspectivePoints(spec: String): List<ImagePoint> {
    val points = editPoints(spec, 4, 4)
    require(points.indices.all { cross(points[it], points[(it + 1) % 4], points[(it + 2) % 4]) > 1e-9 }) {
        "Select four distinct corners in order: top left, top right, bottom right, bottom left."
    }
    return points
}

private fun drawingStrokes(spec: String): List<List<ImagePoint>> {
    require(spec.length <= 65_536) { "The drawing is too large." }
    var remaining = 2048
    return spec.splitToSequence(';').map { stroke ->
        editPoints(stroke, 2, remaining).also { remaining -= it.size }
    }.toList()
}

private fun lassoPoints(spec: String, checkActive: () -> Unit = {}): List<ImagePoint> {
    val raw = editPoints(spec, 3, 513)
    val points = if (raw.first() == raw.last()) raw.dropLast(1) else raw
    require(points.size in 3..512) { "Choose 3–512 lasso vertices." }
    validateLasso(points, checkActive)
    return points
}

internal fun perspectiveGeometry(spec: String, image: Bitmap): PerspectiveGeometry {
    val points = perspectivePoints(spec)
    val source = points.flatMap { listOf(it.x * image.width, it.y * image.height) }.toFloatArray()
    fun distance(a: Int, b: Int): Float = hypot(source[2 * a] - source[2 * b], source[2 * a + 1] - source[2 * b + 1])
    val width = maxOf(distance(0, 1), distance(3, 2)).roundToInt()
    val height = maxOf(distance(0, 3), distance(1, 2)).roundToInt()
    require(width >= 1 && height >= 1) { "The selected document is too small." }
    val target = floatArrayOf(0f, 0f, width.toFloat(), 0f, width.toFloat(), height.toFloat(), 0f, height.toFloat())
    val transform = Matrix()
    require(transform.setPolyToPoly(source, 0, target, 0, 4)) { "The selected corners do not define a projective transform." }
    return PerspectiveGeometry(width to height, transform)
}

internal suspend fun drawImageEdit(options: ImageOptions, source: Bitmap, out: Bitmap, projection: PerspectiveGeometry?) {
    val canvas = Canvas(out)
    val w = source.width
    val h = source.height
    val frame = Rect(0, 0, w, h)
    when (options.operation) {
        ImageOperation.PERSPECTIVE, ImageOperation.SCAN -> {
            val paint = Paint(Paint.FILTER_BITMAP_FLAG)
            if (options.operation == ImageOperation.SCAN) {
                out.eraseColor(Color.WHITE)
                paint.colorFilter = ColorMatrixColorFilter(ColorMatrix().apply { setSaturation(0f) })
            }
            canvas.drawBitmap(source, requireNotNull(projection).transform, paint)
        }
        ImageOperation.MASK -> {
            val job = currentCoroutineContext()
            val points = lassoPoints(options.points) { job.ensureActive() }
            val outline = imagePath(points, w, h).apply { close() }
            val paint = Paint(Paint.ANTI_ALIAS_FLAG)
            when (options.mode) {
                "keep" -> paint.shader = BitmapShader(source, Shader.TileMode.CLAMP, Shader.TileMode.CLAMP)
                "remove" -> {
                    canvas.drawBitmap(source, null, frame, null)
                    paint.xfermode = PorterDuffXfermode(PorterDuff.Mode.CLEAR)
                }
                else -> throw IllegalArgumentException("Choose whether to keep or remove the lasso selection.")
            }
            canvas.drawPath(outline, paint)
        }
        ImageOperation.DRAW -> {
            require(options.amount.isFinite() && options.amount in 1f..128f) { "Choose a brush width of 1–128 pixels." }
            canvas.drawBitmap(source, null, frame, null)
            val brush = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                style = Paint.Style.STROKE
                strokeWidth = options.amount
                strokeJoin = Paint.Join.ROUND
                strokeCap = Paint.Cap.ROUND
                color = editColor(options.color)
            }
            for (points in drawingStrokes(options.points)) {
                currentCoroutineContext().ensureActive()
                canvas.drawPath(imagePath(points, w, h), brush)
            }
        }
        ImageOperation.TEXT_OVERLAY, ImageOperation.WATERMARK -> {
            validateRegion(options.region)
            val region = options.region
            val box = RectF(region[0] * w, region[1] * h, region[2] * w, region[3] * h)
            val opacity = if (options.operation == ImageOperation.WATERMARK) options.amount else 1f
            canvas.drawBitmap(source, null, frame, null)
            drawImageCaption(canvas, box, options.value, editColor(options.color), opacity)
        }
        else -> error("Unknown drawing operation.")
    }
}

/** Draw the fitted caption in the supplied canvas coordinates for both the exported bitmap and its preview. */
fun drawImageCaption(canvas: Canvas, box: RectF, text: String, color: Int, opacity: Float) {
    require(box.left.isFinite() && box.top.isFinite() && box.right.isFinite() && box.bottom.isFinite() && !box.isEmpty) {
        "Choose a positive caption rectangle."
    }
    require(text.isNotBlank() && text.length <= 256 && text.none(Char::isISOControl)) { "Enter one printable line of up to 256 characters." }
    require(opacity.isFinite() && opacity in 0f..1f) { "Choose an opacity from 0 to 1." }
    val paint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.SUBPIXEL_TEXT_FLAG).apply {
        this.color = color
        alpha = (255f * opacity).roundToInt()
        textSize = 100f
        typeface = Typeface.create(Typeface.SANS_SERIF, Typeface.NORMAL)
        textAlign = Paint.Align.CENTER
    }
    val measured = paint.measureText(text)
    require(measured > 0f) { "Choose text with visible characters." }
    paint.textSize *= minOf(box.width() * .96f / measured, box.height() * .96f / (paint.descent() - paint.ascent()))
    val saved = canvas.save()
    try {
        canvas.clipRect(box)
        canvas.drawText(text, box.centerX(), box.centerY() - (paint.descent() + paint.ascent()) / 2f, paint)
    } finally {
        canvas.restoreToCount(saved)
    }
}

private fun imagePath(points: List<ImagePoint>, width: Int, height: Int) = Path().apply {
    val first = points.first()
    moveTo(first.x * width, first.y * height)
    for (i in 1 until points.size) lineTo(points[i].x * width, points[i].y * height)
}

private fun cross(a: ImagePoint, b: ImagePoint, c: ImagePoint): Double =
    (b.x.toDouble() - a.x) * (c.y.toDouble() - a.y) - (b.y.toDouble() - a.y) * (c.x.toDouble() - a.x)

internal fun validateLasso(points: List<ImagePoint>, checkActive: () -> Unit = {}) {
    val count = points.size
    var twiceArea = 0.0
    for (i in points.indices) {
        checkActive()
        val a = points[i]
        val b = points[(i + 1) % count]
        require(a != b) { "A lasso contains repeated adjacent vertices." }
        twiceArea += a.x.toDouble() * b.y - a.y.toDouble() * b.x
        for (j in i + 2 until count) {
            if (i == 0 && j == count - 1) continue
            val c = points[j]
            val d = points[(j + 1) % count]
            if (minOf(a.x, b.x) > maxOf(c.x, d.x) || minOf(c.x, d.x) > maxOf(a.x, b.x) ||
                minOf(a.y, b.y) > maxOf(c.y, d.y) || minOf(c.y, d.y) > maxOf(a.y, b.y)) continue
            require(cross(a, b, c) * cross(a, b, d) > 0 || cross(c, d, a) * cross(c, d, b) > 0) {
                "Choose a lasso whose edges do not cross or touch."
            }
        }
    }
    require(abs(twiceArea) > 1e-9) { "The lasso must enclose an area." }
}
