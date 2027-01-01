package tv.own.owntv.mobile.cast

import android.content.Context
import android.widget.Toast
import com.google.android.gms.cast.framework.CastContext
import com.google.android.gms.cast.framework.CastSession
import com.google.android.gms.cast.framework.SessionManagerListener
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import tv.own.owntv.core.i18n.AppLocale
import tv.own.owntv.core.i18n.LocaleStore
import tv.own.owntv.mobile.R
import tv.own.owntv.mobile.playback.PlaybackService
import tv.own.owntv.player.PlaybackSession

/**
 * Whoever is playing something, from the cast path's point of view.
 *
 * Both tuners implement it. The controller cannot ask "what is playing" of the app in general —
 * there are two tuners and only one of them ever has the stream — so the one that started it says so
 * by offering, and stays reachable for the two moments that matter: the receiver taking over, and
 * the receiver giving it back.
 */
interface CastHandoff {
    val castPositionMs: Long

    /** Stop local playback and wait a bounded time for the connection to close. */
    suspend fun releaseToCast()

    /** Play the same thing on this phone again, from [positionMs]. */
    fun resumeFromCast(positionMs: Long)
}

/**
 * Casting, start to finish.
 *
 * It owns the Cast session, the remote engine while one exists, and the two handovers in between. The
 * rest of the app talks to it through [offer] — "here is what is about to play; did you take it?" —
 * which is the one question a tuner has to ask before starting its own engine.
 *
 * **What the receiver cannot play plays on the phone, and the user is told why.** That is checked before
 * anything on the phone is stopped; a receiver that refuses a stream it was given hands it back.
 *
 * **Google Play services may not be there at all** (an emulator image without it, a de-Googled
 * phone). [CastContext.getSharedInstance] throws in that case, so it is caught: casting simply never
 * becomes available and every other path behaves as though this class did not exist.
 */
class CastController(
    private val context: Context,
    private val session: PlaybackSession,
    private val seekStepMs: StateFlow<Long>,
    private val localeStore: LocaleStore,
) {

    private val castContext: CastContext? =
        runCatching { CastContext.getSharedInstance(context) }.getOrNull()

    private val _engine = MutableStateFlow<CastPlaybackEngine?>(null)

    /** The receiver as an engine while one is playing, null the rest of the time. */
    val engine: StateFlow<CastPlaybackEngine?> = _engine

    private val _deviceName = MutableStateFlow<String?>(null)

    /** What the receiver calls itself — "Living Room TV" — for the message over the picture. */
    val deviceName: StateFlow<String?> = _deviceName

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private var takeover: Job? = null
    private var pendingPosition: Long? = null

    private fun cancelTakeover() {
        takeover?.cancel()
        takeover = null
        pendingPosition = null
    }

    private var connected: CastSession? = null

    /** A receiver is there to be offered what plays next. */
    val isConnected: Boolean get() = connected != null
    private var owner: CastHandoff? = null
    private var current: CastRequest? = null

    /** The item the receiver would not play, so handing it back to the phone does not offer it again. */
    private var refusedItem: List<Any?>? = null

    private val listener = object : SessionManagerListener<CastSession> {
        override fun onSessionStarted(s: CastSession, sessionId: String) = takeOver(s)
        override fun onSessionResumed(s: CastSession, wasSuspended: Boolean) = takeOver(s)
        override fun onSessionEnded(s: CastSession, error: Int) = handBack()

        // The route went away — the receiver was unplugged, or the phone left the Wi-Fi. Treated
        // exactly like ending the session on purpose: what must not happen is the stream vanishing
        // with the network and the phone showing a still frame of nothing.
        override fun onSessionSuspended(s: CastSession, reason: Int) = handBack()
        override fun onSessionStartFailed(s: CastSession, error: Int) = handBack()
        override fun onSessionResumeFailed(s: CastSession, error: Int) = handBack()

        override fun onSessionStarting(s: CastSession) {}
        override fun onSessionEnding(s: CastSession) {}
        override fun onSessionResuming(s: CastSession, sessionId: String) {}
    }

    init {
        runCatching {
            castContext?.sessionManager?.addSessionManagerListener(listener, CastSession::class.java)
            // A session can already be up when this class is built — the app was reopened while the
            // television was still playing. Recorded, so the next offer() goes straight to it.
            connected = castContext?.sessionManager?.currentCastSession?.takeIf { it.isConnected }
            _deviceName.value = connected?.castDevice?.friendlyName
        }
    }

    /**
     * The stream the caller is about to start. **True means the television took it and the local
     * engine must not be started**; false means play it here as usual.
     *
     * A stream the receiver cannot play is false too, said on screen; the television stops what it was
     * playing, because this item takes its place. [releaseLocal] stops the engines here before the
     * receiver opens the stream, for the providers that allow one connection.
     */
    suspend fun offer(owner: CastHandoff, request: CastRequest, releaseLocal: suspend () -> Unit): Boolean {
        cancelTakeover()
        this.owner = owner
        current = request
        if (connected == null) return false
        val knownRefused = refusedItem == request.item
        if (!knownRefused) refusedItem = null
        if (knownRefused || !request.castable()) {
            if (!knownRefused) sayUnsupported()
            dropRemote()
            return false
        }
        val existing = _engine.value
        if (existing != null) {
            existing.load(request)
            return true
        }
        releaseLocal()
        // Gone while the phone let go of the stream: it plays here after all.
        val s = connected ?: return false
        startRemote(s, request)
        return true
    }

    /** The caller stopped playing altogether. The device stays connected, ready for the next thing. */
    fun release(owner: CastHandoff) {
        if (this.owner !== owner) return
        cancelTakeover()
        this.owner = null
        current = null
        refusedItem = null
        dropRemote()
    }

    private fun dropRemote() {
        _engine.value?.let { it.stopRemote(); it.detach() }
        _engine.value = null
    }

    private fun sayUnsupported() {
        val ctx = AppLocale.wrap(context, localeStore.currentTag.value)
        Toast.makeText(ctx, R.string.player_error_cast_unsupported, Toast.LENGTH_LONG).show()
    }

    private fun takeOver(s: CastSession) {
        if (connected === s && (_engine.value != null || pendingPosition != null)) return
        cancelTakeover()
        connected = s
        _deviceName.value = s.castDevice?.friendlyName
        refusedItem = null
        val request = current
        val handoff = owner
        if (request == null || handoff == null) {
            // A file on this phone: no receiver can reach it, so it was never offered.
            if (session.active.value) sayUnsupported()
            return
        }
        if (!request.castable()) return sayUnsupported()
        // Where the phone had got to. A live channel resumes at the edge, so its position is not a
        // place to start from and is deliberately thrown away.
        val position = if (request.isLive) 0L else handoff.castPositionMs
        pendingPosition = position
        takeover = scope.launch {
            val fresh = request.forTakeover(position, handoff::releaseToCast)
            ensureActive()
            pendingPosition = null
            // The new link failed, or is one no receiver plays. The phone has already let go: it starts again.
            if (fresh == null || !fresh.castable()) backToPhone(request, position) else startRemote(s, fresh)
        }
    }

    /** The receiver will not play [request]: it goes on here, from [position]. */
    private fun backToPhone(request: CastRequest, position: Long) {
        refusedItem = request.item
        dropRemote()
        session.attach(null)
        sayUnsupported()
        owner?.resumeFromCast(position)
    }

    private fun startRemote(s: CastSession, request: CastRequest) {
        val remote = CastPlaybackEngine(s, seekStepMs, onRefused = { backToPhone(it, it.startPositionMs) })
        _engine.value = remote
        // The lock screen, the media buttons and the notification follow the engine, so they follow
        // the television without a second implementation of any of the three.
        session.attach(remote)
        PlaybackService.start(context)
        remote.load(request)
    }

    private fun handBack() {
        connected = null
        _deviceName.value = null
        val remote = _engine.value
        val position = pendingPosition ?: remote?.position?.value ?: return
        cancelTakeover()
        remote?.detach()
        _engine.value = null
        // Withdrawn before the local engine starts: the tuner attaches its own on the way back in,
        // and two attaches racing would leave the session pointing at a stopped engine.
        session.attach(null)
        owner?.resumeFromCast(position)
    }
}
