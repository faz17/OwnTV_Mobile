package tv.own.owntv.mobile.playback

/**
 * Holds back a stop until the service has reached the foreground, and a start that is not needed.
 *
 * Android closes the app when a service started with `startForegroundService` is stopped before it has
 * called `startForeground`, which is what a stream stopped the moment it was started asks for. Such a
 * stop is remembered here and carried out by the service itself. A start that comes after it wins.
 *
 * Android also refuses `startForegroundService` from an app that is off screen. A service already in the
 * foreground needs no second start, so the next channel of one playing in the background asks for none.
 *
 * Main thread only, like everything that starts and stops playback.
 */
internal class ForegroundStopGate {
    private var awaitingForeground = false
    private var stopQueued = false
    private var foreground = false

    /** False while the service is in the foreground: it follows what plays by itself. */
    fun startNeeded(): Boolean = !foreground

    /** Android accepted a start: from here on it expects the service in the foreground. */
    fun startRequested() {
        awaitingForeground = true
        stopQueued = false
    }

    /** True when the service may be stopped at once; otherwise the stop is queued. */
    fun mayStopNow(): Boolean {
        stopQueued = awaitingForeground
        if (!awaitingForeground) foreground = false
        return !awaitingForeground
    }

    /** The service has called `startForeground`. True when a stop was waiting for it. */
    fun inForeground(): Boolean {
        awaitingForeground = false
        foreground = !stopQueued
        return stopQueued.also { stopQueued = false }
    }

    /** The service is gone, or Android refused it the foreground: the next start is a real one. */
    fun leftForeground() {
        foreground = false
    }
}
