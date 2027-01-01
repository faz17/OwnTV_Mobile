package tv.own.owntv.mobile.ui.screens.live

import android.content.Context
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import okhttp3.OkHttpClient
import java.util.concurrent.TimeUnit
import tv.own.owntv.core.dispatcharr.DispatcharrApi
import tv.own.owntv.core.dispatcharr.DispatcharrChannelUrls
import tv.own.owntv.core.dispatcharr.DispatcharrXtreamChannelUrls
import tv.own.owntv.mobile.ui.screens.settings.DispatcharrConnectionStore
import kotlinx.coroutines.withContext
import tv.own.owntv.core.content.AdultCategoryClassifier
import tv.own.owntv.core.customize.CustomizationStore
import tv.own.owntv.core.customize.CustomizeKeys
import tv.own.owntv.core.content.listChannels
import tv.own.owntv.core.customize.sealsItemIn
import tv.own.owntv.core.customize.SectionCustomizations
import tv.own.owntv.core.database.dao.CategoryDao
import tv.own.owntv.core.database.dao.ChannelDao
import tv.own.owntv.core.database.dao.HistoryDao
import tv.own.owntv.core.database.dao.ProfileDao
import tv.own.owntv.core.database.dao.SourceDao
import tv.own.owntv.core.database.entity.ChannelEntity
import tv.own.owntv.core.database.entity.EpgProgrammeEntity
import tv.own.owntv.core.database.entity.WatchHistoryEntity
import tv.own.owntv.core.epg.displayLogoUrl
import tv.own.owntv.core.live.CatchupContinue
import tv.own.owntv.core.live.CatchupPlayback
import tv.own.owntv.core.live.EpgNowNext
import tv.own.owntv.core.live.LiveArchiveUrls
import tv.own.owntv.core.live.LiveEpgReader
import tv.own.owntv.core.live.LiveTimeshift
import tv.own.owntv.core.customize.railCategories
import tv.own.owntv.core.live.LiveKey
import tv.own.owntv.core.model.MediaType
import tv.own.owntv.core.player.AudioOnlyStore
import tv.own.owntv.core.player.ExternalPlayerLauncher
import tv.own.owntv.core.player.catchupPinKey
import tv.own.owntv.core.player.enginePinKey
import tv.own.owntv.core.repository.ActiveProfileSources
import tv.own.owntv.core.repository.activeProfileSources
import tv.own.owntv.core.settings.SettingsRepository
import tv.own.owntv.core.settings.SourceOverrides
import tv.own.owntv.core.stalker.ReconnectUrlProvider
import tv.own.owntv.core.stalker.StreamUrlResolver
import tv.own.owntv.mobile.cast.CastController
import tv.own.owntv.mobile.cast.CastHandoff
import tv.own.owntv.mobile.cast.CastRequest
import tv.own.owntv.mobile.cast.castAddress
import tv.own.owntv.mobile.R
import tv.own.owntv.mobile.playback.DataSaverGate
import tv.own.owntv.mobile.playback.OpeningEngine
import tv.own.owntv.mobile.playback.PlaybackService
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import tv.own.owntv.player.LiveProgramme
import tv.own.owntv.player.EnginePair
import tv.own.owntv.player.LiveTuneController
import tv.own.owntv.player.LivePreviewEngine
import tv.own.owntv.player.MediaMeta
import tv.own.owntv.player.PlaybackEngine
import tv.own.owntv.player.MpvPlaybackEngine
import tv.own.owntv.player.OwnTVPlayer
import tv.own.owntv.player.PlaybackSession

/**
 * What is playing, and everything a screen needs to ask about it.
 *
 * It outlives every screen deliberately. Live TV's preview, the fullscreen player and the docked
 * mini player are three views of **one** stream, and a user who leaves the channel screen while a
 * match is on has not asked for it to stop — so the tuning state cannot belong to a view model that
 * dies with its route. Only [stop] ends playback.
 *
 * Live rewind is core's [LiveTimeshift], the same class the television uses: this app supplies the
 * archive URL and the play call, exactly as `LiveViewModel` does there.
 */
@OptIn(ExperimentalCoroutinesApi::class)
class LiveTuner(
    private val context: Context,
    private val channelDao: ChannelDao,
    private val categoryDao: CategoryDao,
    private val customCategoryDao: tv.own.owntv.core.database.dao.CustomCategoryDao,
    private val historyDao: HistoryDao,
    private val profileDao: ProfileDao,
    private val sourceDao: SourceDao,
    private val settings: SettingsRepository,
    private val customize: CustomizationStore,
    private val streamUrlResolver: StreamUrlResolver,
    private val epgReader: LiveEpgReader,
    private val archiveUrls: LiveArchiveUrls,
    private val session: PlaybackSession,
    private val dataSaver: DataSaverGate,
    private val audioOnlyStore: AudioOnlyStore,
    private val cast: CastController,
    private val externalPlayerLauncher: ExternalPlayerLauncher,
    private val recordings: tv.own.owntv.core.recording.RecordingManager,
    /**
     * The second live engine. Live played on mpv and nothing else here, which is why the HUD's
     * engine button was hidden for live: there was no engine to swap to. This is the same
     * [LivePreviewEngine] the television runs live on, and the same one Multiview gives each tile.
     */
    private val exo: LivePreviewEngine,
    /** Per-channel "compatibility mode" pins — the same store, and the same meaning, as the television's. */
    private val forceMpvStore: tv.own.owntv.core.player.ForceMpvStore,
    val player: OwnTVPlayer,
    /** Lets core's background catalogue drain know a playlist is in use. */
    private val watchSession: tv.own.owntv.core.live.WatchSession,
    /** Keeps the preview off a one-stream playlist while a download is using it. */
    private val downloadWatchGuard: tv.own.owntv.core.download.DownloadWatchGuard,
) : CastHandoff {

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)


    // When Dispatcharr is configured, these actions create server jobs, not local files.
    private val dispatcharrStore = DispatcharrConnectionStore.get(context)
    private val dispatcharrHttp = OkHttpClient.Builder().callTimeout(15, TimeUnit.SECONDS).build()
    private var dispatcharrApiCache: DispatcharrApi? = null
    private var dispatcharrApiCacheOrigin: String? = null
    private var dispatcharrApiCacheKeyHash: Int? = null
    private val dvrMutex = Mutex()
    private val remoteRecordingIds = MutableStateFlow<Map<Long, Int>>(emptyMap())

    private val recordingBackend = settings.recordingBackend.stateIn(
        scope, SharingStarted.Eagerly, SettingsRepository.RecordingBackend.AUTO,
    )

    fun isServerDvrConfigured(): Boolean = when (recordingBackend.value) {
        SettingsRepository.RecordingBackend.LOCAL -> false
        SettingsRepository.RecordingBackend.DISPATCHARR -> true
        SettingsRepository.RecordingBackend.AUTO -> dispatcharrStore.connection.value != null
    }

    fun dispatcharrDvrApi(): DispatcharrApi? {
        val connection = dispatcharrStore.connection.value ?: run {
            dispatcharrApiCache = null
            dispatcharrApiCacheOrigin = null
            dispatcharrApiCacheKeyHash = null
            return null
        }
        if (dispatcharrApiCache == null ||
            dispatcharrApiCacheOrigin != connection.origin ||
            dispatcharrApiCacheKeyHash != connection.apiKey.hashCode()
        ) {
            dispatcharrApiCache = DispatcharrApi(dispatcharrHttp, connection.origin, connection.apiKey)
            dispatcharrApiCacheOrigin = connection.origin
            dispatcharrApiCacheKeyHash = connection.apiKey.hashCode()
        }
        return dispatcharrApiCache
    }
    private var manualSwitchJob: kotlinx.coroutines.Job? = null

    private fun cancelManualSourceSwitch() {
        manualSwitchJob?.cancel()
        manualSwitchJob = null
    }

    private fun isManualSwitchCurrent(channel: ChannelEntity): Boolean =
        loadedId == channel.id && _channel.value?.id == channel.id &&
            !_previewing.value && !_replaying.value && !timeshift.isRewound && !casting()

    private fun mayTryNextSource(error: Exception): Boolean {
        val code = (error as? DispatcharrApi.ApiFailure)?.statusCode
        return code != 401 && code != 403 && code != 429
    }

    /** The source picker starts a session; normal live viewing keeps the normal Core ladder. */
    suspend fun switchDispatcharrSource(
        channel: ChannelEntity,
        streamId: Int,
        waitForActive: Boolean = false,
    ) {
        val api = requireNotNull(dispatcharrDvrApi())
        val sources = api.sourceCatalogue(channel.streamUrl)
        val order = ManualSourceOrder(sources.streams.map { it.id }, streamId)
        if (waitForActive) {
            kotlinx.coroutines.withTimeout(12_000) {
                while (!isManualSwitchCurrent(channel) || !hasStream) {
                    if (loadedId != channel.id) throw java.io.IOException("Channel changed")
                    kotlinx.coroutines.delay(80)
                }
            }
        }
        check(isManualSwitchCurrent(channel))
        cancelManualSourceSwitch()
        val accepted = kotlinx.coroutines.CompletableDeferred<Unit>()
        val job = scope.launch {
            try {
                var first = true
                while (isManualSwitchCurrent(channel)) {
                    try {
                        switchAndRefresh(api, channel, order, waitForActive && first) {
                            accepted.complete(Unit)
                        }
                        break
                    } catch (cancelled: kotlinx.coroutines.CancellationException) {
                        throw cancelled
                    } catch (error: Exception) {
                        if (!mayTryNextSource(error) || !order.advance()) throw error
                    }
                    first = false
                }
                if (!accepted.isCompleted) throw java.io.IOException("Channel changed")
                monitorManualSource(api, channel, order)
            } catch (cancelled: kotlinx.coroutines.CancellationException) {
                accepted.completeExceptionally(cancelled)
                throw cancelled
            } catch (error: Exception) {
                if (!accepted.completeExceptionally(error) && isManualSwitchCurrent(channel)) {
                    android.widget.Toast.makeText(
                        context, R.string.dispatcharr_mobile_switch_failed, android.widget.Toast.LENGTH_SHORT,
                    ).show()
                }
                android.util.Log.w("OwnTV.MobileSwitch", "switch session ended: ${error.javaClass.simpleName}")
            }
        }
        manualSwitchJob = job
        try {
            accepted.await()
        } catch (cancelled: kotlinx.coroutines.CancellationException) {
            job.cancel()
            throw cancelled
        }
    }

    private suspend fun switchAndRefresh(
        api: DispatcharrApi,
        channel: ChannelEntity,
        order: ManualSourceOrder,
        waitForActive: Boolean = false,
        onAccepted: () -> Unit = {},
    ) {
        val started = android.os.SystemClock.elapsedRealtime()
        val target = order.current
        // sourceCatalogue validated the exact configured server. No redirects to an upstream.
        val path = java.net.URI(channel.streamUrl).path.orEmpty()
        val rawTs = path.endsWith(".ts", ignoreCase = true) || path.startsWith("/proxy/ts/stream/")
        val bridge = if (rawTs && hasStream) DispatcharrSwitchBridge(dispatcharrHttp, channel.streamUrl) else null
        try {
            val before = api.observedProxyStatus(channel.streamUrl)
            api.switch(channel.streamUrl, target, waitForActive)
            onAccepted()
            val ready = kotlinx.coroutines.withTimeoutOrNull(12_000) {
                while (isManualSwitchCurrent(channel)) {
                    val status = api.observedProxyStatus(channel.streamUrl)
                    if (status != null &&
                        (status.streamId == order.current || order.observeForward(status.streamId)) &&
                        status.readyAfter(before, order.current)) return@withTimeoutOrNull true
                    kotlinx.coroutines.delay(200)
                }
                false
            } == true
            if (!ready) throw DispatcharrApi.ApiFailure(DispatcharrApi.ApiStage.STATUS, null)
            check(isManualSwitchCurrent(channel))
            val bridgeReady = bridge != null &&
                (kotlinx.coroutines.withTimeoutOrNull(450) { bridge.ready.await() } == true) && bridge.isActive
            if (bridgeReady && currentEngine.isLiveContent && isManualSwitchCurrent(channel)) {
                // Use the ordinary channel tune, including its engine routing and recovery ladder.
                val source = withContext(Dispatchers.IO) { sourceDao.getById(channel.sourceId) }
                check(isManualSwitchCurrent(channel))
                live.launch { start(channel, source, forceRetune = true) }.join()
                check(isManualSwitchCurrent(channel))
                applyAudioOnlyDefault(channel)
                onAccepted()
                android.util.Log.i("OwnTV.MobileSwitch", "reload source=${order.current} elapsedMs=${android.os.SystemClock.elapsedRealtime() - started}")
                kotlinx.coroutines.delay(400)
                kotlinx.coroutines.withTimeoutOrNull(3500) {
                    while (isManualSwitchCurrent(channel) && !currentEngine.isPlaying.value) {
                        kotlinx.coroutines.delay(80)
                    }
                }
            } else {
                // A server can reject the second client. Keep the original connection in that case.
                onAccepted()
                android.util.Log.i("OwnTV.MobileSwitch", "in-place source=${order.current} elapsedMs=${android.os.SystemClock.elapsedRealtime() - started}")
            }
        } finally {
            bridge?.close()
        }
    }

    private suspend fun monitorManualSource(
        api: DispatcharrApi,
        channel: ChannelEntity,
        order: ManualSourceOrder,
    ) {
        var recentInterruption = 0L
        var repairAttempted = false
        while (isManualSwitchCurrent(channel) && currentEngine.isLiveContent) {
            kotlinx.coroutines.delay(750)
            if (!isManualSwitchCurrent(channel)) return
            val now = android.os.SystemClock.elapsedRealtime()
            // Let the native tune controller handle buffering and decoder/engine recovery.
            val failed = currentEngine.error.value != null
            if (failed || currentEngine.buffering.value) recentInterruption = now
            val observed = try {
                api.observedStreamId(channel.streamUrl)
            } catch (cancelled: kotlinx.coroutines.CancellationException) {
                throw cancelled
            } catch (error: Exception) {
                if (!mayTryNextSource(error)) throw error
                continue
            }
            if (!isManualSwitchCurrent(channel)) return
            if (observed == null) {
                recentInterruption = now
                continue
            }
            if (order.observeForward(observed)) {
                repairAttempted = false
                continue
            }
            val earlier = order.isEarlier(observed)
            if (earlier && (recentInterruption == 0L || now - recentInterruption > 15_000)) {
                // A healthy external manual change is not a local failure: do not fight it.
                return
            }
            if (earlier || failed) {
                if (!earlier || repairAttempted) {
                    if (!order.advance()) {
                        if (earlier) {
                            stop()
                            android.widget.Toast.makeText(context, R.string.dispatcharr_mobile_switch_failed, android.widget.Toast.LENGTH_SHORT).show()
                            return
                        }
                        continue
                    }
                }
                repairAttempted = true
                while (isManualSwitchCurrent(channel)) {
                    try {
                        switchAndRefresh(api, channel, order)
                        break
                    } catch (cancelled: kotlinx.coroutines.CancellationException) {
                        throw cancelled
                    } catch (error: Exception) {
                        if (!mayTryNextSource(error) || !order.advance()) throw error
                    }
                }
            } else if (observed == order.current && !failed) {
                repairAttempted = false
            }
        }
    }

    fun dispatcharrOrigin(): String? = dispatcharrStore.connection.value?.origin

    private fun serverRecorder(ch: ChannelEntity): DispatcharrApi? {
        val config = dispatcharrStore.connection.value ?: return null
        val matched = DispatcharrChannelUrls.parseForServer(ch.streamUrl, config.origin) != null ||
            DispatcharrXtreamChannelUrls.parseForServer(ch.streamUrl, config.origin) != null
        return if (matched) DispatcharrApi(dispatcharrHttp, config.origin, config.apiKey) else null
    }

    private fun serverRecorderOrFail(ch: ChannelEntity): DispatcharrApi =
        serverRecorder(ch) ?: throw IllegalArgumentException()

    private fun reportServerDvrFailure(error: Throwable) {
        val label = if (error is IllegalArgumentException) {
            R.string.dispatcharr_mobile_record_unsupported
        } else {
            R.string.dispatcharr_mobile_record_failed
        }
        android.widget.Toast.makeText(context, context.getString(label), android.widget.Toast.LENGTH_LONG).show()
    }

    private fun updateServerRecording(id: Long, serverId: Int?) {
        remoteRecordingIds.value = remoteRecordingIds.value.toMutableMap().apply {
            if (serverId == null) remove(id) else put(id, serverId)
        }
    }

    /** Also find server recordings started on the website or another device. */
    fun refreshServerRecording(ch: ChannelEntity) {
        if (!isServerDvrConfigured()) return
        scope.launch {
            runCatching {
                dvrMutex.withLock {
                    updateServerRecording(ch.id, serverRecorderOrFail(ch).activeServerRecording(ch.streamUrl))
                }
            }
        }
    }

    private suspend fun toggleServerRecording(ch: ChannelEntity, programme: tv.own.owntv.core.parser.XtEpgEntry?) {
        dvrMutex.withLock {
            val api = serverRecorderOrFail(ch)
            val existing = api.activeServerRecording(ch.streamUrl)
            if (existing != null) {
                api.stopServerRecording(existing)
                updateServerRecording(ch.id, null)
                return@withLock
            }
            val now = System.currentTimeMillis()
            val stopAt = programme?.stopMs?.takeIf { it > now }
                ?: (now + tv.own.owntv.core.recording.RecordingSchedule.NO_GUIDE_RUNTIME_MINUTES * 60_000L)
            updateServerRecording(ch.id, api.scheduleServerRecording(ch.streamUrl, now, stopAt))
        }
    }

    // --- "Record what I'm watching" --------------------------------------------------------------


    /**
     * Start or stop recording the channel on screen, from its start time of *now*.
     *
     * **This fetches the channel itself rather than copying the open stream, and that is deliberate.**
     * The original design tapped mpv's `stream-record`, which costs no second connection — but that
     * copies bytes as they pass through mpv's stream layer, and an HLS channel never puts them there:
     * FFmpeg's `hls` demuxer opens each segment on its own. mpv accepted the instruction and wrote
     * nothing, every time, on every HLS channel — which on a normal IPTV playlist is all of them.
     *
     * So it goes through the same engine as a scheduled recording, and inherits its behaviour: it
     * costs one of the playlist's connections, it **keeps running** when the channel is changed or
     * the player is left, and Downloads → Live TV can stop it. The connection is why
     * `canRecordOn` is asked first — a refusal is a sentence, not a failed recording.
     */
    fun togglePlayerRecording() {
        scope.launch {
            val playing = channel.value ?: return@launch
            if (isServerDvrConfigured()) {
                runCatching { toggleServerRecording(playing, _nowNext.value?.now) }
                    .onFailure(::reportServerDvrFailure)
                return@launch
            }
            val open = playerRecording.value
            if (open != null) {
                recordings.stop(open)
                return@launch
            }
            val ch = channel.value ?: return@launch
            val pid = settings.activeProfileId.first().takeIf { it >= 0 } ?: return@launch
            startRecordingNow(ch, pid, _nowNext.value?.now)
        }
    }

    /**
     * Record [channel] from now, whether or not it is the one on screen — the long-press entry in the
     * channel list. A channel the provider publishes no guide for never appears in the guide, so this
     * is the only way to record it at all.
     */
    fun recordNow(ch: tv.own.owntv.core.database.entity.ChannelEntity) {
        scope.launch {
            if (isServerDvrConfigured()) {
                runCatching { toggleServerRecording(ch, if (ch.id == channel.value?.id) _nowNext.value?.now else null) }
                    .onFailure(::reportServerDvrFailure)
                return@launch
            }
            val pid = settings.activeProfileId.first().takeIf { it >= 0 } ?: return@launch
            startRecordingNow(ch, pid, if (ch.id == channel.value?.id) _nowNext.value?.now else null)
        }
    }

    /** Channels with a recording running right now, so their menu offers Stop instead of Record. */
    val recordingChannelIds: StateFlow<Set<Long>> = combine(
        recordings.observeRunning().map { rows -> rows.mapTo(HashSet()) { it.channelId } },
        remoteRecordingIds,
    ) { local, remote -> local + remote.keys }
        .stateIn(scope, SharingStarted.WhileSubscribed(5_000), emptySet())

    /** Stop the running recording(s) of this channel, keeping what was captured. */
    fun stopRecordingOn(ch: tv.own.owntv.core.database.entity.ChannelEntity) {
        scope.launch {
            if (isServerDvrConfigured()) {
                runCatching {
                    dvrMutex.withLock {
                        val api = serverRecorderOrFail(ch)
                        val existing = api.activeServerRecording(ch.streamUrl) ?: remoteRecordingIds.value[ch.id]
                        if (existing != null) api.stopServerRecording(existing)
                        updateServerRecording(ch.id, null)
                    }
                }.onFailure(::reportServerDvrFailure)
                return@launch
            }
            recordings.observeRunning().first().filter { it.channelId == ch.id }.forEach { recordings.stop(it) }
        }
    }

    /** What already claims this channel's playlist over the window — the clash the sheet warns about. */
    suspend fun recordingClashes(
        ch: tv.own.owntv.core.database.entity.ChannelEntity,
        startMs: Long,
        stopMs: Long,
    ): List<tv.own.owntv.core.database.entity.RecordingEntity> {
        if (isServerDvrConfigured()) return emptyList()
        val window = tv.own.owntv.core.recording.RecordingSchedule.manualWindow(startMs, stopMs, System.currentTimeMillis())
            ?: return emptyList()
        return recordings.clashesWith(ch.sourceId, window.first, window.last)
    }

    /** Record [ch] between two picked times (#2); [onScheduled] gets the start once it is saved. */
    fun scheduleRecording(
        ch: tv.own.owntv.core.database.entity.ChannelEntity,
        startMs: Long,
        stopMs: Long,
        onScheduled: (Long) -> Unit,
    ) {
        scope.launch {
            if (isServerDvrConfigured()) {
                runCatching {
                    dvrMutex.withLock {
                        serverRecorderOrFail(ch).scheduleServerRecording(ch.streamUrl, startMs, stopMs)
                    }
                }.onSuccess { onScheduled(startMs) }
                    .onFailure(::reportServerDvrFailure)
                return@launch
            }
            val pid = settings.activeProfileId.first().takeIf { it >= 0 } ?: return@launch
            recordings.scheduleManual(pid, ch, startMs, stopMs)?.let { onScheduled(it.programmeStartMs) }
        }
    }

    private suspend fun startRecordingNow(
        ch: tv.own.owntv.core.database.entity.ChannelEntity,
        profileId: Long,
        programme: tv.own.owntv.core.parser.XtEpgEntry?,
    ): tv.own.owntv.core.database.entity.RecordingEntity? {
        if (recordings.canRecordOn(ch.sourceId) !is tv.own.owntv.core.live.StreamGrant.Allowed) return null
        val startMs = System.currentTimeMillis()
        // Start now: the programme is already under way and a live edge cannot be rewound, so the
        // pre-roll has nothing to reach back to. The end is the programme's own, padding included.
        val stopMs = programme
            ?.let { recordings.windowFor(it.startMs, it.stopMs).last }
            ?.takeIf { it > startMs }
            ?: (startMs + tv.own.owntv.core.recording.RecordingSchedule.NO_GUIDE_RUNTIME_MINUTES * 60_000L)
        return recordings.schedule(
            tv.own.owntv.core.database.entity.RecordingEntity(
                profileId = profileId,
                sourceId = ch.sourceId,
                channelId = ch.id,
                channelName = ch.name,
                channelIconUrl = ch.logoUrl,
                epgChannelId = ch.epgChannelId,
                streamUrl = ch.streamUrl,
                httpHeaders = ch.httpHeaders,
                title = programme?.title ?: ch.name,
                description = programme?.description,
                programmeStartMs = programme?.startMs ?: startMs,
                programmeStopMs = programme?.stopMs ?: stopMs,
                startMs = startMs,
                stopMs = stopMs,
            ),
        )
    }

    /**
     * The engine as the rest of the system sees it. Published to [session] whenever a stream starts,
     * withdrawn in [stop] — this class is the only thing that knows whether anything is playing at
     * all, so it is the only thing that can answer a call, a headphone unplug or a lockscreen button
     * correctly.
     */
    private val engine by lazy { MpvPlaybackEngine(player) }

    // --- Which engine is playing live -------------------------------------------------------

    /**
     * Routing, the fallback ladder, the handovers and the give-up alarm — core's, the same code the
     * television runs, so a fix to either reaches both. What stays here is the phone's own: which
     * channel is on screen, casting, sound-only, history and the media session.
     */
    private val live = LiveTuneController(
        scope = scope,
        engines = EnginePair(exo, player),
        host = LiveTuneController.CoreHost(
            context = context,
            settings = settings,
            sourceDao = sourceDao,
            resolver = streamUrlResolver,
            forceMpvStore = forceMpvStore,
            engineStarted = { publishToSystem() },
            downloadHolds = downloadWatchGuard::holdsOnlyStream,
        ),
    )

    /**
     * Whether live is on ExoPlayer right now — false means mpv, and false is also every VOD case.
     *
     * The HUD reads this to decide which surface to show and which way its engine button flips. It is
     * the *actual* engine rather than the pin, because an automatic handover to mpv leaves a channel
     * running on mpv while still unpinned, and a button keyed off the pin would then do nothing.
     */
    val liveOnExo: StateFlow<Boolean> = live.liveOnExo

    /** The live ExoPlayer engine, for the surface the player screen has to give it. */
    val exoEngine: LivePreviewEngine get() = exo

    /**
     * Whichever engine the HUD should be reading and driving.
     *
     * Both are a [PlaybackEngine], so nothing above this has to know which one it has — the same
     * arrangement the television uses, and the reason the phone's HUD needed no second set of
     * controls.
     */
    val activeEngine: StateFlow<PlaybackEngine> = liveOnExo
        .map { onExo -> if (onExo) exo else engine }
        .stateIn(scope, SharingStarted.Eagerly, engine)

    /**
     * The same answer as [activeEngine], read straight from the flag instead of from the flow
     * derived off it.
     *
     * **Not the same thing as `activeEngine.value`, and the difference matters.** `stateIn` republishes
     * on its own coroutine, so between the engine flag changing and that coroutine running, the flow
     * still holds the engine that was playing a moment ago. Everything in this class acts immediately
     * after starting an engine — the sound-only default is applied on the very next line — and would
     * otherwise be talking to the one just stopped. The flow stays, because a composable has to be
     * able to *observe* the change; a caller that only needs the answer now uses this.
     */
    val currentEngine: PlaybackEngine get() = if (liveOnExo.value) exo else engine

    /**
     * Whether anything is playing at all, asked of whichever engine would be holding it.
     *
     * `player.hasActiveStream` answers for mpv alone, and live opens on ExoPlayer by default — so
     * every lifecycle decision built on it was told "nothing is playing" for the whole of a live
     * channel: the screen was allowed to sleep, Picture-in-Picture never opened, and the
     * background-playback rules never ran. mpv still answers for a film, a download, a recording and
     * a channel pinned to compatibility mode, because those genuinely are its streams.
     */
    val hasStream: Boolean
        get() = if (liveOnExo.value) exo.currentUrl != null else player.hasActiveStream

    /** A channel is being opened and no engine has its stream yet; Play and Pause already count for it. */
    val opening: Boolean get() = live.opening

    /** [opening] as it changes, for the player's waiting ring. */
    val waitingForEngine: StateFlow<Boolean> = live.waitingForEngine

    /**
     * The shape of the picture, from whichever engine is drawing it, or null before one is known.
     *
     * Only the Picture-in-Picture window needs it out here — a 2.35:1 film given the fixed 16:9 the
     * window used to ask for is a small picture with a black band above and below it, in a window
     * that is already tiny. [tv.own.owntv.mobile.ui.player.VideoStage] resolves the same two engines
     * for the same reason.
     */
    val videoAspect: Float?
        get() = if (liveOnExo.value) exo.videoAspect.value else player.videoAspect.value

    /**
     * Hand the stream to the system: the session takes the lockscreen and the audio focus, the
     * foreground service keeps the process alive once the app leaves the screen. Both are idempotent,
     * so every `play()` call can go through here.
     */
    private fun publishToSystem() {
        _opening.value = null
        // Whichever engine actually holds the stream: a session published for the idle one would
        // answer the lockscreen and the headphone button for something that is not playing.
        session.attach(if (liveOnExo.value) exo else engine)
        PlaybackService.start(context)
    }

    private val _opening = MutableStateFlow<OpeningEngine?>(null)

    /** The Multiview tile with the sound, while a grid is up. */
    private val _multiviewSound = MutableStateFlow<PlaybackEngine?>(null)

    /** A tile as the media card sees it: its picture stays the grid's business, so the card offers no "Sound only". */
    private class TileOnCard(tile: PlaybackEngine) : PlaybackEngine by tile {
        override val audioOnly: StateFlow<Boolean> = MutableStateFlow(true)
        override fun enterAudioOnly() = Unit
        override fun exitAudioOnly() = Unit
    }

    /** The channel being opened came over nothing, or over a preview, which has no media card. */
    private var openingOverNothing = false

    /**
     * What the notification shows and drives: the channel being opened from the moment it is, then
     * [activeEngine]. See [OpeningEngine].
     */
    val sessionEngine: StateFlow<PlaybackEngine> =
        combine(_opening, _multiviewSound, activeEngine) { opening, tile, active -> opening ?: tile ?: active }
            .stateIn(scope, SharingStarted.Eagerly, engine)

    /** [sessionEngine] right now (see [currentEngine] for why the flow is not enough). */
    val currentSessionEngine: PlaybackEngine get() = _opening.value ?: _multiviewSound.value ?: currentEngine

    /** [multiviewSound] was told of a grid, and it has not closed since. */
    private var multiviewUp = false

    /**
     * Multiview is up and [tile] has its sound (null: no tile has any). The session, and with it a call, the
     * headphones, another app's sound and the media card, then belongs to that tile as it does to a single
     * channel. Pausing it leaves the muted tiles playing.
     */
    fun multiviewSound(tile: PlaybackEngine?) {
        multiviewUp = true
        _multiviewSound.value = tile?.let(::TileOnCard)
        session.attach(_multiviewSound.value ?: currentEngine)
    }

    /** Puts the open grid away, its streams with it; null while there is none. The player screen sets it. */
    var closeMultiview by mutableStateOf<(() -> Unit)?>(null)

    /** The grid is gone. Call it before anything else is tuned; after [stop] there is nothing left to do. */
    fun multiviewClosed() {
        if (!multiviewUp) return
        multiviewUp = false
        _multiviewSound.value = null
        session.attach(currentEngine)
    }

    /** Put a channel being opened on the media card, while the app may still start its service. */
    private fun publishOpening(channel: ChannelEntity, subtitle: String? = null, live: Boolean = true) {
        if (_opening.value == null) openingOverNothing = !session.active.value
        val opening = OpeningEngine(
            currentEngine,
            MediaMeta(title = channel.name, subtitle = subtitle, logoUrl = channel.displayLogoUrl),
            isLiveContent = live,
        )
        _opening.value = opening
        session.attach(opening)
        PlaybackService.start(context)
    }

    /** The channel on the card did not open: the card goes back to what is still playing, or goes. */
    private fun withdrawOpening() {
        if (_opening.value == null) return
        _opening.value = null
        if (openingOverNothing) {
            session.attach(null)
            PlaybackService.stop(context)
        } else {
            session.attach(currentEngine)
        }
    }

    private val ctx: StateFlow<ActiveProfileSources> = activeProfileSources(settings, sourceDao)
        .stateIn(scope, SharingStarted.Eagerly, ActiveProfileSources(-1L, emptyList()))

    /** The profile's Live TV customizations, with the categories a lock keeps shut counted as hidden. */
    private val custom: StateFlow<SectionCustomizations> = ctx
        .flatMapLatest { c ->
            if (c.profileId < 0) flowOf(SectionCustomizations())
            else customize.observeVisible(c.profileId, MediaType.LIVE)
        }
        .stateIn(scope, SharingStarted.Eagerly, SectionCustomizations())

    /** Whether the profile may watch a channel of [categoryId]: not an adult one on a kids profile, nor a locked one the PIN has not opened. */
    private suspend fun allows(profileId: Long, categoryId: Long?): Boolean =
        AdultCategoryClassifier.allows(profileId, categoryId, profileDao, categoryDao) && !customize.sealsCategory(profileId, categoryId)

    /** What is on now for [channels] with the profile's own EPG matches and shifts — the player's channel list. */
    suspend fun nowProgrammes(channels: List<ChannelEntity>): Map<Long, tv.own.owntv.core.parser.XtEpgEntry> =
        epgReader.nowProgrammesFor(channels, custom.value, settings.epgOffsetMinutes.first())

    private val _channel = MutableStateFlow<ChannelEntity?>(null)

    /** The channel on screen, with the user's own name for it. */
    val channel: StateFlow<ChannelEntity?> = _channel

    /** The channel watched before the one on screen; null hides the player's "previous channel". */
    val previousChannel: StateFlow<ChannelEntity?> = combine(live.previousChannel, ctx) { p, c ->
        p?.takeIf { it.sourceId in c.sourceIds }
    // UI-only (the player's back button), so it sleeps with the screen. ctx/custom/activeEngine
    // below stay Eagerly on purpose: background entry points (headset/media-session buttons,
    // failover hops) read their .value with no UI subscribed.
    }.stateIn(scope, SharingStarted.WhileSubscribed(5_000), null)

    /**
     * Go back to [previousChannel] — the player's button, and "previous" from a headset or the media
     * notification. Only from a playlist this profile has active; [tune] re-reads it by id (a sync may
     * have removed it) and [open] applies the adult filter. A deliberate pick, so it opens at once.
     */
    fun tunePrevious() {
        val previous = live.previousChannel.value ?: return
        if (previous.sourceId !in ctx.value.sourceIds) return
        tune(previous.id)
    }

    init {
        // Over a grid neither has a channel to change: it would open one behind the tiles.
        session.livePrevious = { if (!multiviewUp) tunePrevious() }
        session.liveNext = { if (!multiviewUp) step(1) }
    }

    init {
        // Tell core which playlist is on screen, so its background catalogue drain steps aside.
        //
        // Driven from the tuner, not from PlayerScreen: on a phone a channel starts playing from the
        // Live list and the full player composable is not mounted yet, so a hook there never fired —
        // measured on a single-connection portal, where the drain held the only stream and the
        // picture never arrived. The tuner owns playback whichever screen is showing.
        scope.launch {
            var held: Long? = null
            channel.collect { ch ->
                val next = ch?.sourceId
                if (next != held) {
                    held?.let { watchSession.close(it) }
                    next?.let { watchSession.open(it) }
                    held = next
                }
            }
        }
    }


    /**
     * The recording running on the channel on screen, or null.
     *
     * **Read from the table rather than held here.** It used to be a field set by the button, which
     * meant the player only knew about a recording *it* had started: one begun from the channel
     * list's long-press left the button saying "Record" while the channel was already recording, and
     * pressing it again would have started a second one. A recording no longer belongs to the
     * playing stream — it outlives it — so the honest question is "is this channel being recorded?",
     * and only the table can answer that.
     */
    val playerRecording: StateFlow<tv.own.owntv.core.database.entity.RecordingEntity?> =
        settings.activeProfileId
            .flatMapLatest { pid ->
                if (pid < 0) flowOf(emptyList()) else recordings.observe(pid)
            }
            .combine(channel) { rows, ch ->
                rows.firstOrNull {
                    it.channelId == ch?.id &&
                        it.status == tv.own.owntv.core.model.RecordingStatus.RECORDING
                }
            }
            .stateIn(scope, SharingStarted.WhileSubscribed(5_000), null)

    private val _nowNext = MutableStateFlow<EpgNowNext?>(null)
    // Recordings still need the broadcast guide while the player shows an archive.
    private val lastCatchup = MutableStateFlow<EpgProgrammeEntity?>(null)
    val nowNext: StateFlow<EpgNowNext?> = combine(_nowNext, lastCatchup) { live, replay -> playingGuide(live, replay) }
        .stateIn(scope, SharingStarted.Eagerly, null)

    /** The channel [nowNext] was read for, as stored (not renamed), so the minute re-read asks the same. */
    private var nowNextChannel: ChannelEntity? = null

    private suspend fun loadNowNext(channel: ChannelEntity) {
        nowNextChannel = channel
        _nowNext.value = epgReader.nowNext(channel, custom.value, settings.epgOffsetMinutes.first())
    }

    init {
        // The LIVE NOW / NEXT card follows the clock: re-read on each minute boundary, since programmes
        // change on the minute. The reader answers from its cache until the programme on air has ended.
        scope.launch {
            while (true) {
                kotlinx.coroutines.delay(60_000L - System.currentTimeMillis() % 60_000L)
                val ch = nowNextChannel?.takeIf { it.id == _channel.value?.id } ?: continue
                val fresh = runCatching { epgReader.nowNext(ch, custom.value, settings.epgOffsetMinutes.first()) }.getOrNull()
                // A tune during the read owns the card now.
                if (nowNextChannel === ch && _channel.value?.id == ch.id) _nowNext.value = fresh
            }
        }
    }

    private val _replaying = MutableStateFlow(false)

    /**
     * True only while a *chosen* archive programme is playing — the one thing on this tuner that has
     * an end and therefore a seek bar.
     *
     * The player cannot be asked this. A live stream's duration is whatever the provider's rolling
     * window happens to report, which for plenty of them is a plausible-looking twenty-five hours, so
     * deciding live-ness from the duration classed real channels as recordings and hid the entire
     * live panel. This tuner is the thing that knows: it started the stream, and it knew which kind
     * it was asking for.
     *
     * A rewind into the archive from the live edge is deliberately **not** a replay — that is still
     * the channel, just behind, and it keeps the live bar and the way back to now.
     */
    val replaying: StateFlow<Boolean> = _replaying

    /** What plays is a past programme or a rewound channel, which only this app's player holds. */
    val playsPast: Boolean get() = _replaying.value || (offsetSec.value ?: 0) > 0

    private val _timelineProgrammes = MutableStateFlow<List<LiveProgramme>>(emptyList())

    /**
     * The playing channel's guide window, for the player's live timeline: these become the programme
     * boundary ticks on the bar and the name the scrub bubble reads out. Loaded once per channel —
     * scrubbing must never re-query the guide, the whole window is already here.
     */
    val timelineProgrammes: StateFlow<List<LiveProgramme>> = _timelineProgrammes

    private val _siblings = MutableStateFlow<List<ChannelEntity>>(emptyList())

    /** The other channels of the same folder — the Channels tab, and the swipe-up overlay. */
    val siblings: StateFlow<List<ChannelEntity>> = _siblings

    private val timeshift = LiveTimeshift(
        scope = scope,
        playback = object : LiveTimeshift.Playback {
            override val positionMs: Long get() = player.position.value
            override val hasError: Boolean get() = player.error.value != null
            override val hasActiveStream: Boolean get() = player.hasActiveStream
        },
        loadArchive = ::loadArchiveStream,
        onLiveEdge = { goToLive() },
        // A channel without catch-up rewinds into its own saved copy.
        local = live.localRewind,
    )

    /** The user came back to a channel whose copy was kept: where they were, for "Resume from
     *  buffer / Go live". Null when there is nothing to offer. */
    val timeshiftResumeAt: StateFlow<Long?> = live.localTimeshift.map { it?.resumeAtWallMs }
        // UI-only (the resume offer); sleeps with the screen.
        .stateIn(scope, SharingStarted.WhileSubscribed(5_000), null)

    fun resumeTimeshift() {
        val at = timeshiftResumeAt.value ?: return
        live.dismissResumeOffer()
        live.seekTimeshift(at)
    }

    fun dismissTimeshiftResume() = live.dismissResumeOffer()

    /** The wall-clock holes in the saved copy on screen, for the live bar. */
    fun timeshiftGaps(): List<LongRange> = live.localGaps()

    /** The channel on screen is playing from its saved copy, so it can be rewound. */
    val hasLocalCopy: StateFlow<Boolean> = live.localTimeshift.map { it != null }
        // Read by the engine-flip button and the live bar, both on screen together with this flow.
        .stateIn(scope, SharingStarted.WhileSubscribed(5_000), false)

    /** Seconds behind the live edge; null at the edge — what the red bar and the pill read. */
    val offsetSec: StateFlow<Int?> = timeshift.offsetSec

    /** The wall-clock instant actually on screen while an archive plays. */
    val watchingWallMs: StateFlow<Long?> = timeshift.watchingWallMs

    private var loadedId: Long? = null

    init {
        // A rewind's piece of the archive is over: core opens the next one, or goes live close to now.
        player.onRewindEnded = { timeshift.onArchiveEnded() }
        // Preview sound applies to the pane already playing, as on the television.
        scope.launch { settings.livePreviewAudio.collect { on -> if (_previewing.value) exo.setMuted(!on) } }
        scope.launch { player.archiveEnded.collect { continueAfterCatchup() } }
        scope.launch { player.archiveStalled.collect { liveAfterStall() } }
    }

    /**
     * The archive on screen stopped arriving (`archiveStalled`). A replay of a programme still on air,
     * or a rewind close to now, goes live instead of freezing — the television's rule, from core's
     * [CatchupContinue.liveAfterStall]; anything else stays with the player's own recovery.
     */
    private fun liveAfterStall() {
        val programmeStop = if (_replaying.value) lastCatchup.value?.stopMs else null
        val rewound = timeshift.offsetSec.value != null
        if (programmeStop == null && !rewound) return
        val watching = if (rewound) timeshift.watchingWallMs.value else null
        if (CatchupContinue.liveAfterStall(programmeStop, watching, System.currentTimeMillis())) goToLive()
    }

    /**
     * A replayed programme played to its end with "Auto-play next" on (the player only raises
     * `archiveEnded` then). Carry on down the guide instead of leaving a black screen — the
     * television's rule, from core's [CatchupContinue]: the next programme if it has finished airing,
     * the live stream if it is on air now, otherwise stop.
     *
     * Guarded on [replaying]: a rewind that ends asks `onRewindEnded` first, and stops for good when
     * that has nothing more to open.
     */
    private fun continueAfterCatchup() {
        if (!_replaying.value) return
        val ch = _channel.value ?: return
        val ended = lastCatchup.value ?: return
        scope.launch {
            val next = epgReader.programmeAfter(
                ch, ended.stopMs, custom.value, settings.epgOffsetMinutes.first(), ctx.value.sourceIds,
            )
            when (CatchupContinue.decide(next?.startMs, next?.stopMs, System.currentTimeMillis())) {
                is CatchupContinue.Next.Programme -> next?.let { playCatchup(it, ch) }
                CatchupContinue.Next.Live -> live.launch { open(ch) }
                CatchupContinue.Next.Stop -> Unit
            }
        }
    }

    /** Open [channelId]: read the row, start it, and fill the guide and the channel list around it. */
    fun tune(channelId: Long) {
        // A reminder's channel would otherwise play unseen behind the tiles.
        closeMultiview?.let { close -> close(); multiviewClosed() }
        // `hasStream`, not mpv's own: on live-on-ExoPlayer mpv always answers "nothing here", so
        // re-opening the channel you are already watching tore the stream down and rebuilt it —
        // a reconnection and a second of black for a screen you had just come back to.
        if (loadedId == channelId && hasStream) return
        cancelManualSourceSwitch()
        loadedId = channelId
        // One tune in flight: a newer pick, or a catch-up, cancels this one wherever it has got to.
        live.launch {
            val channel = withContext(Dispatchers.IO) { channelDao.getById(channelId) } ?: return@launch
            open(channel)
            loadSiblings(channel)
        }
    }

    private val _previewing = MutableStateFlow(false)

    /**
     * Live TV's pane is playing the channel as the television's preview: ExoPlayer only, muted unless
     * Settings › Live TV › Preview sound is on, and **not** watched — no History, no "previous channel",
     * no media session — until [promote] opens it full screen. A glance is not a view.
     */
    val previewing: StateFlow<Boolean> = _previewing

    init {
        // A lock just closed (the relock on leaving the app, a profile change): the channel list was
        // filled while it was open, and Channel +/- would otherwise land on a channel that refuses to tune.
        scope.launch {
            custom.map { it.sealedCategoryIds }.distinctUntilChanged().collect { sealed ->
                if (sealed.isNotEmpty() && _siblings.value.any { it.categoryId in sealed }) {
                    _siblings.value = _siblings.value.filterNot { it.categoryId in sealed }
                }
                // The previewed channel's category was just locked: its picture and its programme go.
                if (sealed.isNotEmpty() && _previewing.value && _channel.value?.categoryId?.let(sealed::contains) == true) stop()
            }
        }
    }

    /** The channel row the preview is playing, unrenamed, for [promote]. */
    private var previewChannel: ChannelEntity? = null

    /** Play [channelId] in Live TV's preview pane (see [previewing]). */
    fun preview(channelId: Long) {
        // Casting: the television plays what is picked, as before — a silent preview belongs to the phone.
        if (cast.deviceName.value != null) return tune(channelId)
        if (loadedId == channelId) return
        cancelManualSourceSwitch()
        // A channel opened full screen and brought back to the pane is a real tune; a tap on another
        // row leaves it, as on the television.
        if (!_previewing.value && loadedId != null) stop()
        loadedId = channelId
        live.launch {
            val channel = withContext(Dispatchers.IO) { channelDao.getById(channelId) } ?: return@launch
            val pid = ctx.value.profileId.takeIf { it >= 0 }
            if (pid == null || !dataSaver.allowsStreaming() ||
                !allows(pid, channel.categoryId)
            ) {
                loadedId = _channel.value?.id
                return@launch
            }
            previewChannel = channel
            _previewing.value = true
            _channel.value = renamed(channel)
            live.preview(channel, muted = !settings.livePreviewAudio.first())
            loadNowNext(channel)
            loadSiblings(channel)
        }
    }

    /** Open the previewed channel full screen: core unmutes the stream already playing, and it is watched from here. */
    fun promote() {
        val channel = previewChannel?.takeIf { _previewing.value } ?: return
        _previewing.value = false
        previewChannel = null
        live.expectPromotion(channel)
        live.launch { open(channel) }
    }

    /**
     * Make [channel] the current one **without playing it**, for a tap that is about to open
     * Multiview instead of the player.
     *
     * [switchTo] starts a stream, and the grid opens by stopping it again a fraction of a second
     * later — a race the stop lost: the engine was still loading when it was told to stop, carried
     * on, and played underneath the grid. That was the phone's doubled sound, named in a log as an
     * engine the pool had never built. Nothing should be started that is about to be stopped.
     */
    fun selectWithoutPlaying(channel: ChannelEntity) {
        cancelManualSourceSwitch()
        loadedId = channel.id
        _channel.value = custom.value.itemNames[CustomizeKeys.channel(channel)]
            ?.let { channel.copy(name = it) } ?: channel
    }

    /** Settings › External player › Live TV; null until read. */
    private val externalLive: StateFlow<Boolean?> = settings.externalPlayerLive
        .stateIn(scope, SharingStarted.Eagerly, null)

    /**
     * Every way to watch a channel full screen asks here first. With "External player" on for Live TV the
     * channel goes to that app and the player page is never opened ([outside] runs once it has started), as
     * on the television. Otherwise [inApp] runs, at once when the setting is known to be off. A protected
     * channel always plays here: no intent carries a licence. The preview, and a change of channel inside
     * this app's own player, stay in the app.
     */
    fun unlessExternal(channelId: Long, outside: () -> Unit = {}, inApp: () -> Unit) {
        if (externalLive.value == false) return inApp()
        scope.launch {
            val channel = if (settings.externalPlayerLive.first()) {
                withContext(Dispatchers.IO) { channelDao.getById(channelId) }?.takeIf { it.drmConfig == null }
            } else null
            if (channel == null) inApp() else if (sendToExternalPlayer(channel)) outside()
        }
    }

    /** Hand the channel to VLC, MX Player or whatever else is installed — the long-press action. */
    fun playExternal(channel: ChannelEntity) {
        scope.launch { sendToExternalPlayer(channel) }
    }

    /** Stalker channels store a portal command rather than a URL, so it is resolved first: an external app
     *  cannot mint one. True when another app has opened. */
    private suspend fun sendToExternalPlayer(channel: ChannelEntity): Boolean {
        val pid = ctx.value.profileId.takeIf { it >= 0 } ?: return false
        if (!allows(pid, channel.categoryId)) return false
        val source = withContext(Dispatchers.IO) { sourceDao.getById(channel.sourceId) }
        val url = if (streamUrlResolver.needsResolve(source)) {
            runCatching { streamUrlResolver.resolve(source!!, channel.streamUrl) }.getOrNull()
        } else {
            channel.streamUrl
        }
        if (url == null) {
            android.widget.Toast.makeText(context, R.string.player_external_could_not_open, android.widget.Toast.LENGTH_SHORT).show()
            return false
        }
        val opened = externalPlayerLauncher.launch(
            url = url,
            title = renamed(channel).name,
            userAgent = source?.userAgent,
            httpHeaders = SourceOverrides.headersWithReferer(channel.httpHeaders, source),
        )
        if (!opened) return false
        // A channel playing here would hold the one connection many playlists allow.
        if (_channel.value != null) stop()
        recordHistory(pid, channel.id)
        return true
    }

    /** Switch to another channel without leaving the screen — the Channels tab and the overlay. */
    fun switchTo(channel: ChannelEntity) {
        if (channel.id == loadedId) return
        cancelManualSourceSwitch()
        loadedId = channel.id
        live.launch { open(channel) }
    }

    /**
     * The next (+1) or previous (−1) channel of the same folder, wrapping at both ends — Channel +/−
     * from the Picture-in-Picture window, where there is no room for a list.
     *
     * The stream opens once the user stops pressing, [ZAP_TUNE_DELAY_MS] later, and the next press
     * cancels it — the television's rule. Every press used to open a stream, and a one-session Xtream
     * panel answers a burst of opens by locking the account for two minutes (HTTP 458).
     */
    fun step(delta: Int) {
        val list = _siblings.value
        if (list.size < 2) return
        val index = list.indexOfFirst { it.id == loadedId }
        if (index < 0) return
        val target = list[(index + delta).mod(list.size)]
        if (target.id == loadedId) return
        cancelManualSourceSwitch()
        loadedId = target.id
        live.launch {
            kotlinx.coroutines.delay(ZAP_TUNE_DELAY_MS)
            open(target)
        }
    }

    /**
     * Open [channel]. Runs inside the controller's one tune job, so a newer pick cancels it.
     *
     * Every check that can refuse runs **before** the screen claims the new channel: the data saver,
     * the profile's adult filter and minting a Stalker link. A refusal used to leave the new channel's
     * name over the old channel's picture; now the screen stays as it was, and the tapped row can be
     * tapped again.
     */
    private suspend fun open(channel: ChannelEntity) {
        val showing = _channel.value
        val refuse = {
            loadedId = showing?.id
            withdrawOpening()
        }
        if (!dataSaver.allowsStreaming()) return refuse()
        val pid = ctx.value.profileId.takeIf { it >= 0 } ?: return refuse()
        if (channel.sourceId !in ctx.value.sourceIds) return refuse()
        if (!allows(pid, channel.categoryId)) return refuse()

        // A renamed channel keeps its new name on this screen too — the row the user tapped had it.
        val named = renamed(channel)
        if (cardNeeded()) publishOpening(named)
        val source = withContext(Dispatchers.IO) { sourceDao.getById(channel.sourceId) }
        // Stalker portals mint a play URL per tune; the stored "URL" is a portal command until then.
        val url = if (streamUrlResolver.needsResolve(source)) {
            runCatching { streamUrlResolver.resolve(source!!, channel.streamUrl) }.getOrNull() ?: return refuse()
        } else {
            channel.streamUrl
        }

        timeshift.clear() // a new channel is never still rewound into the old one's archive
        _replaying.value = false
        lastCatchup.value = null
        _channel.value = named
        _previewing.value = false
        previewChannel = null
        _nowNext.value = null
        _timelineProgrammes.value = emptyList()
        // The television first, if one has been picked. It plays the stream itself, so nothing below
        // about engines, sound-only or the local session applies to it.
        val handedOver = cast.offer(
            this,
            CastRequest(
                url = if (streamUrlResolver.needsResolve(source)) url else castAddress(url, source?.hlsSupported),
                freshLink = if (streamUrlResolver.needsResolve(source)) {
                    ReconnectUrlProvider { streamUrlResolver.resolve(source!!, channel.streamUrl) }
                } else null,
                title = named.name,
                logoUrl = named.displayLogoUrl,
                isLive = true,
                httpHeaders = SourceOverrides.headersWithReferer(channel.httpHeaders, source),
                drm = channel.drmConfig != null,
            ),
            ::releaseEnginesToCast,
        )
        if (!handedOver) {
            publishOpening(named)
            // Core decides which engine opens it, arms the ladder and starts it — the television's
            // order of authority (DRM, the pin, a learned panel refusal, the playlist, the setting).
            // The link minted above is reused for the first rung: minting ends the previous session.
            live.start(named, source, resolved = url)
            applyAudioOnlyDefault(channel)
        } else {
            live.noteWatched(named) // "previous channel" follows a cast zap too
        }
        recordHistory(pid, channel.id)
        loadNowNext(channel)
        _timelineProgrammes.value = catchupProgrammes()
            .map { LiveProgramme(it.startMs, it.stopMs, it.title) }
    }

    /** The channel under the user's own name for it. */
    private fun renamed(channel: ChannelEntity): ChannelEntity =
        custom.value.itemNames[CustomizeKeys.channel(channel)]?.let { channel.copy(name = it) } ?: channel

    /** The media card must name a channel before its address is known: nothing else is on the card, and
     *  no receiver is about to take the channel. */
    private fun cardNeeded(): Boolean =
        (!session.active.value || _opening.value != null) && !cast.isConnected

    /**
     * The HUD's engine button on a live channel: flip this channel between ExoPlayer and mpv, and
     * remember the choice for next time.
     *
     * The television calls the mpv side "compatibility mode" and files it per channel, and this is
     * that same store and that same pin — so a channel pinned on one device opens on mpv on the other
     * once the two have synced.
     */
    fun toggleLiveEngine() {
        // A replay is a recorded programme, not the live stream: re-tuning here would swap what the
        // user is watching for whatever is on that channel now.
        // A copy saved on this device is the exception: the other engine continues it at the same moment.
        if (_replaying.value || (timeshift.isRewound && !hasLocalCopy.value)) return
        live.toggleEngine()
    }

    // --- Multiview: channels kept from the browse screen ------------------------------------------
    // The plan's second entry point: pick two to four channels from the Live list, then play one and
    // the grid opens already filled. Held here, not in a view model, for the same reason everything
    // else here is: the list that fills it and the player that empties it are different screens.
    private val _multiviewSelection = MutableStateFlow<List<ChannelEntity>>(emptyList())
    val multiviewSelection: StateFlow<List<ChannelEntity>> = _multiviewSelection

    /** Keep [channel] for the grid, up to [limit] tiles. Adding one twice does nothing. */
    fun addToMultiview(channel: ChannelEntity, limit: Int) {
        val current = _multiviewSelection.value
        if (current.any { it.id == channel.id } || current.size >= limit) return
        _multiviewSelection.value = current + channel
    }

    fun clearMultiviewSelection() {
        _multiviewSelection.value = emptyList()
    }

    /** The playlist a channel came from, so a caller can ask what it allows (the tile budget). */
    suspend fun sourceOf(channel: ChannelEntity): tv.own.owntv.core.database.entity.SourceEntity? =
        withContext(Dispatchers.IO) { sourceDao.getById(channel.sourceId) }

    /**
     * Tune [channel] into a Multiview tile's own engine.
     *
     * Routed through here for the same reason the television routes it through its view model: which
     * URL a channel actually plays is the playlist's business — its User-Agent, the channel's headers,
     * and, for a Stalker portal, a command that has to be resolved to a link per play. None of that
     * belongs in a grid, and a second copy of it would drift.
     *
     * The system session is not published here: it belongs to the one tile with the sound, whichever
     * that is — see [multiviewSound].
     */
    suspend fun tuneTile(engine: tv.own.owntv.player.LivePreviewEngine, channel: ChannelEntity, muted: () -> Boolean) {
        val pid = ctx.value.profileId
        if (pid < 0 || !dataSaver.allowsStreaming() || !allows(pid, channel.categoryId)) {
            // The tile says it cannot play the channel; it would otherwise stay black for good.
            engine.abandon(channel.name)
            return
        }
        // Core builds the tile's URL, headers and per-playlist overrides exactly as a full-screen
        // tune does — including "Prefer HLS", which the phone's own copy of this had left out.
        live.playTile(engine, channel, muted)
    }

    /**
     * Start this channel without a picture when the user has already said so — either for this
     * channel in particular, or for mobile data in general.
     *
     * Read once, after the stream opens: dropping the video track is something the engine does to a
     * stream it already has, and asking before there is one would have nothing to act on.
     */
    private suspend fun applyAudioOnlyDefault(channel: ChannelEntity) {
        val remembered = settings.audioPerChannelNow() && audioOnlyStore.isAudioOnly(audioOnlyKey(channel))
        val onData = settings.audioOnMobileDataNow() && dataSaver.isMetered()
        // Both ways, every time. Turning the picture off is a decision about *this* channel, and the
        // engine keeps the flag across a retune — so without the else, one tap on Sound only silently
        // became every channel afterwards, looking for all the world like a setting that remembered.
        // Asked of the engine that actually has the stream. Sent to mpv, none of this happened on a
        // live channel: a channel the user had put into sound-only opened with its picture again,
        // and "Sound only on mobile data" quietly did nothing at all.
        val playing = currentEngine
        val soundOnly = remembered || onData
        pictureDropped = !soundOnly && soundOnlyOffScreen
        if (soundOnly || pictureDropped) playing.enterAudioOnly() else playing.exitAudioOnly()
        startsSoundOnly.value = soundOnly
    }

    /**
     * Set while the app is off screen and its picture should not be decoded: a channel that opens then
     * starts with its sound alone, and gets its picture when this is cleared.
     */
    var soundOnlyOffScreen = false
        set(value) {
            field = value
            if (!value && pictureDropped) {
                pictureDropped = false
                currentEngine.exitAudioOnly()
            }
        }

    private var pictureDropped = false

    /**
     * The channel just opened starts without its picture ([applyAudioOnlyDefault]). Full screen always
     * shows a picture, so the player page answers this by leaving for the docked bar, as its own Sound
     * only button does; it clears the flag when it has.
     */
    val startsSoundOnly = MutableStateFlow(false)

    /**
     * Turn the picture off or back on, and remember the choice for this channel when the user asked
     * for it to be remembered. The player alone would forget it the moment the channel changed.
     */
    fun setAudioOnly(audioOnly: Boolean) {
        // The engine holding the stream, not mpv: pressing Sound only on a live channel left the
        // screen but went on decoding video nobody could see — the opposite of what the button is
        // for, and the phone's largest single battery and data saving.
        val playing = currentEngine
        if (audioOnly) playing.enterAudioOnly() else playing.exitAudioOnly()
        val channel = _channel.value ?: return
        scope.launch {
            if (settings.audioPerChannelNow()) audioOnlyStore.set(audioOnlyKey(channel), audioOnly)
        }
    }

    /** The stable per-item key, with the stream URL as the fallback the engine stores also use. */
    private fun audioOnlyKey(channel: ChannelEntity): String =
        enginePinKey(channel.sourceId, MediaType.LIVE.name, channel.remoteId) ?: channel.streamUrl

    /**
     * Every Live TV category across every playlist, for the Multiview picker.
     *
     * The picker cannot start at a channel list the way the player's does: the player already has a
     * channel playing and its category is the obvious place to look, while an empty tile has no such
     * context — and a flat list of every channel is tens of thousands of rows on a real playlist.
     * Hidden categories are dropped and renames applied, so it matches what is seen everywhere else.
     */
    suspend fun liveCategoriesForPicker(): List<Pair<LiveKey, String>> {
        val c = ctx.value
        if (c.profileId < 0) return emptyList()
        val cust = custom.value
        val (cats, kids, alpha) = withContext(Dispatchers.IO) {
            Triple(
                categoryDao.observe(c.liveSourceIds.ifEmpty { listOf(-1L) }, MediaType.LIVE).first(),
                profileDao.getById(c.profileId)?.isKids == true,
                settings.sortLive.first() == SettingsRepository.SortMode.ALPHA,
            )
        }
        // The Live screen's own folders: custom categories, hides, renames, kids filter and order.
        // A locked category the PIN has not opened is left out: it would list nothing.
        return cats.railCategories(cust, kids = kids, alphabetical = alpha).filterNot { it.sealed }.map { e ->
            (e.categoryId?.let { LiveKey.Folder(it) } ?: LiveKey.Custom(e.customId!!)) to e.displayName
        }
    }

    /** One category's channels — a provider folder or a custom category — with the same hide/rename
     *  treatment the Live list applies. */
    suspend fun channelsInCategoryForPicker(key: LiveKey): List<ChannelEntity> {
        val c = ctx.value
        if (c.profileId < 0) return emptyList()
        val cust = custom.value
        val ids = c.liveSourceIds.ifEmpty { listOf(-1L) }
        return withContext(Dispatchers.IO) {
            val cats = categoryDao.observe(ids, MediaType.LIVE).first()
            val hidden = AdultCategoryClassifier.hiddenCategoryIds(cats, cust.hiddenCategories, profileDao.getById(c.profileId)?.isKids == true)
            val raw = when (key) {
                is LiveKey.Folder -> {
                    val category = categoryDao.getById(key.id) ?: return@withContext emptyList()
                    channelDao.snapshotByCategoryManual(
                        categoryId = category.id,
                        profileId = c.profileId,
                        contextKey = CustomizeKeys.category(category),
                        alpha = settings.sortLive.first() == SettingsRepository.SortMode.ALPHA,
                        limit = SIBLING_LIMIT,
                    )
                }
                is LiveKey.Custom -> customCategoryDao.listChannels(c.profileId, key.id, ids, cust.foldersOf(key.id), settings.sortLive.first(), SIBLING_LIMIT)
                else -> emptyList()
            }
            raw.filter { tv.own.owntv.core.live.isChannelVisible(it, cust, hidden, key) }
        }.map { ch -> cust.itemNames[CustomizeKeys.channel(ch)]?.let { ch.copy(name = it) } ?: ch }
    }

    private suspend fun loadSiblings(channel: ChannelEntity) {
        val c = ctx.value
        if (c.profileId < 0) return
        val category = channel.categoryId?.let { withContext(Dispatchers.IO) { categoryDao.getById(it) } }
        val list = withContext(Dispatchers.IO) {
            if (category != null) {
                channelDao.snapshotByCategoryManual(
                    categoryId = category.id,
                    profileId = c.profileId,
                    contextKey = CustomizeKeys.category(category),
                    alpha = settings.sortLive.first() == SettingsRepository.SortMode.ALPHA,
                    limit = SIBLING_LIMIT,
                )
            } else {
                // No category of its own: fall back to the profile's whole list, in provider order.
                channelDao.snapshotAll(c.liveSourceIds.ifEmpty { listOf(-1L) }, SIBLING_LIMIT)
            }
        }
        val cust = custom.value
        _siblings.value = list
            .filter { CustomizeKeys.channel(it) !in cust.hiddenItems && !cust.sealsItemIn(it.categoryId) }
            .map { ch -> cust.itemNames[CustomizeKeys.channel(ch)]?.let { ch.copy(name = it) } ?: ch }
    }

    /** Already-aired programmes this channel's archive still holds, newest first. */
    suspend fun catchupProgrammes(): List<EpgProgrammeEntity> {
        val channel = _channel.value ?: return emptyList()
        return epgReader.catchupProgrammes(
            channel,
            custom.value,
            settings.epgOffsetMinutes.first(),
            ctx.value.sourceIds,
        )
    }

    /**
     * Replay a past programme from the archive. Seekable, so it plays as VOD rather than as live.
     *
     * [on] is the channel it aired on, for the Guide, where a programme is picked without tuning its
     * channel first — starting the live stream only to abandon it a second later would cost the user
     * a connection and the provider a session. Omitted, it is the channel already playing.
     */
    fun playCatchup(programme: EpgProgrammeEntity, on: ChannelEntity? = null) {
        cancelManualSourceSwitch()
        val channel = renamed(on ?: _channel.value ?: return)
        // The controller's one tune job: a live tune of this channel still resolving is cancelled here
        // instead of starting over the replay a moment later (the Guide's race), and a later pick
        // cancels this in turn.
        live.launch {
            // As in [open]: the screen claims the channel only once the replay can start, so a refusal
            // leaves the name of the channel still playing where it is.
            val refuse = {
                loadedId = _channel.value?.id
                withdrawOpening()
            }
            if (!dataSaver.allowsStreaming()) return@launch refuse()
            val pid = ctx.value.profileId.takeIf { it >= 0 } ?: return@launch refuse()
            if (!allows(pid, channel.categoryId)) return@launch refuse()
            if (cardNeeded()) publishOpening(channel, programme.title, live = false)
            val url = archiveUrls.forProgramme(channel, programme) ?: run {
                // Silence here is indistinguishable from a broken button: the tap did nothing, said
                // nothing, and left the user to guess whether the app or the provider was at fault.
                catchupUnavailable()
                return@launch refuse()
            }
            val source = withContext(Dispatchers.IO) { sourceDao.getById(channel.sourceId) }
            loadedId = channel.id
            if (_channel.value?.id != channel.id) {
                _channel.value = channel
                _nowNext.value = null
                _timelineProgrammes.value = emptyList()
            }
            // The replay is on mpv: a preview still marked as one would keep ExoPlayer's surface on screen.
            _previewing.value = false
            previewChannel = null
            // isArchive: providers cut archive segments mid-GOP, and the engine needs to tolerate it.
            _replaying.value = true
            lastCatchup.value = programme
            val reconnect = archiveUrls.reconnectFor(channel, programme)
            val handedOver = cast.offer(
                this@LiveTuner,
                CastRequest(
                    url = url,
                    freshLink = reconnect,
                    title = channel.name,
                    subtitle = programme.title,
                    logoUrl = channel.displayLogoUrl,
                    isLive = false,
                    httpHeaders = SourceOverrides.headersWithReferer(channel.httpHeaders, source),
                    drm = channel.drmConfig != null,
                ),
                ::releaseEnginesToCast,
            )
            if (!handedOver) {
                // A replay is an mpv stream, so the live ExoPlayer engine lets go of its channel —
                // its connection and its decoder — before mpv asks for either, and the live ladder
                // stands down: its alarm would otherwise stop a replay that plays perfectly well.
                releaseForArchive()
                player.play(
                    url = url,
                    title = channel.name,
                    subtitle = programme.title,
                    logoUrl = channel.displayLogoUrl,
                    isLive = false,
                    isArchive = true,
                    userAgent = source?.userAgent,
                    httpHeaders = SourceOverrides.headersWithReferer(channel.httpHeaders, source),
                    // Keyed on the channel's archive, not the time-specific URL; a Stalker archive
                    // gets a fresh create_link on Retry.
                    contentKey = catchupPinKey(channel),
                    reconnectProvider = reconnect,
                    programmeLengthMs = (programme.stopMs - programme.startMs).takeIf { it > 0 },
                )
                publishToSystem()
                if (soundOnlyOffScreen) {
                    pictureDropped = true
                    engine.enterAudioOnly()
                }
            }
            recordHistory(pid, channel.id)
            // The clock over a replay says yesterday 13:00, not now — same as on the television.
            // Not while casting: the timeshift follows the LOCAL player's position, and there is no
            // local player to follow.
            if (!handedOver) timeshift.followArchiveFrom(programme.startMs)
        }
    }

    private val catchupPlayback = CatchupPlayback(settings, sourceDao, archiveUrls, externalPlayerLauncher)

    /** "Play catch-up in…" is on Always ask and a programme was picked: the question to put. */
    data class CatchupQuestion(val onOwnPlayer: () -> Unit, val onExternalPlayer: () -> Unit)

    private val _catchupQuestion = MutableStateFlow<CatchupQuestion?>(null)
    val catchupQuestion: StateFlow<CatchupQuestion?> = _catchupQuestion

    fun dismissCatchupQuestion() {
        _catchupQuestion.value = null
    }

    /**
     * "Watch from start", wherever the programme was picked: here or in another app, as Settings › "Play
     * catch-up in" says. [inApp] runs once it plays here, for the screen to open the player. [on] as in
     * [playCatchup]. "Go back to…" and what follows by itself stay in the app.
     */
    fun watchFromStart(programme: EpgProgrammeEntity, on: ChannelEntity? = null, inApp: () -> Unit = {}) {
        val channel = on ?: _channel.value ?: return
        val here = { playCatchup(programme, channel); inApp() }
        val outside: () -> Unit = { scope.launch { sendCatchupToExternalPlayer(channel, programme) } }
        scope.launch {
            when (catchupPlayback.playerFor(channel)) {
                SettingsRepository.CatchupPlayer.INTERNAL -> here()
                SettingsRepository.CatchupPlayer.EXTERNAL -> outside()
                SettingsRepository.CatchupPlayer.ASK -> _catchupQuestion.value = CatchupQuestion(here, outside)
            }
        }
    }

    private suspend fun sendCatchupToExternalPlayer(channel: ChannelEntity, programme: EpgProgrammeEntity) {
        val pid = ctx.value.profileId.takeIf { it >= 0 } ?: return
        if (!allows(pid, channel.categoryId)) return
        when (catchupPlayback.openExternal(renamed(channel), programme)) {
            CatchupPlayback.External.OPENED -> {
                // A channel playing here would hold the one connection many playlists allow.
                if (_channel.value != null) stop()
                recordHistory(pid, channel.id)
            }
            CatchupPlayback.External.NO_ARCHIVE -> catchupUnavailable()
            CatchupPlayback.External.NOT_OPENED -> Unit
        }
    }

    /**
     * "Go back to…": start the archive [offsetSec] seconds behind live in one jump.
     *
     * Not a replay — this is still the channel, just behind, so the live bar and the way back to now
     * stay. That is why it goes through the timeshift rather than through [playCatchup].
     */
    fun jumpBackTo(offsetSec: Int) {
        if (casting()) return
        val ch = _channel.value?.takeIf { timeshift.canRewind(it) } ?: return
        _replaying.value = false
        lastCatchup.value = null
        timeshift.beginAt(ch, offsetSec)
    }

    /**
     * Tell the user the archive could not be opened.
     *
     * Every catch-up path here returned quietly when no URL could be built, so a provider without a
     * recording and a bug in the app looked identical from the sofa. The television says the same
     * sentence through its own in-app toast; this is the phone's half of that.
     */
    private fun catchupUnavailable() {
        android.widget.Toast.makeText(
            context,
            context.getString(R.string.content_epg_catchup_unavailable),
            android.widget.Toast.LENGTH_SHORT,
        ).show()
    }

    /** The start of the programme on air, when the provider's archive still reaches it — the first row
     *  of the catch-up sheet. Core bounds the wait, so a guide fetched over the network cannot hold it. */
    suspend fun currentProgrammeStart(): tv.own.owntv.core.live.CatchupProgrammeStart? {
        if (casting()) return null
        val ch = _channel.value?.takeIf { timeshift.canRewind(it) } ?: return null
        return tv.own.owntv.core.live.CatchupProgrammeStart.lookUp(
            epgReader, ch, custom.value, settings.epgOffsetMinutes.first(), timeshift.windowSec(ch),
        )
    }

    /** Offsets worth offering in the catch-up sheet, nearest first; empty without an archive. */
    fun jumpOptions(): List<Int> =
        // The provider archive's alone — a channel without catch-up gets no catch-up control for its saved copy.
        if (casting()) emptyList() else _channel.value?.takeIf { it.catchup }?.let { timeshift.jumpOptions(it) } ?: emptyList()

    /**
     * Tune the channel carrying provider number [number] — the numeric entry in the channel sheet.
     *
     * The current playlist's own channels first, then the profile's other Live playlists, because a
     * number is the provider's and two providers routinely disagree about who is channel 101. Two
     * visible channels with the same number and no way to choose between them is [DirectTune.Ambiguous]
     * rather than a silent guess.
     */
    suspend fun tuneByNumber(number: Int): DirectTune {
        val sourceIds = ctx.value.liveSourceIds.ifEmpty { return DirectTune.NotFound }
        val playing = _channel.value
        return runCatching {
            val hidden = custom.value.hiddenItems
            val ordered = if (playing == null) sourceIds else {
                listOf(playing.sourceId) + sourceIds.filter { it != playing.sourceId }
            }
            // Stage by source, so the playing playlist's own 101 wins over another playlist's 101
            // instead of the two of them cancelling each other out as an ambiguity.
            for (sourceId in ordered) {
                val hits = withContext(Dispatchers.IO) { channelDao.findByNumber(listOf(sourceId), number) }
                    .filter { CustomizeKeys.channel(it) !in hidden }
                when (hits.size) {
                    0 -> continue
                    1 -> {
                        switchTo(hits.first())
                        return DirectTune.Found(hits.first().name)
                    }
                    else -> return DirectTune.Ambiguous(hits.size)
                }
            }
            DirectTune.NotFound
        }.getOrElse { DirectTune.Failed }
    }

    /** Settings → Live rewind step, read live so a change applies without a restart. */
    private val rewindStepSec: StateFlow<Int> = settings.liveRewindStepSec
        .stateIn(scope, SharingStarted.Eagerly, tv.own.owntv.core.settings.SeekSteps.DEFAULT_LIVE_REWIND_STEP_SEC)

    /**
     * One live skip: [rewindStepSec] back into the archive, or toward live when [forward].
     *
     * The phone used the films' seek step here, so "Live rewind step" in Settings did nothing at all.
     */
    fun skipLive(forward: Boolean) {
        val step = rewindStepSec.value
        scrubLive(if (forward) -step else step)
    }

    /** Drag back into the archive (+) or toward live (−), in seconds. */
    fun scrubLive(deltaSec: Int) {
        if (casting()) return
        val ch = _channel.value ?: return
        timeshift.scrub(ch, deltaSec)
    }

    /**
     * How deep this channel's archive goes, in seconds — the length of the rewind bar.
     *
     * **Zero while casting**, which is what takes the rewind bar off the screen. Live rewind works by
     * loading one archive URL after another and watching the local player's position to know when to
     * load the next; on a receiver there is no such position, so offering the bar would give the user
     * a control that quietly does nothing.
     */
    fun archiveWindowSec(): Int =
        if (casting()) 0 else _channel.value?.let { timeshift.windowSec(it) } ?: 0

    /** Whether the stream is on a receiver rather than on this phone. */
    private fun casting(): Boolean = cast.engine.value != null

    /**
     * Retry on the player's error screen. A rewind opens the archive again from the instant it had reached,
     * a live channel is tuned again as a whole (both engines and the give-up alarm), and anything else —
     * a film, a catch-up programme — is the engine's own retry.
     */
    fun retryPlayback() {
        when {
            liveOnExo.value -> if (!live.retry()) exo.retry()
            player.currentMeta.value.rewindStartMs != null && timeshift.retry() -> Unit
            !live.retry() -> player.retry()
        }
    }

    /** Back to the real-time edge, off the archive stream. */
    fun goToLive() {
        timeshift.clear()
        _channel.value?.let { ch -> live.launch { open(ch) } }
    }

    /** The player's "behind live" state and its button. While casting, the picture is on the other device and
     *  nothing here knows its delay. */
    val goLive = tv.own.owntv.mobile.ui.player.PlayerGoLive(
        behindLiveMs = live.behindLiveMs.map { ms -> ms.takeUnless { casting() } },
        leaveRewind = ::goToLive,
        jump = live::goToLive,
    )

    /**
     * Turn one point in the archive into a playing stream — the "URL out" half of [LiveTimeshift].
     * Returns the instant the archive really starts at (on the minute for Xtream), or null when no
     * archive URL can be built, or the user reached live while it was being resolved.
     */
    private suspend fun loadArchiveStream(ch: ChannelEntity, startMs: Long, offsetSec: Int): Long? {
        val (archive, source) = withContext(Dispatchers.IO) {
            val source = sourceDao.getById(ch.sourceId) ?: return@withContext null
            val tz = settings.resolveCatchupTimeZone(source)
            archiveUrls.forTimeshift(ch, source, startMs, offsetSec, tz)?.let { it to source }
        } ?: run {
            // The timeshift hands back to the live edge from here, which on its own is indistinguishable
            // from "Go back to…" doing nothing at all.
            catchupUnavailable()
            return null
        }
        if (timeshift.offsetSec.value == null) return null // user jumped back to live meanwhile
        // The rewind plays out of the archive on mpv, so the live ExoPlayer engine stops first. This
        // is the one that cost two connections and made two sounds: drag the bar back ten minutes and
        // the live stream went on playing behind the archive. A live tune still in flight is cancelled
        // too — the rewind is the newer request.
        live.cancelTune()
        live.releaseForArchive()
        player.play(
            url = archive.url,
            title = ch.name,
            logoUrl = ch.displayLogoUrl,
            isArchive = true,
            userAgent = source.userAgent,
            httpHeaders = SourceOverrides.headersWithReferer(ch.httpHeaders, source),
            rewindStartMs = archive.startMs,
            contentKey = catchupPinKey(ch),
            reconnectProvider = archive.reconnect,
        )
        publishToSystem()
        return archive.startMs
    }

    /**
     * Multiview takes the screen: the live tune still opening and the ladder stand down, or either
     * would start an engine behind the grid once the caller has stopped both.
     */
    fun releaseForMultiview() {
        cancelManualSourceSwitch()
        // The card is the grid's now, and full screen on this same channel has to open it again.
        _opening.value = null
        loadedId = null
        live.cancelTune()
        live.releaseForArchive()
    }

    /** Stop playing altogether — the mini player's swipe-down, and nothing else. */
    fun stop() {
        cancelManualSourceSwitch()
        closeMultiview?.invoke()
        timeshift.clear()
        loadedId = null
        _previewing.value = false
        previewChannel = null
        lastCatchup.value = null
        _replaying.value = false
        startsSoundOnly.value = false
        _channel.value = null
        _nowNext.value = null
        _timelineProgrammes.value = emptyList()
        _opening.value = null
        multiviewUp = false
        _multiviewSound.value = null
        // Withdraw first: a session left published after the sound stops keeps answering the
        // lockscreen and the headphone button for a stream that no longer exists.
        cast.release(this)
        session.attach(null)
        PlaybackService.stop(context)
        // Both engines and every watcher the ladder owns, or one of them fires on a channel nobody is
        // watching and stops the shared player — which by then may be showing a film.
        live.stop()
    }

    /**
     * The television is taking the channel. Live has no position worth carrying — the receiver joins
     * at the edge, which is where the phone was too — so the number is only there for the interface.
     */
    override val castPositionMs: Long get() = currentEngine.position.value

    override suspend fun releaseToCast() {
        cancelManualSourceSwitch()
        timeshift.clear()
        _opening.value = null
        session.attach(null)
        // BOTH engines. Tapping Cast while a live channel played stopped mpv only, so ExoPlayer went
        // on playing the same channel on the handset beside the television — two pictures, two
        // sounds, and two of the playlist's connections for one thing being watched.
        //
        // The ladder goes with them: the channel is the television's now, and a give-up alarm or an
        // mpv watcher left armed would act on a stream that is playing perfectly well in another room.
        live.stopForHandoff()
    }

    /** [releaseToCast] for a tune going to the receiver itself: called from inside that tune, which goes on. */
    private suspend fun releaseEnginesToCast() {
        timeshift.clear()
        _opening.value = null
        live.releaseForArchive()
        player.stopAndAwaitRelease()
    }

    /**
     * The cast ended, so the channel comes back here. Restarted rather than resumed: a live stream
     * has no position to return to, and re-tuning is what puts the phone back at the edge.
     */
    override fun resumeFromCast(positionMs: Long) {
        val channel = _channel.value ?: return
        // A replay is a programme, not a channel, so coming back to the live edge would be the wrong
        // thing entirely — it is started again instead. From its beginning: the receiver's position
        // is not a place the archive URL can be re-entered at.
        val replay = lastCatchup.value.takeIf { _replaying.value }
        if (replay != null) playCatchup(replay, channel) else live.launch { open(channel) }
    }

    private suspend fun recordHistory(profileId: Long, channelId: Long) {
        // Settings › Profiles › the profile › Save watch history. Off: the channel stays out of History.
        if (!settings.savesHistory(profileId, MediaType.LIVE)) return
        runCatching {
            withContext(Dispatchers.IO) {
                historyDao.record(
                    WatchHistoryEntity(profileId = profileId, mediaType = MediaType.LIVE, itemId = channelId),
                )
            }
        }
    }

    private companion object {
        const val SIBLING_LIMIT = 2_000

        /** How long Channel +/− waits for the user to stop pressing before it opens a stream — the
         *  television's figure. */
        const val ZAP_TUNE_DELAY_MS = 500L
    }
}

/**
 * What typing a channel number produced. Every outcome is something the user is told: a number that
 * matches nothing must not look like a tap that was simply ignored.
 */
sealed interface DirectTune {
    data class Found(val name: String) : DirectTune
    data object NotFound : DirectTune
    data class Ambiguous(val count: Int) : DirectTune
    data object Failed : DirectTune
}

internal fun playingGuide(live: EpgNowNext?, replay: EpgProgrammeEntity?): EpgNowNext? =
    if (replay == null) live else EpgNowNext(
        now = tv.own.owntv.core.parser.XtEpgEntry(replay.title, replay.description, replay.startMs, replay.stopMs, replay.id),
        next = null,
    )
