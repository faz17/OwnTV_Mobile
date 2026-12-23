package tv.own.owntv.mobile.ui.shell

import org.junit.Assert.*
import org.junit.Test

class FrameHistogramTest {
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
