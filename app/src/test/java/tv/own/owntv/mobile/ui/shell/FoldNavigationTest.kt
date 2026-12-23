package tv.own.owntv.mobile.ui.shell

import org.junit.Assert.*
import org.junit.Test

class FoldNavigationTest {
    @Test fun outerDisplayRemainsOuterAfterRotation() {
        assertEquals(DisplayKind.OUTER, classifyDisplay(904, 2316, 420))
        assertEquals(DisplayKind.OUTER, classifyDisplay(2316, 904, 420))
        assertEquals(DisplayKind.INNER, classifyDisplay(1812, 2176, 420))
        assertEquals(DisplayKind.INNER, classifyDisplay(1200, 1800, 320))
    }

    @Test fun explicitChoiceOverridesWindowWidth() {
        assertFalse(BarMode.AUTO.usesRail(599))
        assertTrue(BarMode.AUTO.usesRail(600))
        assertFalse(BarMode.BOTTOM.usesRail(900))
        assertTrue(BarMode.LEFT.usesRail(340))
        assertTrue(BarMode.RIGHT.usesRail(340))
        assertTrue(BarMode.DRAWER.usesRail(340))
    }

    @Test fun percentilesUseNearestRankIncludingOverflow() {
        val b = FrameBucket()
        b.count = 100L
        b.histogram[7] = 90
        b.histogram[12] = 5
        b.histogram[30] = 4
        b.histogram[1001] = 1
        assertEquals(7, b.percentile(90))
        assertEquals(12, b.percentile(95))
        assertEquals(30, b.percentile(99))
        assertEquals(1001, b.percentile(100))
    }
}
