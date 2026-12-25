package tv.own.owntv.mobile.playback

/**
 * Holds back a stop until the service has reached the foreground.
 *
 * Android closes the app when a service started with `startForegroundService` is stopped before it has
 * called `startForeground`, which is what a stream stopped the moment it was started asks for. Such a
 * stop is remembered here and carried out by the service itself. A start that comes after it wins.
 *
 * Main thread only, like everything that starts and stops playback.
 */
internal class ForegroundStopGate {
    private var awaitingForeground = false
    private var stopQueued = false

    /** Android accepted a start: from here on it expects the service in the foreground. */
    fun startRequested() {
        awaitingForeground = true
        stopQueued = false
    }

    /** True when the service may be stopped at once; otherwise the stop is queued. */
    fun mayStopNow(): Boolean {
        stopQueued = awaitingForeground
        return !awaitingForeground
    }

    /** The service has called `startForeground`. True when a stop was waiting for it. */
    fun inForeground(): Boolean {
        awaitingForeground = false
        return stopQueued.also { stopQueued = false }
    }
}
