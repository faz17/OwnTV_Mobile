package tv.own.owntv.mobile.ui.player

/**
 * Which of the app's video views holds one engine's picture. Several can exist for a moment — the page
 * being left is still composed while the next one opens — and the newest takes the picture.
 *
 * The newest is not always the one that stays: a phone turned sideways as full screen opens makes the
 * Live TV page underneath rebuild its preview, which took the picture and was gone a tenth of a second
 * later, leaving full screen on a frozen frame with sound. So when the view holding the picture goes, it
 * passes back to the newest one still there. Main thread only, as surface callbacks are.
 */
internal class SurfaceHandover<S : Any> {
    private val alive = ArrayList<S>()

    fun created(surface: S, attach: (S) -> Unit) {
        alive.removeAll { it === surface }
        alive += surface
        attach(surface)
    }

    fun destroyed(surface: S, detach: (S) -> Unit, attach: (S) -> Unit) {
        val held = alive.lastOrNull() === surface
        alive.removeAll { it === surface }
        detach(surface)
        if (held) alive.lastOrNull()?.let(attach)
    }
}
