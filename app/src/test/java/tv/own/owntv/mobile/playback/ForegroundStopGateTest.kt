package tv.own.owntv.mobile.playback

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ForegroundStopGateTest {
    private val gate = ForegroundStopGate()

    @Test
    fun `a stop before the foreground waits for it and runs once`() {
        gate.startRequested()
        assertFalse(gate.mayStopNow())
        assertTrue(gate.inForeground())
        assertFalse(gate.inForeground())
    }

    @Test
    fun `a service in the foreground stops at once`() {
        gate.startRequested()
        assertFalse(gate.inForeground())
        assertTrue(gate.mayStopNow())
    }

    @Test
    fun `a new start cancels a waiting stop`() {
        gate.startRequested()
        gate.mayStopNow()
        gate.startRequested()
        assertFalse(gate.inForeground())
    }

    @Test
    fun `starting again while running holds the next stop back too`() {
        gate.startRequested()
        gate.inForeground()
        gate.startRequested()
        assertFalse(gate.mayStopNow())
        assertTrue(gate.inForeground())
    }

    @Test
    fun `a stop with nothing started goes through`() {
        assertTrue(gate.mayStopNow())
    }

    @Test
    fun `a service in the foreground needs no second start until it stops`() {
        assertTrue(gate.startNeeded())
        gate.startRequested()
        assertTrue(gate.startNeeded())
        gate.inForeground()
        assertFalse(gate.startNeeded())
        gate.mayStopNow()
        assertTrue(gate.startNeeded())
    }

    @Test
    fun `a service that ended with a queued stop or was refused the foreground is started again`() {
        gate.startRequested()
        gate.mayStopNow()
        gate.inForeground()
        assertTrue(gate.startNeeded())
        gate.startRequested()
        gate.inForeground()
        gate.leftForeground()
        assertTrue(gate.startNeeded())
    }
}
