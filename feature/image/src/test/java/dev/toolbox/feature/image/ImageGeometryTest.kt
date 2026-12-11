package dev.toolbox.feature.image

import dev.toolbox.core.processing.ImageOperation
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Test

class ImageGeometryTest {
    @Test fun parserPreservesEdgePointsAndRejectsInvalidOrExcessiveInput() {
        assertEquals(listOf(ImagePoint(0f, .25f), ImagePoint(1f, 1f)), editPoints("0,0.25\n 1,1", 2, 2))
        for (spec in listOf("", "0,0 1,1 1,1", "0,0 1.1,0", "NaN,0 1,1", "0,0 1", "0,0;1,1", "0,0")) {
            assertThrows(IllegalArgumentException::class.java) { editPoints(spec, 2, 2) }
        }
    }

    @Test fun lassoAcceptsConcavePolygonsInEitherDirection() {
        val shape = editPoints("0,0 1,0 1,0.3 0.3,0.3 0.3,1 0,1", 3, 512)
        validateLasso(shape)
        validateLasso(shape.reversed())
    }

    @Test fun lassoRejectsCrossingsRepeatedVerticesEdgeContactAndZeroArea() {
        for (spec in listOf("0,0 1,1 1,0 0,1", "0,0 1,0 1,0 0,1", "0,0 1,0 1,1 0.5,0 0,1", "0,0 0.5,0 1,0")) {
            assertThrows(IllegalArgumentException::class.java) { validateImagePoints(ImageOperation.MASK, spec) }
        }
    }

    @Test fun settingsAndEngineShareCornerOrderAndStrokeCountChecks() {
        validateImagePoints(ImageOperation.SCAN, "0,0 .9,.1 1,1 .1,.8")
        validateImagePoints(ImageOperation.DRAW, "0,0 1,.25;0,.5 1,.75")
        for ((mode, spec) in listOf(ImageOperation.SCAN to "0,0 1,1 1,0 0,1", ImageOperation.PERSPECTIVE to "0,0 1,0",
            ImageOperation.COLOR_PICKER to "0,0 1,1", ImageOperation.DRAW to "0,0 1,.25;0,.5")) {
            assertThrows(IllegalArgumentException::class.java) { validateImagePoints(mode, spec) }
        }
    }
}
