package dev.toolbox.core.processing

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class SourceAspectRatioTest {
    @Test fun computesEachSideFromOriginalProportions() {
        val portrait = SourceAspectRatio(505, 1001)
        assertEquals(793, portrait.heightForWidth(400))
        assertEquals(202, portrait.widthForHeight(400))
        assertEquals(1, SourceAspectRatio(8192, 1).heightForWidth(1))
    }

    @Test fun videoRoundsOnceToTheNearestEvenPixel() {
        val ratio = SourceAspectRatio(64, 96)
        assertEquals(76, ratio.heightForWidth(50, 2))
        assertEquals(30, ratio.widthForHeight(46, 2))
        assertEquals(2, SourceAspectRatio(8192, 1).heightForWidth(2, 2))
    }

    @Test fun invalidOrUnrepresentableDimensionsDoNotWrap() {
        val extreme = SourceAspectRatio(Int.MAX_VALUE, 1)
        assertNull(extreme.widthForHeight(0))
        assertNull(extreme.widthForHeight(Int.MAX_VALUE))
        assertNull(extreme.widthForHeight(1, 2))
    }
}
