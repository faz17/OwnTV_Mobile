package tv.own.owntv.mobile

import tv.own.owntv.mobile.ui.nav.windowWidthDp
import android.Manifest
import android.app.PendingIntent
import android.app.PictureInPictureParams
import android.app.RemoteAction
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.PackageManager
import android.content.res.Configuration
import android.graphics.drawable.Icon
import android.os.Build
import android.os.Bundle
import android.util.Rational
import android.view.WindowManager
import androidx.activity.compose.setContent
import androidx.compose.runtime.produceState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.collectAsState
import androidx.core.splashscreen.SplashScreen.Companion.installSplashScreen
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.core.content.ContextCompat
import androidx.fragment.app.FragmentActivity
import androidx.lifecycle.lifecycleScope
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import org.koin.android.ext.android.inject
import tv.own.owntv.core.goback.StartGuard
import tv.own.owntv.core.i18n.AppLocale
import tv.own.owntv.core.i18n.LocaleStore
import tv.own.owntv.core.settings.SettingsRepository
import tv.own.owntv.mobile.cast.CastController
import tv.own.owntv.mobile.playback.PipController
import tv.own.owntv.mobile.playback.PipSkip
import tv.own.owntv.mobile.playback.pipSkip
import tv.own.owntv.mobile.ui.screens.live.LiveTuner
import tv.own.owntv.mobile.ui.components.MobileSheetHost
import tv.own.owntv.mobile.ui.shell.MobileShell
import tv.own.owntv.mobile.ui.theme.GlassBackdropRoot
import tv.own.owntv.mobile.ui.theme.MobileTheme
import tv.own.owntv.player.playRequestedUpdates

/**
 * The single activity the whole app runs in.
 *
 * A `FragmentActivity` rather than a bare `ComponentActivity` for exactly one reason: the Cast
 * button's device chooser is a dialog fragment, and it looks for a `FragmentManager` on whatever
 * activity hosts it. Nothing in this app draws a fragment; this is the base class the platform's own
 * cast picker requires in order to open at all.
 */
@OptIn(ExperimentalCoroutinesApi::class)
open class MainActivity : FragmentActivity() {

    private val tuner: LiveTuner by inject()
    private val pip: PipController by inject()
    private val cast: CastController by inject()
    private val session: tv.own.owntv.player.PlaybackSession by inject()
    private val localeStore: LocaleStore by inject()
    private val settings: SettingsRepository by inject()
    private val autoRefresh: tv.own.owntv.core.sync.AutoRefresh by inject()
    private val vodTuner: tv.own.owntv.mobile.ui.screens.library.VodTuner by inject()
    private val relock: tv.own.owntv.core.categorylock.CategoryRelock by inject()
    private val sealedHost: tv.own.owntv.mobile.ui.categorylock.SealedPlaybackHost by inject()

    /**
     * The engine actually holding the stream — mpv for a film, a download or a recording, ExoPlayer
     * for a live channel, which is now the default there.
     *
     * This used to be `tuner.player`, which is mpv and mpv alone. mpv is *stopped* while a live
     * channel plays, so everything below reported "nothing is playing" for the whole of Live TV: the
     * screen was allowed to sleep mid-match, the little floating window never opened on Home, and
     * the window's own transport buttons drove an idle engine. Read at the moment of use, because a
     * lifecycle callback has no time to wait on a flow — and `currentEngine` is the answer now,
     * where the flow's value can still be a frame behind the engine that was just started.
     */
    private val engine get() = tuner.currentEngine

    /** Both read on a lifecycle callback, where there is no time to suspend on a preference. */
    private var pipEnabled = true
    private var backgroundPlayback = true
    private var audioOnScreenOff = true
    private var pausedForBackground = false

    /** [tv.own.owntv.player.PlaybackSession.userCommands] when this class paused: a press since then stands. */
    private var commandsAtPause = 0

    /** Set when *this* class dropped the picture on the way off screen, so returning restores it —
     *  and a sound-only mode the user chose themselves is left exactly as they left it. */
    private var droppedVideoForBackground = false

    /** Set the moment the floating window opens, and cleared by whichever comes first: coming back to
     *  full screen, or the window being closed — see [onPictureInPictureModeChanged]. */
    private var wasInPipWindow = false

    /** The result is deliberately ignored: refusing only costs the user the lockscreen controls, and
     *  playback must not depend on it. */
    private val notificationPermission =
        registerForActivityResult(ActivityResultContracts.RequestPermission()) { }

    /** The PiP window's own buttons. Registered only while the window is up. */
    private val pipActions = object : BroadcastReceiver() {
        override fun onReceive(context: Context?, intent: Intent?) {
            when (intent?.getStringExtra(EXTRA_PIP_ACTION)) {
                PIP_TOGGLE -> engine.togglePlayPause()
                PIP_BACK -> pipSkipBy(-1)
                PIP_FORWARD -> pipSkipBy(1)
            }
        }
    }

    /** What the window's buttons beside Play do for what is on now; a catch-up programme seeks like a film. */
    private fun pipSkip(): PipSkip =
        pipSkip(live = tuner.channel.value != null && !tuner.replaying.value, channels = tuner.siblings.value.size)

    private fun pipSkipBy(direction: Int) = when (pipSkip()) {
        PipSkip.SEEK -> engine.seekBy(direction * PIP_SEEK_MS)
        PipSkip.CHANNEL -> tuner.step(direction)
        PipSkip.NONE -> Unit
    }

    /**
     * Home, the recent apps or the screen going off while a system page this activity opened is in front:
     * the activity is stopped by then and hears of none of it. Registered only while such a page is open.
     */
    private val leftFromOwnPage = object : BroadcastReceiver() {
        override fun onReceive(context: Context?, intent: Intent?) {
            if (intent?.action == Intent.ACTION_SCREEN_OFF || intent?.getStringExtra("reason") in LEFT_REASONS) {
                relock.leftFromOwnPage()
            }
        }
    }

    /**
     * Every page opened for an answer passes here: the file, folder and picture pickers. It is not the user
     * leaving, so no category closes and a film from a locked one waits where it is. A page opened with a
     * plain `startActivity` (another player, a website) has no request code, and is leaving as before.
     */
    @Deprecated("Deprecated in Java")
    override fun startActivityForResult(intent: Intent, requestCode: Int, options: Bundle?) {
        if (StartGuard.tripped || requestCode < 0) {
            @Suppress("DEPRECATION")
            return super.startActivityForResult(intent, requestCode, options)
        }
        relock.openingOwnPage()
        @Suppress("DEPRECATION") // sending this broadcast is what is closed to apps, not hearing it
        ContextCompat.registerReceiver(
            this,
            leftFromOwnPage,
            IntentFilter(Intent.ACTION_CLOSE_SYSTEM_DIALOGS).apply { addAction(Intent.ACTION_SCREEN_OFF) },
            ContextCompat.RECEIVER_EXPORTED,
        )
        try {
            @Suppress("DEPRECATION")
            super.startActivityForResult(intent, requestCode, options)
        } catch (e: RuntimeException) {
            ownPageGone()
            throw e
        }
    }

    private fun ownPageGone() {
        relock.backInFront()
        runCatching { unregisterReceiver(leftFromOwnPage) }
    }

    /**
     * The chosen app language, on the Activity's own resources — the screen reads its strings from here, not
     * from the Application's. Without it a language picked in the app showed again only until the next cold
     * start, then the phone's own language came back while Settings still named the chosen one (the TV wraps
     * its Activity the same way).
     *
     * An override of the locales alone, not the TV's wrapped context: that context is a frozen copy of the
     * whole configuration, and this Activity handles rotation itself, so after turning the phone back
     * upright the shell still read the landscape width and kept the side rail.
     */
    override fun attachBaseContext(newBase: android.content.Context) {
        super.attachBaseContext(newBase)
        val locales = AppLocale.wrap(newBase, LocaleStore.from(newBase).readBlocking()).resources.configuration.locales
        applyOverrideConfiguration(android.content.res.Configuration().apply { setLocales(locales) })
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        // The launch screen (the icon colour's flip card) must be installed before super.onCreate;
        // it then swaps the activity to Theme.OwnTVMobile via postSplashScreenTheme.
        installSplashScreen()
        enableEdgeToEdge()
        super.onCreate(savedInstanceState)
        if (StartGuard.divert(this)) return
        askForNotifications()
        // Turning Sports goal alerts on asks here (core calls it; only an activity can ask).
        tv.own.owntv.core.sports.MatchAlertHost.requestNotificationPermission = askPermission
        // Only on a fresh start: a rebuilt activity is given the intent it was first opened with, whose
        // request was answered long ago. A new tap arrives in onNewIntent.
        if (savedInstanceState == null) readOpenPlayerRequest(intent)
        // The buttons say Play or Pause depending on what is happening, so they are rebuilt whenever
        // that changes — a PiP window whose button lies is worse than one with no buttons.
        lifecycleScope.launch {
            // Whichever engine has the stream, and re-subscribed when that changes: a handover from
            // ExoPlayer to mpv mid-channel would otherwise leave the window watching a flow that has
            // stopped moving.
            // Only while the window is up: what is asked to play has to be polled until it plays.
            combine(tuner.activeEngine, pip.inPip) { playing, inPip -> playing.takeIf { inPip } }
                .flatMapLatest { playing ->
                    if (playing == null) emptyFlow() else playing.playRequestedUpdates()
                }
                .collectLatest { applyPipParams() }
        }
        // The buttons beside Play too, when a film turns into a channel or its channel list arrives.
        lifecycleScope.launch {
            combine(pip.inPip, tuner.channel, tuner.replaying, tuner.siblings) { inPip, _, _, _ -> if (inPip) pipSkip() else null }
                .distinctUntilChanged()
                .collect { if (it != null) applyPipParams() }
        }
        lifecycleScope.launch { settings.pipEnabled.collect { pipEnabled = it } }
        lifecycleScope.launch { settings.backgroundPlayback.collect { backgroundPlayback = it } }
        lifecycleScope.launch { settings.audioOnScreenOff.collect { audioOnScreenOff = it } }
        keepScreenOnWhileThereIsAPicture()
        // Before the first frame, so a phone whose lock points sideways never draws the app sideways.
        if (!pip.playerOnScreen.value) {
            requestedOrientation = tv.own.owntv.mobile.ui.player.ScreenOrientation.browse(this)
        }
        // Category locks: leaving the app or changing profile closes what the PIN opened, and stops
        // what plays from a category that is now sealed. The tuners outlive this activity, so does this.
        relock.guard = tv.own.owntv.mobile.ui.categorylock.sealedPlaybackGuard(tuner, vodTuner, sealedHost)
        lifecycleScope.launch { settings.activeProfileId.collect(relock::profileChanged) }
        // "Refresh on startup" and the interval modes of the Auto refresh settings, once a profile is
        // active (straight away, or as soon as first-run setup has made one).
        lifecycleScope.launch {
            settings.activeProfileId.first { it >= 0 }
            autoRefresh.check(includeStartup = true)
        }
        setContent {
            // Outside everything else, so it holds during a database migration too.
            val playerOnScreen by pip.playerOnScreen.collectAsState()
            tv.own.owntv.mobile.ui.player.BrowseOrientation(playerOnScreen)
            tv.own.owntv.mobile.ui.LocalizedContent(localeStore, multiviewOpen = tuner.closeMultiview != null) {
            MobileTheme {
                // A database migration still running after a second gets its own screen, so a quick one
                // does not flash it; the shell starts once it has finished.
                val migrating by tv.own.owntv.core.database.DatabaseUpgrade.running.collectAsState()
                val showMigration by produceState(false, migrating) { value = false; if (migrating) { kotlinx.coroutines.delay(1_000); value = true } }
                if (migrating && showMigration) {
                    tv.own.owntv.mobile.ui.DatabaseMigrationScreen()
                    return@MobileTheme
                }
                // The wallpaper and its blurred copy sit outside the shell, so the frost every glass
                // panel samples is one image for the whole app rather than one per panel.
                GlassBackdropRoot {
                    // Inside the backdrop, because a sheet's whole reason for living in this window
                    // is that it can frost the same wallpaper everything else frosts.
                    MobileSheetHost {
                        // Width, not device type: a phone in landscape and a tablet in split-screen
                        // are the same problem, and the configuration re-reads itself on every
                        // rotation and resize.
                        MobileShell(windowWidthDp = windowWidthDp())
                        // The Settings PIN before a long-press change, when the Settings lock asks for it.
                        tv.own.owntv.mobile.ui.categorylock.MenuChangeGateHost()
                        // "Check TheIntroDB" from any long-press menu.
                        tv.own.owntv.mobile.ui.components.TheIntroDbCheckHost()
                    }
                }
            }
            }
        }
    }

    /**
     * Leaving the app while the picture is full screen takes the picture along, in the system's own
     * floating window.
     *
     * That window goes over *other* apps, so it belongs to leaving the app and to nothing else. The
     * button in the player's tools is the app's own mini player, which stays inside it. With the
     * setting off, or with no picture to carry, Home leaves the sound and the notification instead.
     */
    override fun onUserLeaveHint() {
        super.onUserLeaveHint()
        if (StartGuard.tripped || !pipEnabled || relock.ownPageOpen) return
        if (!pip.playerOnScreen.value) return
        // Nothing to float while casting: the picture is on the television, and a little window here
        // would show a black rectangle with the receiver's transport buttons under it.
        if (cast.engine.value != null) return
        val playing = engine
        // Asked to play, not only playing: a channel still opening goes along too, or it would start
        // behind the launcher with no picture anywhere.
        if (!playing.playRequested || playing.error.value != null || !(tuner.hasStream || tuner.opening)) return
        if (playing.audioOnly.value || playing.audioOnlyMedia.value) return
        runCatching { enterPictureInPictureMode(pipParams()) }
    }

    override fun onPictureInPictureModeChanged(isInPictureInPictureMode: Boolean, newConfig: Configuration) {
        super.onPictureInPictureModeChanged(isInPictureInPictureMode, newConfig)
        if (StartGuard.tripped) return
        pip.inPip.value = isInPictureInPictureMode
        if (isInPictureInPictureMode) {
            wasInPipWindow = true
            // The floating window goes over other apps: the app has left, so the categories the PIN
            // opened close, and a channel or film from one stops.
            relock.leftApp()
            ContextCompat.registerReceiver(
                this,
                pipActions,
                IntentFilter(ACTION_PIP),
                ContextCompat.RECEIVER_NOT_EXPORTED,
            )
        } else {
            runCatching { unregisterReceiver(pipActions) }
            // Deliberately no decision here. Leaving the window means one of two opposite things —
            // tapped, to come back to full screen, or closed — and this callback cannot tell them
            // apart. Nor can it be relied on to arrive first: on some builds it lands after onStop,
            // and a flag set here would then be read after the moment it was meant to answer. So the
            // two lifecycle callbacks decide, in whichever order they come: onResume means tapped,
            // onStop means closed.
            if (isFinishing) {
                wasInPipWindow = false
                closedThePipWindow()
            }
        }
    }

    /**
     * The X on the PiP window: the picture ends, the session does not.
     *
     * Closing the window says "off my screen", not "forget where I was". So the video stops, the sound
     * stops with it, and what stays behind is the notification and the quick-panel controls — press
     * play there and it comes back as sound only, tap the notification and the full player opens again
     * at the same place. Live channels included: the user closed a window, and stopping their
     * subscription's stream is a bigger thing than the button they pressed.
     */
    private fun closedThePipWindow() {
        val playing = engine
        if (tuner.channel.value != null && playing.error.value != null) return tuner.stop()
        if (!tuner.hasStream) {
            // Still opening: paused, so it does not start by itself behind the launcher.
            if (tuner.opening && playing.playRequested) playing.togglePlayPause()
            return
        }
        // Sound-only first, then stop. The window is gone, so there is no surface and no reason to keep
        // a video decoder alive — and it settles what the play button in the quick panel will do next.
        //
        // Flagged as *this* class's doing, exactly as the screen-off path flags it, so coming back
        // undoes it. Without that, tapping the quick-panel controls opened the app with sound and a
        // black screen — and there is no full-screen sound-only mode in this app.
        if (!playing.audioOnly.value) {
            droppedVideoForBackground = true
            playing.enterAudioOnly()
        }
        if (playing.playRequested) playing.togglePlayPause()
    }

    /** The playback notification was tapped. The player is a navigation destination, so the shell
     *  does the moving — see [PipController.openPlayerRequested]. */
    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        if (StartGuard.tripped) return
        setIntent(intent)
        readOpenPlayerRequest(intent)
    }

    private fun readOpenPlayerRequest(intent: Intent?) {
        if (intent?.getBooleanExtra(EXTRA_OPEN_PLAYER, false) == true) {
            intent.removeExtra(EXTRA_OPEN_PLAYER)
            pip.openPlayerRequested.value = true
        }
        // A Sports alert, reminder or live score card: the shell opens that match's page.
        intent?.getStringExtra(tv.own.owntv.core.sports.MatchNotifications.EXTRA_MATCH_KEY)?.let { key ->
            intent.removeExtra(tv.own.owntv.core.sports.MatchNotifications.EXTRA_MATCH_KEY)
            org.koin.core.context.GlobalContext.get().get<tv.own.owntv.mobile.ui.screens.sports.SportsPlayback>().openMatchKey.value = key
        }
    }

    /**
     * Off screen, drop the video decoder and keep the sound. A phone spends most of its life with the
     * screen off, and decoding frames nobody can see is the single most expensive thing this app can
     * do to a battery.
     *
     * Not on a rotation (the activity is only being rebuilt) and not in Picture-in-Picture, where the
     * window is still on screen.
     *
     * With background playback turned off the sound stops too — the stream is only paused, so coming
     * back resumes it where it was rather than reconnecting from the start.
     */
    override fun onStop() {
        super.onStop()
        if (StartGuard.tripped || isChangingConfigurations) return
        // The relock first: it reads what is playing before anything below pauses or drops it.
        relock.leftApp()
        // Stopped after the floating window was up, without ever resuming in between: the window was
        // closed. That is its own answer, and not the background-playback question below.
        if (wasInPipWindow) {
            wasInPipWindow = false
            closedThePipWindow()
            return
        }
        if (pip.inPip.value) return
        // A preview is a glance, not watching: leaving the app ends it rather than playing on unseen.
        if (tuner.previewing.value) return tuner.stop()
        // Said before the rest, so that a channel that opens from here on, the one opening now or one
        // changed from a headset, does not decode a picture nobody sees.
        tuner.soundOnlyOffScreen = backgroundPlayback && audioOnScreenOff
        // A channel still opening has no stream yet, but it would start behind the launcher all the same.
        if (!tuner.hasStream && (backgroundPlayback || !tuner.opening)) return
        val playing = engine
        // A film whose player opened the file picker waits for the answer: it goes on where it was.
        val filmWaits = relock.ownPageOpen && pip.playerOnScreen.value && !playing.isLiveContent
        if (!backgroundPlayback || filmWaits) {
            // Remembered, so a stream the user paused themselves is not resumed for them on return.
            // Asked for, not only playing: one still buffering would start behind the launcher.
            if (playing.playRequested) {
                pausedForBackground = true
                commandsAtPause = session.userCommands
                playing.togglePlayPause()
            }
            return
        }
        // Only when the user wants the picture dropped. With that switch off the stream keeps
        // decoding video nobody is looking at, which is their choice to make and costs battery.
        if (!audioOnScreenOff) return
        // Not if they are already in sound-only mode on purpose — coming back must not hand them a
        // picture they switched off themselves.
        if (playing.audioOnly.value) return
        droppedVideoForBackground = true
        playing.enterAudioOnly()
    }

    /** This activity's answer to core's permission hook, kept so only this one is taken away again. */
    private val askPermission: () -> Unit = { askForNotifications() }

    /** The permission hook holds this activity; let it go unless a newer activity has already set its own. */
    override fun onDestroy() {
        if (tv.own.owntv.core.sports.MatchAlertHost.requestNotificationPermission === askPermission) {
            tv.own.owntv.core.sports.MatchAlertHost.requestNotificationPermission = null
        }
        runCatching { unregisterReceiver(leftFromOwnPage) }
        super.onDestroy()
    }

    /** Back on screen at full size, so the window was tapped rather than closed. */
    override fun onResume() {
        super.onResume()
        if (StartGuard.tripped) return
        wasInPipWindow = false
        ownPageGone() // for a page that only covered part of this one, so nothing was stopped
    }

    override fun onStart() {
        super.onStart()
        if (StartGuard.tripped) return
        ownPageGone()
        // Back in the foreground: interval refreshes only; core throttles a quick in-and-out.
        lifecycleScope.launch { autoRefresh.check(includeStartup = false) }
        // Not before the relock check is done: what it found sealed must not come back first.
        relock.afterSealCheck {
            tuner.soundOnlyOffScreen = false
            if (droppedVideoForBackground) {
                droppedVideoForBackground = false
                engine.exitAudioOnly()
            }
            if (pausedForBackground) {
                pausedForBackground = false
                // Played and paused again from the card while away: it stays paused.
                if (session.userCommands == commandsAtPause && (tuner.hasStream || tuner.opening) && !engine.playRequested) engine.togglePlayPause()
            }
        }
    }

    /**
     * Nobody touches the screen during a film, and the phone's own timeout does not know that.
     *
     * Held on the window, by the activity, once — not by the composable that draws the picture. There
     * are three of those (Live TV's preview, the full screen player, the mini player) and they hand
     * the stream to one another: the arriving one would set the flag and the leaving one would then
     * clear it, which is exactly why the screen still went dark mid-film.
     */
    private fun keepScreenOnWhileThereIsAPicture() = lifecycleScope.launch {
        // Asked of whichever engine holds the stream, and re-asked when that changes. Read from mpv
        // alone, this stayed false for the whole of a live channel — so the screen dimmed and locked
        // in the middle of a match, exactly as it would while reading a page.
        // Buffering counts as playing: the screen timeout runs from the last touch, so letting go for a
        // one-second rebuffer deep into a film turned the screen off at once.
        tuner.activeEngine.flatMapLatest { playing ->
            combine(
                playing.isPlaying, playing.buffering, playing.error, playing.audioOnly, playing.audioOnlyMedia,
            ) { on, loading, failed, off, radio ->
                (on || loading) && failed == null && !off && !radio
            }
        }.distinctUntilChanged().collect { keep ->
            if (keep) {
                window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
            } else {
                window.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
            }
        }
    }

    private fun applyPipParams() {
        runCatching { setPictureInPictureParams(pipParams()) }
    }

    private fun pipParams(): PictureInPictureParams {
        val ctx = AppLocale.wrap(this, localeStore.currentTag.value)
        val playing = engine.playRequested
        val skip = pipSkip()
        val builder = PictureInPictureParams.Builder()
            // The picture's own shape, not a fixed 16:9. A 2.35:1 film in a 16:9 window is a small
            // picture with black bands above and below it, inside a window that is already tiny.
            // Clamped to what the platform accepts — it throws outside roughly 1:2.39 to 2.39:1 —
            // and expressed in thousandths, because Rational takes integers.
            .setAspectRatio(pipAspect())
            .setActions(
                listOfNotNull(
                    when (skip) {
                        PipSkip.SEEK -> pipAction(android.R.drawable.ic_media_rew, ctx.getString(R.string.player_skip_back), PIP_BACK)
                        PipSkip.CHANNEL -> pipAction(
                            android.R.drawable.ic_media_previous,
                            ctx.getString(R.string.player_previous_channel_in_list),
                            PIP_BACK,
                        )
                        PipSkip.NONE -> null
                    },
                    pipAction(
                        if (playing) android.R.drawable.ic_media_pause else android.R.drawable.ic_media_play,
                        ctx.getString(R.string.settings_remote_action_play_pause),
                        PIP_TOGGLE,
                    ),
                    when (skip) {
                        PipSkip.SEEK -> pipAction(android.R.drawable.ic_media_ff, ctx.getString(R.string.player_skip_forward), PIP_FORWARD)
                        PipSkip.CHANNEL -> pipAction(
                            android.R.drawable.ic_media_next,
                            ctx.getString(R.string.player_next_channel_in_list),
                            PIP_FORWARD,
                        )
                        PipSkip.NONE -> null
                    },
                ),
            )
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) builder.setAutoEnterEnabled(false)
        // Where the picture is right now, so the window grows out of it instead of the whole screen
        // cross-fading into a rectangle in the corner. Absent — nothing is drawing a picture — the
        // system falls back to that cross-fade, which is what always happened before.
        pip.videoBounds?.takeIf { !it.isEmpty }?.let { builder.setSourceRectHint(it) }
        return builder.build()
    }

    /**
     * The little window's shape: the picture's own, clamped to what the platform will accept.
     *
     * `setAspectRatio` throws outside roughly 1:2.39 … 2.39:1, and a provider is entirely capable of
     * reporting something absurd, so the value is bounded before it is handed over. Thousandths
     * because [Rational] takes two integers, and a thousandth is finer than any panel can show.
     */
    private fun pipAspect(): Rational {
        val aspect = (tuner.videoAspect ?: DEFAULT_ASPECT)
            .takeIf { it.isFinite() && it > 0f }
            ?.coerceIn(MIN_PIP_ASPECT, MAX_PIP_ASPECT)
            ?: DEFAULT_ASPECT
        return Rational((aspect * 1000).toInt(), 1000)
    }

    private fun pipAction(icon: Int, label: String, action: String): RemoteAction = RemoteAction(
        Icon.createWithResource(this, icon),
        label,
        label,
        PendingIntent.getBroadcast(
            this,
            action.hashCode(),
            Intent(ACTION_PIP).setPackage(packageName).putExtra(EXTRA_PIP_ACTION, action),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        ),
    )

    private fun askForNotifications() {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU) return
        val granted = ContextCompat.checkSelfPermission(this, Manifest.permission.POST_NOTIFICATIONS) ==
            PackageManager.PERMISSION_GRANTED
        if (!granted) notificationPermission.launch(Manifest.permission.POST_NOTIFICATIONS)
    }

    companion object {
        /** Set on the playback notification's own intent: "open the player, not wherever the app was". */
        const val EXTRA_OPEN_PLAYER = "open_player"

        /** Why the system says it closes its panels: these two mean another app is coming to the front. */
        private val LEFT_REASONS = setOf("homekey", "recentapps")

        private const val ACTION_PIP = "tv.own.owntv.mobile.PIP"
        private const val EXTRA_PIP_ACTION = "pip_action"
        private const val PIP_TOGGLE = "toggle"
        private const val PIP_BACK = "back"
        private const val PIP_FORWARD = "forward"

        /** Fixed, not the user's seek step: three buttons is all a PiP window has room for, and a
         *  window is not where anyone sets up a 90-second jump. */
        private const val PIP_SEEK_MS = 10_000L

        /** What a stream with no shape of its own yet gets, and what everything used to get. */
        private const val DEFAULT_ASPECT = 16f / 9f

        /**
         * The shapes a Picture-in-Picture window may take — deliberately INSIDE the platform's own
         * limits rather than on them.
         *
         * It rejects anything outside roughly 1:2.39 … 2.39:1. Clamping to exactly 1/2.39 and then
         * rounding down to thousandths produces 0.418, which is a hair *under* the limit and is
         * refused — and because entering the window is wrapped in `runCatching`, the refusal would
         * not crash: it would silently never open the window at all, which is worse than the fixed
         * 16:9 this replaced. A little margin costs nothing; no real stream sits on that edge.
         */
        private const val MIN_PIP_ASPECT = 0.43f
        private const val MAX_PIP_ASPECT = 2.35f
    }
}
