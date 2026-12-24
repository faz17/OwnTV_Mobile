package tv.own.owntv.mobile.ui.shell

import android.app.Activity
import android.content.ClipDescription
import android.content.Context
import android.content.ContextWrapper
import android.content.res.Resources
import androidx.compose.ui.platform.LocalResources
import android.os.Handler
import android.os.HandlerThread
import android.os.SystemClock
import android.view.FrameMetrics
import android.view.Window
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import tv.own.owntv.mobile.ui.components.MobileBottomSheet
import tv.own.owntv.mobile.ui.screens.settings.SheetText
import tv.own.owntv.mobile.ui.components.SheetScroll
import tv.own.owntv.mobile.ui.stage.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import tv.own.owntv.mobile.BuildConfig
import tv.own.owntv.mobile.R

private enum class ActivityType(val title: Int) {
    SCROLL(R.string.navdiag_scroll), TRANSITION(R.string.navdiag_move), OTHER(R.string.navdiag_rest)
}
private data class SampleKey(val section: String?, val mode: RenderMode, val type: ActivityType)

internal class FrameBucket {
    val histogram = IntArray(1002)
    var gpuNs = 0L
    var gpuCount = 0L
    var uiNs = 0L
    var uiCount = 0L
    var minHz = Float.MAX_VALUE
    var maxHz = 0f

    fun percentile(p: Int): Int {
        val rank = (count * p + 99) / 100
        var accumulated = 0L
        histogram.forEachIndexed { index, amount ->
            accumulated += amount
            if (accumulated >= rank) return index
        }
        return histogram.lastIndex
    }
    var count = 0L
    var total = 0L
    var peak = 0L
    var slow = 0L
    var frozen = 0L
    var missed = 0L
    var firstMs = 0L
}

private class NavSession {
    val visits = mutableListOf<NavVisit>()
    var release: Long? = null
    val started = SystemClock.elapsedRealtime()
    private var end = 0L
    private var hz = 60f
    private var peakHeap = 0L
    var overlay by mutableStateOf(false)
    var running by mutableStateOf(true)
    private var screen: String? = null
    private var changed = 0L
    private var mode = RenderMode.BALANCED
    private var transitionUntil = 0L
    private var scrollUntil = 0L
    private val cpuStart = android.os.Process.getElapsedCpuTime()
    private var cpuElapsed = 0L
    private val buckets = linkedMapOf<SampleKey, FrameBucket>()
    private var intervalCount = 0
    private var intervalPeak = 0L

    @Synchronized fun scroll() { scrollUntil = SystemClock.elapsedRealtime() + 100L }

    @Synchronized fun rate(value: Float) { if (value > 0) hz = value }

    @Synchronized fun enter(name: String?, rate: Float, preset: RenderMode) {
        mode = preset
        if (screen != name) {
            changed = SystemClock.elapsedRealtime()
            transitionUntil = changed + 200L
            scrollUntil = 0L
        }
        screen = name
        if (rate > 0) hz = rate
    }

    @Synchronized fun record(ns: Long, dropped: Int, deadline: Long, gpu: Long, ui: Long) {
        if (end != 0L || ns < 0) return
        val now = SystemClock.elapsedRealtime()
        val type = when {
            now < scrollUntil -> ActivityType.SCROLL
            now < transitionUntil -> ActivityType.TRANSITION
            else -> ActivityType.OTHER
        }
        val b = buckets.getOrPut(SampleKey(screen, mode, type)) { FrameBucket() }
        b.histogram[((ns + 999_999L) / 1_000_000L).coerceIn(0L, 1001L).toInt()]++
        if (gpu >= 0) { b.gpuNs += gpu; b.gpuCount++ }
        if (ui >= 0) { b.uiNs += ui; b.uiCount++ }
        b.minHz = minOf(b.minHz, hz)
        b.maxHz = maxOf(b.maxHz, hz)
        if (changed > 0) {
            b.firstMs = maxOf(b.firstMs, SystemClock.elapsedRealtime() - changed)
            changed = 0L
        }
        b.count++
        b.total += ns
        b.peak = maxOf(b.peak, ns)
        b.missed += dropped
        val budget = if (deadline > 0) deadline else (1_000_000_000.0 / hz).toLong()
        if (ns > budget) b.slow++
        if (ns > 700_000_000L) b.frozen++
        intervalCount++
        intervalPeak = maxOf(intervalPeak, ns)
    }

    @Synchronized fun sample(elapsed: Long): Triple<Long, Long, Long> {
        val runtime = Runtime.getRuntime()
        val heap = (runtime.totalMemory() - runtime.freeMemory()) / 1_048_576L
        peakHeap = maxOf(heap, peakHeap)
        val result = Triple(intervalCount * 1000L / elapsed.coerceAtLeast(1L), intervalPeak / 1_000_000L, heap)
        intervalCount = 0
        intervalPeak = 0L
        return result
    }

    @Synchronized fun stop() {
        cpuElapsed = android.os.Process.getElapsedCpuTime() - cpuStart
        end = SystemClock.elapsedRealtime()
        currentVisit = null
        running = false
    }

    @Synchronized fun report(resources: Resources): String = buildString {
        fun line(id: Int, value: Any) { append(resources.getString(id)).append(' ').appendLine(value) }
        line(R.string.navdiag_version, BuildConfig.VERSION_NAME)
        line(R.string.navdiag_duration, (if (end == 0L) SystemClock.elapsedRealtime() else end) - started)
        line(R.string.navdiag_rate, hz)
        line(R.string.navdiag_mem, peakHeap)
        line(R.string.navdiag_cpu, cpuElapsed)
        visits.forEach { it.export(this, resources) }
        for ((key, b) in buckets) {
            appendLine()
            line(R.string.navdiag_screen, key.section ?: resources.getString(R.string.navdiag_other))
            line(R.string.nav_preset, resources.getString(key.mode.title))
            line(R.string.navdiag_group, resources.getString(key.type.title))
            line(R.string.navdiag_rates, listOf(b.minHz, b.maxHz).joinToString(resources.getString(R.string.navdiag_range_sep)))
            line(R.string.navdiag_pct, listOf(90, 95, 99).joinToString(resources.getString(R.string.navdiag_pct_sep)) {
                val ms = b.percentile(it)
                if (ms > 1000) resources.getString(R.string.navdiag_pct_over) else ms.toString()
            })
            val missing = resources.getString(R.string.navdiag_absent)
            line(R.string.navdiag_ui, if (b.uiCount > 0) b.uiNs / b.uiCount / 1_000_000.0 else missing)
            line(R.string.navdiag_gpu, if (b.gpuCount > 0) b.gpuNs / b.gpuCount / 1_000_000.0 else missing)
            line(R.string.navdiag_frames, b.count)
            line(R.string.navdiag_slow, b.slow)
            line(R.string.navdiag_frozen, b.frozen)
            line(R.string.navdiag_avg, b.total / b.count / 1_000_000.0)
            line(R.string.navdiag_max, b.peak / 1_000_000.0)
            line(R.string.navdiag_first, b.firstMs)
            line(R.string.navdiag_lost, b.missed)
        }
    }
}

private var session by mutableStateOf<NavSession?>(null)

internal object NavigationScroll : androidx.compose.ui.input.nestedscroll.NestedScrollConnection {
    override fun onPreScroll(
        available: androidx.compose.ui.geometry.Offset,
        source: androidx.compose.ui.input.nestedscroll.NestedScrollSource,
    ): androidx.compose.ui.geometry.Offset {
        if (available != androidx.compose.ui.geometry.Offset.Zero) session?.takeIf { it.running }?.scroll()
        return androidx.compose.ui.geometry.Offset.Zero
    }
}

private tailrec fun Context.hostWindow(): Window? = when (this) {
    is Activity -> window
    is ContextWrapper -> baseContext.hostWindow()
    else -> null
}

@Composable
internal fun BoxScope.NavigationMonitor(section: String?, fullscreen: Boolean) {
    val s = session ?: return
    if (!s.running) return
    val view = LocalView.current
    val window = LocalContext.current.hostWindow() ?: view.context.hostWindow() ?: return
    DisposableEffect(s, window) {
        val worker = HandlerThread(NavSession::class.java.simpleName).apply { start() }
        val listener = Window.OnFrameMetricsAvailableListener { _, metrics, lost ->
            val budget = if (android.os.Build.VERSION.SDK_INT >= 31) metrics.getMetric(FrameMetrics.DEADLINE) else 0L
            val gpu = if (android.os.Build.VERSION.SDK_INT >= 31) metrics.getMetric(FrameMetrics.GPU_DURATION) else -1L
            val ui = metrics.getMetric(FrameMetrics.INPUT_HANDLING_DURATION) +
                metrics.getMetric(FrameMetrics.ANIMATION_DURATION) +
                metrics.getMetric(FrameMetrics.LAYOUT_MEASURE_DURATION) +
                metrics.getMetric(FrameMetrics.DRAW_DURATION)
            currentVisit?.let { visit ->
                visit.peakLayout = maxOf(visit.peakLayout, metrics.getMetric(FrameMetrics.LAYOUT_MEASURE_DURATION))
                visit.peakDraw = maxOf(visit.peakDraw, metrics.getMetric(FrameMetrics.DRAW_DURATION))
                visit.peakDelay = maxOf(visit.peakDelay, metrics.getMetric(FrameMetrics.UNKNOWN_DELAY_DURATION))
                visit.peakAnimation = maxOf(visit.peakAnimation, metrics.getMetric(FrameMetrics.ANIMATION_DURATION))
            }
            s.record(metrics.getMetric(FrameMetrics.TOTAL_DURATION), lost, budget, gpu, ui)
        }
        val monitor = Handler(worker.looper)
        val main = Handler(android.os.Looper.getMainLooper())
        val pending = java.util.concurrent.atomic.AtomicLong()
        val ack = Runnable { pending.set(0L) }
        val probe = object : Runnable {
            override fun run() {
                val now = SystemClock.uptimeMillis()
                if (pending.compareAndSet(0L, now)) {
                    main.post(ack)
                } else if (now - pending.get() >= 80L && pending.get() > 0) {
                    currentVisit?.let { visit ->
                        if (visit.stack == null) {
                            val frames = main.looper.thread.stackTrace.take(14)
                            if (pending.get() > 0 && currentVisit === visit) visit.stack = frames
                        }
                    }
                }
                monitor.postDelayed(this, 50L)
            }
        }
        monitor.post(probe)
        window.addOnFrameMetricsAvailableListener(listener, monitor)
        onDispose {
            window.removeOnFrameMetricsAvailableListener(listener)
            monitor.removeCallbacks(probe)
            main.removeCallbacks(ack)
            worker.quitSafely()
        }
    }
    val mode = LocalRenderMode.current
    val staged = LocalNavigationPrefs.current?.staged == true
    DisposableEffect(section, s, view, mode, staged) {
        currentVisit?.staged = staged
        s.enter(section, view.display?.refreshRate ?: 60f, mode)
        onDispose { }
    }
    var reading by remember(s) { mutableStateOf(Triple(0L, 0L, 0L)) }
    LaunchedEffect(s) {
        var last = SystemClock.elapsedRealtime()
        while (s.running) {
            delay(1000)
            val now = SystemClock.elapsedRealtime()
            view.display?.refreshRate?.let { s.rate(it) }
            val sample = s.sample(now - last)
            if (s.overlay) reading = sample
            last = now
            if (now - s.started >= 600_000L) s.stop()
        }
    }
    if (s.overlay && !fullscreen) {
        Text(
            stringResource(R.string.navdiag_live2, reading.first, reading.second, reading.third, (view.display?.refreshRate ?: 0f).toInt()),
            color = Color.White, fontSize = 12.sp, maxLines = 1, overflow = TextOverflow.Ellipsis,
            modifier = Modifier.align(Alignment.TopEnd).statusBarsPadding().padding(8.dp)
                .background(Color.Black.copy(alpha = 0.84f), RoundedCornerShape(10.dp)).padding(8.dp),
        )
    }
}

@Composable
internal fun PerformanceControls(dismiss: () -> Unit) {
    val s = session
    val ctx = LocalContext.current
    val resources = LocalResources.current
    val fileName = stringResource(R.string.navdiag_file)
    val scope = rememberCoroutineScope()
    val export = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument(ClipDescription.MIMETYPE_TEXT_PLAIN)) { uri ->
        if (uri != null && s != null) scope.launch {
            val ok = withContext(Dispatchers.IO) {
                runCatching {
                    val stream = requireNotNull(ctx.contentResolver.openOutputStream(uri))
                    stream.bufferedWriter().use { it.write(s.report(resources)) }
                }.isSuccess
            }
            Toast.makeText(ctx, if (ok) R.string.navdiag_saved else R.string.navdiag_failed, Toast.LENGTH_SHORT).show()
        }
    }
    var showMonitor by remember { mutableStateOf(false) }
    MobileBottomSheet(onDismissRequest = dismiss) {
        StageSheetHeader(stringResource(R.string.navdiag_title), eyebrow = stringResource(R.string.settings_app_group))
        SheetScroll {
            SheetText(stringResource(R.string.navdiag_info))
            val action = Modifier.fillMaxWidth().padding(horizontal = 6.dp, vertical = 4.dp)
            if (s == null || s.running) {
                StageSettingRow(
                    title = stringResource(R.string.navdiag_overlay),
                    role = androidx.compose.ui.semantics.Role.Switch,
                    onClick = { if (s == null) showMonitor = !showMonitor else s.overlay = !s.overlay },
                ) { StageSwitch(s?.overlay ?: showMonitor) }
            }
            if (s == null) {
                StageButton(onClick = { session = NavSession().apply { overlay = showMonitor }; dismiss() }, modifier = action,
                    text = stringResource(R.string.navdiag_start), style = StageButtonStyle.PRIMARY)
            } else if (s.running) {
                StageButton(onClick = { s.stop() }, modifier = action,
                    text = stringResource(R.string.navdiag_stop), style = StageButtonStyle.PRIMARY)
            } else {
                StageButton(onClick = { export.launch(fileName) }, modifier = action,
                    text = stringResource(R.string.navdiag_export), style = StageButtonStyle.PRIMARY)
                StageButton(onClick = { session = null }, modifier = action,
                    text = stringResource(R.string.navdiag_clear))
            }
        }
    }
}

/** Bounded, per-visit observations. Only registered route patterns and enum names leave the device. */
internal class NavVisit(val route: String, val owner: Int, val released: Long?) {
    val start = SystemClock.uptimeMillis()
    var staged: Boolean? = null
    var waiting = false
    var submitted = false
    var commit: Long? = null
    var pinReady: Long? = null
    var sources: Long? = null
    var feeds: Long? = null
    var rootPasses = 0
    var groupPasses = 0
    @Volatile var stack: List<StackTraceElement>? = null
    var peakLayout = 0L
    var peakDraw = 0L
    var peakDelay = 0L
    var peakAnimation = 0L
    val times = linkedMapOf<String, MutableList<Long>>()

    fun elapsed() = SystemClock.uptimeMillis() - start

    fun startSpan(name: String): Long {
        android.os.Trace.beginSection(name.take(120))
        return System.nanoTime()
    }

    fun finishSpan(name: String, since: Long) {
        val duration = System.nanoTime() - since
        android.os.Trace.endSection()
        val values = times.getOrPut(name) { mutableListOf(0L, 0L, 0L) }
        values[0]++
        values[1] += duration
        values[2] = maxOf(values[2], duration)
    }

    fun submit(view: android.view.View) {
        if (waiting || submitted || currentVisit !== this) return
        submitted = true
        if (android.os.Build.VERSION.SDK_INT >= 29 && view.isHardwareAccelerated && view.viewTreeObserver.isAlive) {
            view.viewTreeObserver.registerFrameCommitCallback {
                if (currentVisit === this) commit = elapsed()
            }
        }
    }

    fun export(out: StringBuilder, res: Resources) = with(out) {
        fun field(id: Int, value: Any?) {
            if (value != null) append(res.getString(id)).append(' ').appendLine(value)
        }
        appendLine()
        field(R.string.nd_visit, route)
        field(R.string.nav_stage_tabs, staged)
        field(R.string.nd_release, released?.let { start - it })
        field(R.string.nd_commit, commit)
        field(R.string.nd_total, released?.let { up -> commit?.let { start - up + it } })
        field(R.string.nd_pin, pinReady)
        stack?.let { frames ->
            appendLine(res.getString(R.string.nd_stack))
            frames.forEach { append(it.className).append('.').append(it.methodName).append(' ').appendLine(it.lineNumber) }
        }
        field(R.string.nd_sources, sources)
        field(R.string.nd_feeds, feeds)
        field(R.string.nd_root, (rootPasses - 1).coerceAtLeast(0))
        if (groupPasses > 0) field(R.string.nd_group, groupPasses - 1)
        val sep = res.getString(R.string.navdiag_pct_sep)
        field(R.string.nd_peaks, listOf(peakDelay, peakAnimation, peakLayout, peakDraw).joinToString(sep) { (it / 100_000L / 10.0).toString() })
        if (times.isNotEmpty()) appendLine(res.getString(R.string.nd_spans))
        times.forEach { (name, data) ->
            append(name).append(' ').append(data[0]).append(sep)
                .append(data[1] / 100_000L / 10.0).append(sep).appendLine(data[2] / 100_000L / 10.0)
        }
    }
}

@Volatile private var currentVisit: NavVisit? = null

internal fun visitFor(owner: Any): NavVisit? =
    currentVisit?.takeIf { it.owner == System.identityHashCode(owner) }

internal fun navTouch(event: android.view.MotionEvent) {
    val recording = session?.takeIf { it.running } ?: return
    recording.release = if (event.actionMasked == android.view.MotionEvent.ACTION_UP) event.eventTime else null
}

@Composable
internal fun ObserveNavigation(controller: androidx.navigation.NavHostController) {
    val recording = session ?: return
    if (!recording.running) return
    DisposableEffect(controller, recording) {
        val listener = androidx.navigation.NavController.OnDestinationChangedListener { nav, destination, _ ->
            val owner = nav.currentBackStackEntry
            val pattern = destination.route
            if (owner != null && pattern != null && recording.running) {
                val up = recording.release?.takeIf { SystemClock.uptimeMillis() - it in 0L..800L }
                recording.release = null
                val visit = NavVisit(pattern, System.identityHashCode(owner), up)
                if (recording.visits.size >= 160) recording.visits.removeAt(0)
                recording.visits.add(visit)
                currentVisit = visit
            }
        }
        controller.addOnDestinationChangedListener(listener)
        onDispose {
            controller.removeOnDestinationChangedListener(listener)
            currentVisit = null
        }
    }
}
