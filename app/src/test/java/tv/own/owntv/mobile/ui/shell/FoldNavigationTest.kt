package tv.own.owntv.mobile.ui.shell

import org.junit.Assert.*
import org.junit.Test

class FoldNavigationTest {
    @Test fun narrowWindowUsesBottomBarInBothOrientations() {
        assertFalse(showNavigationRail(360, 840))
        assertFalse(showNavigationRail(840, 360))
        assertFalse(showNavigationRail(599, 760))
    }

    @Test fun tabletWindowUsesRailInBothOrientations() {
        assertTrue(showNavigationRail(600, 760))
        assertTrue(showNavigationRail(760, 600))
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
