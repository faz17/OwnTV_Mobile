package tv.own.owntv.mobile.ui.player

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class TopRowClockTest {
    @Test
    fun `one clock stays beside the title`() = assertTrue(clockFitsBeside(free = 228, clock = 110, minTitle = 56))

    @Test
    fun `the programme's time beside the current one goes below`() =
        assertFalse(clockFitsBeside(free = 228, clock = 240, minTitle = 56))

    @Test
    fun `a clock that would leave the title no room goes below`() =
        assertFalse(clockFitsBeside(free = 150, clock = 110, minTitle = 56))

    @Test
    fun `without a clock there is one line`() = assertTrue(clockFitsBeside(free = 40, clock = 0, minTitle = 56))
}
