package tv.own.owntv.mobile.ui.player

import tv.own.owntv.core.settings.SettingsRepository.SwipeSidewaysLive
import kotlin.math.abs

/** The most a swipe across the whole screen moves the picture. A share of the length made a finger's width
 *  over a minute of a long film, and hours of a week-deep archive. */
internal const val MAX_SWIPE_MS = 180_000L

/** A swipe worth less than this is a finger that came back to where it started. */
private const val MIN_SWIPE_MS = 1_000L

/** The narrowest strip along the screen's edges that belongs to the system, in dp. With the three-button bar
 *  Android reports no strip of its own, yet that bar is pulled up from there all the same. */
internal const val MIN_EDGE_DP = 24

/** The strips along the screen's four edges where Android's own gestures start, in pixels. */
internal data class EdgeZone(val left: Float, val top: Float, val right: Float, val bottom: Float) {
    fun contains(x: Float, y: Float, width: Int, height: Int): Boolean =
        x < left || y < top || x > width - right || y > height - bottom
}

/** The strips Android reports, none narrower than [min]. */
internal fun edgeZone(left: Int, top: Int, right: Int, bottom: Int, min: Float) =
    EdgeZone(maxOf(left.toFloat(), min), maxOf(top.toFloat(), min), maxOf(right.toFloat(), min), maxOf(bottom.toFloat(), min))

/** What a sideways swipe over the picture does. */
internal enum class SidewaysSwipe { SEEK, ZAP, NONE }

/**
 * @param isLive the channel itself, also while rewound; a film, an episode or a catch-up programme is not.
 * @param archiveSec how far the channel can be rewound; with nothing to rewind into, a swipe has no target.
 */
internal fun sidewaysSwipe(isLive: Boolean, live: SwipeSidewaysLive, seekVod: Boolean, archiveSec: Int): SidewaysSwipe = when {
    !isLive -> if (seekVod) SidewaysSwipe.SEEK else SidewaysSwipe.NONE
    live == SwipeSidewaysLive.CHANNEL -> SidewaysSwipe.ZAP
    archiveSec > 0 -> SidewaysSwipe.SEEK
    else -> SidewaysSwipe.NONE
}

/** How far a swipe over [fraction] of the screen's width moves something [lengthMs] long; null when it has no length. */
internal fun swipeSeekMs(fraction: Float, lengthMs: Long): Long? =
    if (lengthMs <= 0) null else (fraction.coerceIn(-1f, 1f) * minOf(lengthMs, MAX_SWIPE_MS)).toLong()

/** What to seek by when the finger has gone: nothing after a gesture Android took over ([finished] false). */
internal fun seekOnRelease(seekMs: Long?, finished: Boolean): Long? =
    seekMs?.takeIf { finished && abs(it) >= MIN_SWIPE_MS }

/**
 * [seekMs] on the live bar, as seconds further back (+) or toward live (−) from [offsetSec] behind live.
 * Never past either end; 0 when there is nothing to move, so a swipe forward at the live edge does not open
 * the channel again.
 */
internal fun liveSwipeDeltaSec(seekMs: Long, offsetSec: Int, windowSec: Int): Int =
    (offsetSec - (seekMs / 1000L).toInt()).coerceIn(0, maxOf(windowSec, offsetSec)) - offsetSec

/** Where a brightness swipe starts: the window's own brightness once it has one, else the phone's setting, of [max]. */
internal fun startBrightness(window: Float, system: Int, max: Int): Float =
    if (window >= 0f) window else (system / max.toFloat()).coerceIn(0.01f, 1f)

/** Whether a live channel is asked for and has shown nothing yet. mpv says "not buffering" and "playing" from
 *  the first instant of a load, so for it only the first position counts. */
internal fun liveStillOpening(waiting: Boolean, onExo: Boolean, playing: Boolean, mpvStarted: Boolean): Boolean =
    waiting || (!onExo && playing && !mpvStarted)
