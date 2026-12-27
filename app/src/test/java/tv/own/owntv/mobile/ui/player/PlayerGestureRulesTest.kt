package tv.own.owntv.mobile.ui.player

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import tv.own.owntv.core.settings.SettingsRepository.SwipeSidewaysLive

class PlayerGestureRulesTest {

    private val width = 1000
    private val height = 2000

    @Test
    fun `without a strip of Android's own the least one counts`() {
        val zone = edgeZone(0, 0, 0, 0, min = 72f)
        assertTrue(zone.contains(500f, 1990f, width, height))
        assertTrue(zone.contains(10f, 900f, width, height))
        assertTrue(zone.contains(990f, 900f, width, height))
        assertTrue(zone.contains(500f, 10f, width, height))
        assertFalse(zone.contains(500f, 900f, width, height))
        assertFalse(zone.contains(73f, 73f, width, height))
    }

    @Test
    fun `a wider strip of Android's own counts whole`() {
        val zone = edgeZone(90, 0, 0, 140, min = 72f)
        assertTrue(zone.contains(85f, 900f, width, height))
        assertTrue(zone.contains(500f, 1865f, width, height))
        assertFalse(zone.contains(500f, 1855f, width, height))
    }

    @Test
    fun `a full swipe is three minutes in a long film and a deep archive`() {
        assertEquals(180_000L, swipeSeekMs(1f, 2 * 3_600_000L))
        assertEquals(-180_000L, swipeSeekMs(-1f, 7 * 24 * 3_600_000L))
        assertEquals(1_800L, swipeSeekMs(0.01f, 2 * 3_600_000L))
    }

    @Test
    fun `high sensitivity does not go past three minutes`() = assertEquals(180_000L, swipeSeekMs(2f, 2 * 3_600_000L))

    @Test
    fun `a full swipe is the whole of something shorter`() = assertEquals(120_000L, swipeSeekMs(1f, 120_000L))

    @Test
    fun `nothing to seek in without a length`() = assertNull(swipeSeekMs(0.5f, 0L))

    @Test
    fun `a gesture Android took over never seeks`() {
        assertNull(seekOnRelease(60_000L, finished = false))
        assertEquals(60_000L, seekOnRelease(60_000L, finished = true))
    }

    @Test
    fun `a finger back where it started does not seek`() {
        assertNull(seekOnRelease(-400L, finished = true))
        assertNull(seekOnRelease(null, finished = true))
    }

    @Test
    fun `a swipe back rewinds the channel and one forward comes nearer to live`() {
        assertEquals(60, liveSwipeDeltaSec(-60_000L, offsetSec = 300, windowSec = 7_200))
        assertEquals(-60, liveSwipeDeltaSec(60_000L, offsetSec = 300, windowSec = 7_200))
    }

    @Test
    fun `a live swipe stops at both ends`() {
        assertEquals(-30, liveSwipeDeltaSec(180_000L, offsetSec = 30, windowSec = 7_200))
        assertEquals(20, liveSwipeDeltaSec(-180_000L, offsetSec = 100, windowSec = 120))
        assertEquals(0, liveSwipeDeltaSec(180_000L, offsetSec = 0, windowSec = 7_200))
        assertEquals(0, liveSwipeDeltaSec(-180_000L, offsetSec = 500, windowSec = 0))
    }

    @Test
    fun `what a sideways swipe does`() {
        fun of(isLive: Boolean, live: SwipeSidewaysLive = SwipeSidewaysLive.SEEK, seekVod: Boolean = true, archive: Int = 0) =
            sidewaysSwipe(isLive, live, seekVod, archive)
        assertEquals(SidewaysSwipe.SEEK, of(isLive = false))
        assertEquals(SidewaysSwipe.NONE, of(isLive = false, seekVod = false))
        assertEquals(SidewaysSwipe.SEEK, of(isLive = false, live = SwipeSidewaysLive.CHANNEL))
        assertEquals(SidewaysSwipe.ZAP, of(isLive = true, live = SwipeSidewaysLive.CHANNEL))
        assertEquals(SidewaysSwipe.SEEK, of(isLive = true, seekVod = false, archive = 7_200))
        assertEquals(SidewaysSwipe.NONE, of(isLive = true))
    }

    @Test
    fun `brightness starts from the window's own, else from the phone's`() {
        assertEquals(0.3f, startBrightness(window = 0.3f, system = 255, max = 255), 0.001f)
        assertEquals(0.2f, startBrightness(window = -1f, system = 51, max = 255), 0.001f)
        assertEquals(0.01f, startBrightness(window = -1f, system = 0, max = 255), 0.001f)
        assertEquals("a phone that counts to 2047", 0.5f, startBrightness(window = -1f, system = 1_024, max = 2_047), 0.001f)
        assertEquals(1f, startBrightness(window = -1f, system = 2_047, max = 255), 0.001f)
    }

    @Test
    fun `a channel is opening until an engine has something`() {
        assertTrue(liveStillOpening(waiting = true, onExo = true, playing = false, mpvStarted = false))
        assertTrue(liveStillOpening(waiting = false, onExo = false, playing = true, mpvStarted = false))
        assertFalse(liveStillOpening(waiting = false, onExo = false, playing = true, mpvStarted = true))
        assertFalse("paused before it opened", liveStillOpening(waiting = false, onExo = false, playing = false, mpvStarted = false))
        assertFalse("ExoPlayer says itself when it loads", liveStillOpening(waiting = false, onExo = true, playing = false, mpvStarted = false))
    }
}
