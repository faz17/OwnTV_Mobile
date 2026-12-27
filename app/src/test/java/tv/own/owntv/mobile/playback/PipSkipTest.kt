package tv.own.owntv.mobile.playback

import org.junit.Assert.assertEquals
import org.junit.Test

class PipSkipTest {
    @Test
    fun `a film seeks and a channel steps`() {
        assertEquals(PipSkip.SEEK, pipSkip(live = false, channels = 0))
        assertEquals(PipSkip.SEEK, pipSkip(live = false, channels = 40))
        assertEquals(PipSkip.CHANNEL, pipSkip(live = true, channels = 2))
        assertEquals(PipSkip.NONE, pipSkip(live = true, channels = 1))
    }
}
