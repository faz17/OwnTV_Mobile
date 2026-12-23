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
import tv.own.owntv.mobile.ui.components.MobileIcons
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
        running = false
    }

    @Synchronized fun report(resources: Resources): String = buildString {
        fun line(id: Int, value: Any) { append(resources.getString(id)).append(' ').appendLine(value) }
        line(R.string.navdiag_version, BuildConfig.VERSION_NAME)
        line(R.string.navdiag_duration, (if (end == 0L) SystemClock.elapsedRealtime() else end) - started)
        line(R.string.navdiag_rate, hz)
        line(R.string.navdiag_mem, peakHeap)
        line(R.string.navdiag_cpu, cpuElapsed)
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
            s.record(metrics.getMetric(FrameMetrics.TOTAL_DURATION), lost, budget, gpu, ui)
        }
        window.addOnFrameMetricsAvailableListener(listener, Handler(worker.looper))
        onDispose {
            window.removeOnFrameMetricsAvailableListener(listener)
            worker.quitSafely()
        }
    }
    val mode = LocalRenderMode.current
    DisposableEffect(section, s, view, mode) {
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
internal fun PerformanceControls() {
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
    var expanded by remember { mutableStateOf(s != null) }
    Column(Modifier.fillMaxWidth()) {
        StageSettingRow(
            title = stringResource(R.string.navdiag_title),
            icon = MobileIcons.Info,
            current = expanded,
            onClick = { expanded = !expanded },
        ) {
            StageIcon(if (expanded) MobileIcons.KeyboardArrowDown else MobileIcons.KeyboardArrowRight, 16.dp, LocalStagePalette.current.muted)
        }
        if (expanded) {
            Text(
                stringResource(R.string.navdiag_info),
                style = stageText(12f, 500, lineHeight = 1.3f),
                color = LocalStagePalette.current.muted,
                modifier = Modifier.padding(horizontal = 14.dp, vertical = 6.dp),
            )
            val action = Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 4.dp)
            if (s == null) {
                StageButton(onClick = { session = NavSession() }, modifier = action,
                    text = stringResource(R.string.navdiag_start), style = StageButtonStyle.PRIMARY)
            } else if (s.running) {
                StageSettingRow(
                    title = stringResource(R.string.navdiag_overlay),
                    role = androidx.compose.ui.semantics.Role.Switch,
                    onClick = { s.overlay = !s.overlay },
                ) { StageSwitch(s.overlay) }
                StageButton(onClick = { s.stop() }, modifier = action,
                    text = stringResource(R.string.navdiag_stop), style = StageButtonStyle.PRIMARY)
            } else {
                StageButton(onClick = { export.launch(fileName) }, modifier = action,
                    text = stringResource(R.string.navdiag_export), style = StageButtonStyle.PRIMARY)
                StageButton(onClick = { session = null }, modifier = action,
                    text = stringResource(R.string.navdiag_clear), style = StageButtonStyle.SECONDARY)
            }
        }
    }
}
