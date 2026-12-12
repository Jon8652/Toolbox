package dev.toolbox.core.processing

import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Test

class CollagePlacementTest {
    @Test fun landscapeDragFollowsFingerAndStopsAtEachEdge() {
        val center = CollagePlacement()
        val frame = center.frame(300, 100, 100f, 100f)
        assertEquals(-100f, frame.left, .001f)
        assertEquals(0f, frame.top, .001f)
        assertEquals(center.copy(x = .75f), frame.drag(center, -50f, 99f))
        assertEquals(center.copy(x = 1f), frame.drag(center, -500f, 0f))
        assertEquals(center.copy(x = 0f), frame.drag(center, 500f, 0f))
    }

    @Test fun portraitAndZoomedSquareUseTheSameNormalizedFramingAtAnyResolution() {
        val portrait = CollagePlacement(y = 1f)
        assertEquals(-200f, portrait.frame(100, 300, 100f, 100f).top, .001f)
        val position = CollagePlacement(zoom = 2f)
        val frame = position.frame(80, 80, 100f, 100f)
        val moved = frame.drag(position, 25f, -50f)
        assertEquals(CollagePlacement(.25f, 1f, 2f), moved)
        assertEquals(-5f, moved.frame(80, 80, 20f, 20f).left, .001f)
        assertEquals(-20f, moved.frame(80, 80, 20f, 20f).top, .001f)
    }

    @Test fun quarterTurnsRotateTheCropAndSwapTheDragAxesWithoutChangingZoom() {
        val original = CollagePlacement(.25f, .75f, 2f)
        val right = original.rotated(clockwise = true)
        assertEquals(CollagePlacement(.25f, .25f, 2f, 1), right)
        assertEquals(original, right.rotated(clockwise = false))
        assertEquals(original, (1..4).fold(original) { p, _ -> p.rotated(clockwise = false) })

        val frame = right.frame(300, 100, 60f, 80f)
        assertEquals(120f, frame.width, .001f)
        assertEquals(360f, frame.height, .001f)
        assertEquals(-15f, frame.left, .001f)
        assertEquals(-70f, frame.top, .001f)
        assertEquals(right.copy(x = 0f, y = 1f), frame.drag(right, 120f, -320f))
    }

    @Test fun rejectInvalidPositionsAndPartialListsButAllowUneditedOlderJobs() {
        val options = ImageOptions(ImageOperation.COLLAGE, width = 64, height = 64)
        options.validateInputCount(2)
        assertThrows(IllegalArgumentException::class.java) { CollagePlacement(Float.NaN) }
        assertThrows(IllegalArgumentException::class.java) { CollagePlacement(zoom = 4.01f) }
        assertThrows(IllegalArgumentException::class.java) { CollagePlacement(quarterTurns = 4) }
        val edited = options.copy(placements = listOf(CollagePlacement(), CollagePlacement(x = 1f)))
        edited.validate()
        edited.validateInputCount(2)
        assertThrows(IllegalArgumentException::class.java) { edited.validateInputCount(3) }
        assertThrows(IllegalArgumentException::class.java) { edited.copy(operation = ImageOperation.CONTACT_SHEET).validate() }
    }
}
