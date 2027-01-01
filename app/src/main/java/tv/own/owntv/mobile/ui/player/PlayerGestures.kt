package tv.own.owntv.mobile.ui.player

import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.waitForUpOrCancellation
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.systemGestures
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.pointer.PointerInputChange
import androidx.compose.ui.input.pointer.PointerInputScope
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.positionChange
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.unit.dp
import kotlin.math.abs
import kotlinx.coroutines.withTimeoutOrNull

/** What the finger turned out to be doing. Decided once per gesture and never revised. */
private enum class Mode { UNDECIDED, SCRUB, ZAP, LEFT_COLUMN, RIGHT_COLUMN, MIDDLE_COLUMN, PINCH, HOLD, NOTHING }

/**
 * How far up or down the middle of the screen a finger has to travel before it counts as a swipe.
 *
 * A seventh of the screen — far enough that it cannot happen by accident, short enough to be one
 * comfortable thumb movement. Brightness and volume are deliberately NOT held to this: they are
 * continuous, they show what they are doing as they do it, and a small adjustment is the normal use.
 */
private const val SWIPE_FRACTION = 0.15f

/**
 * Every touch gesture the player understands, in one pass over the pointer stream.
 *
 * One loop rather than a stack of `detectXGestures` modifiers, because those all consume the same
 * events and the last one registered wins: a pinch handler and a drag handler layered together give
 * a player where the volume slide sometimes zooms. Here the gesture is classified once — by how many
 * fingers are down, where they landed and which way they moved — and then keeps that meaning until
 * the finger lifts.
 *
 * The screen is read in vertical thirds: the outer two adjust brightness and volume, the middle one
 * is where a swipe down docks the player and a swipe up opens the channel list. **No gesture is the
 * only way to reach anything** — every one of these has a button on the controls as well.
 *
 * [levelSwipes] off hands the outer thirds to the middle: the whole width then swipes up and down,
 * and brightness and volume stay on their buttons. [sideways] says what a sideways swipe is: a scrub, or
 * one channel step — left is the next channel, right the previous one — decided at the end of the swipe
 * and held to the same distance as the vertical ones, or nothing.
 *
 * **The screen's edges are Android's.** A touch that starts there is on its way to the navigation bar, the
 * status bar or Back, so all of it is ignored. A gesture Android takes over later ends as a cancelled one:
 * [onScrubEnd] is then told not to seek, and nothing else is done either.
 *
 * Every parameter is read when it is needed, so a film that turns into a live channel under the finger is
 * treated as the channel from there on.
 */
@Composable
internal fun Modifier.playerGestures(
    onTap: () -> Unit,
    onDoubleTapLeft: () -> Unit,
    onDoubleTapRight: () -> Unit,
    onScrub: (deltaFraction: Float) -> Unit,
    onScrubEnd: (finished: Boolean) -> Unit,
    onBrightness: (deltaFraction: Float) -> Unit,
    onVolume: (deltaFraction: Float) -> Unit,
    onPinch: (zoomIn: Boolean) -> Unit,
    onSwipeDown: () -> Unit,
    onSwipeUp: () -> Unit,
    onSpeedHold: (held: Boolean) -> Unit,
    onTwoFingerTap: () -> Unit,
    onZap: (next: Boolean) -> Unit,
    sideways: SidewaysSwipe,
    sensitivity: Float,
    levelSwipes: Boolean,
): Modifier {
    val now by rememberUpdatedState(
        PlayerGestureCalls(
            onTap, onDoubleTapLeft, onDoubleTapRight, onScrub, onScrubEnd, onBrightness, onVolume, onPinch,
            onSwipeDown, onSwipeUp, onSpeedHold, onTwoFingerTap, onZap, sideways, sensitivity, levelSwipes,
        ),
    )
    val insets = WindowInsets.systemGestures
    val direction = LocalLayoutDirection.current
    return pointerInput(insets, direction) {
        detectPlayerGestures(
            calls = { now },
            edges = {
                edgeZone(
                    insets.getLeft(this, direction), insets.getTop(this), insets.getRight(this, direction), insets.getBottom(this),
                    min = MIN_EDGE_DP.dp.toPx(),
                )
            },
        )
    }
}

/**
 * The control docks keep their touches: a swipe along the buttons that has reached the end of the row, or
 * that starts between two of them, is not a swipe over the picture. A tap between them still hides the controls.
 */
@Composable
internal fun Modifier.keepsTouches(onTap: () -> Unit): Modifier {
    val tap by rememberUpdatedState(onTap)
    return pointerInput(Unit) {
        awaitEachGesture {
            val down = awaitFirstDown()
            down.consume()
            val up = waitForUpOrCancellation() ?: return@awaitEachGesture
            up.consume()
            if ((up.position - down.position).getDistance() < viewConfiguration.touchSlop) tap()
        }
    }
}

/** What the screen wants of each gesture right now. */
private class PlayerGestureCalls(
    val onTap: () -> Unit,
    val onDoubleTapLeft: () -> Unit,
    val onDoubleTapRight: () -> Unit,
    val onScrub: (Float) -> Unit,
    val onScrubEnd: (Boolean) -> Unit,
    val onBrightness: (Float) -> Unit,
    val onVolume: (Float) -> Unit,
    val onPinch: (Boolean) -> Unit,
    val onSwipeDown: () -> Unit,
    val onSwipeUp: () -> Unit,
    val onSpeedHold: (Boolean) -> Unit,
    val onTwoFingerTap: () -> Unit,
    val onZap: (Boolean) -> Unit,
    val sideways: SidewaysSwipe,
    val sensitivity: Float,
    val levelSwipes: Boolean,
)

private suspend fun PointerInputScope.detectPlayerGestures(calls: () -> PlayerGestureCalls, edges: () -> EdgeZone) {
    val slop = viewConfiguration.touchSlop
    val longPress = viewConfiguration.longPressTimeoutMillis
    val doubleTap = viewConfiguration.doubleTapTimeoutMillis
    var lastTapUpMs = 0L
    var lastTapX = 0f

    awaitEachGesture {
        val down = awaitFirstDown()
        val startX = down.position.x
        if (edges().contains(startX, down.position.y, size.width, size.height)) return@awaitEachGesture
        var mode = Mode.UNDECIDED
        var travel = Offset.Zero
        var pinchStart = 0f
        var twoFingers = false

        // A finger that neither moves nor lifts within the long-press timeout is holding for 2× speed.
        val firstEvent = withTimeoutOrNull(longPress) { awaitPointerEvent() }
        if (firstEvent == null) {
            mode = Mode.HOLD
            calls().onSpeedHold(true)
        } else {
            travel += firstEvent.changes.firstOrNull()?.positionChange() ?: Offset.Zero
        }

        var event = firstEvent
        while (true) {
            if (event != null) {
                val pressed = event.changes.filter { it.pressed }
                if (pressed.isEmpty()) break
                if (pressed.size >= 2) {
                    twoFingers = true
                    val distance = (pressed[0].position - pressed[1].position).getDistance()
                    if (pinchStart == 0f) {
                        pinchStart = distance
                    } else if (mode != Mode.PINCH && abs(distance - pinchStart) > slop * 2) {
                        // A scrub or a hold the second finger turns into a pinch ends here, without a seek.
                        if (mode == Mode.SCRUB) calls().onScrubEnd(false)
                        if (mode == Mode.HOLD) calls().onSpeedHold(false)
                        mode = Mode.PINCH
                        calls().onPinch(distance > pinchStart)
                    }
                } else if (mode != Mode.HOLD && mode != Mode.PINCH) {
                    val change: PointerInputChange = pressed[0]
                    val delta = change.positionChange()
                    travel += delta
                    if (mode == Mode.UNDECIDED && travel.getDistance() > slop) {
                        mode = if (abs(travel.x) > abs(travel.y)) {
                            when (calls().sideways) {
                                SidewaysSwipe.SEEK -> Mode.SCRUB
                                SidewaysSwipe.ZAP -> Mode.ZAP
                                SidewaysSwipe.NONE -> Mode.NOTHING
                            }
                        } else {
                            when {
                                !calls().levelSwipes -> Mode.MIDDLE_COLUMN
                                startX < size.width / 3f -> Mode.LEFT_COLUMN
                                startX > size.width * 2f / 3f -> Mode.RIGHT_COLUMN
                                else -> Mode.MIDDLE_COLUMN
                            }
                        }
                    }
                    when (mode) {
                        // Sensitivity scales how far the value moves, not how far the finger has to
                        // travel to be recognised: the slop above stays the system's, so a drag is
                        // still a drag at 50% and the setting only changes what it is worth.
                        Mode.SCRUB -> calls().run { onScrub(delta.x / size.width * sensitivity) }
                        // Up is more, which is why the sign flips: dragging toward the top of the
                        // screen raises brightness and volume, as it does everywhere else on a phone.
                        Mode.LEFT_COLUMN -> calls().run { onBrightness(-delta.y / size.height * sensitivity) }
                        Mode.RIGHT_COLUMN -> calls().run { onVolume(-delta.y / size.height * sensitivity) }
                        else -> Unit
                    }
                    if (mode != Mode.UNDECIDED) change.consume()
                }
            }
            event = awaitPointerEvent()
            if (event.changes.none { it.pressed }) break
        }

        // Android taking the gesture over arrives as a last event whose release is already consumed. A hold
        // or a scrub still has something to put back then; anything else did not happen.
        val finished = event.changes.none { it.isConsumed }
        if (!finished && mode != Mode.HOLD && mode != Mode.SCRUB) return@awaitEachGesture
        when (mode) {
            Mode.HOLD -> calls().onSpeedHold(false)
            Mode.SCRUB -> calls().onScrubEnd(finished)
            Mode.ZAP -> if (abs(travel.x) > size.width * SWIPE_FRACTION) calls().onZap(travel.x < 0)
            // A swipe has to be a real one. What classified this gesture was the system's touch slop
            // — about three millimetres — so *any* slip past it counted: reaching for the pause
            // button with a thumb that slid on the way shrank the player into the mini window, or
            // threw the channel list up over the picture. Both are whole-screen actions and neither
            // is what that finger meant.
            Mode.MIDDLE_COLUMN -> if (abs(travel.y) > size.height * SWIPE_FRACTION) {
                if (travel.y > 0) calls().onSwipeDown() else calls().onSwipeUp()
            }
            Mode.PINCH, Mode.LEFT_COLUMN, Mode.RIGHT_COLUMN, Mode.NOTHING -> Unit
            Mode.UNDECIDED -> {
                // Nothing moved far enough to be a drag, so it was a tap of some kind.
                val now = System.currentTimeMillis()
                when {
                    twoFingers -> calls().onTwoFingerTap()
                    now - lastTapUpMs < doubleTap && abs(startX - lastTapX) < size.width / 4f -> {
                        lastTapUpMs = 0L // a third tap starts a new pair rather than skipping again
                        if (startX < size.width / 2f) calls().onDoubleTapLeft() else calls().onDoubleTapRight()
                    }
                    else -> {
                        lastTapUpMs = now
                        lastTapX = startX
                        calls().onTap()
                    }
                }
            }
        }
    }
}
