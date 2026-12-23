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
import androidx.compose.material3.*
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

private class FrameBucket {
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
    private val buckets = linkedMapOf<String?, FrameBucket>()
    private var intervalCount = 0
    private var intervalPeak = 0L

    @Synchronized fun enter(name: String?, rate: Float) {
        if (screen != name) changed = SystemClock.elapsedRealtime()
        screen = name
        if (rate > 0) hz = rate
    }

    @Synchronized fun record(ns: Long, dropped: Int, deadline: Long) {
        if (end != 0L || ns < 0) return
        val b = buckets.getOrPut(screen) { FrameBucket() }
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
        end = SystemClock.elapsedRealtime()
        running = false
    }

    @Synchronized fun report(resources: Resources): String = buildString {
        fun line(id: Int, value: Any) { append(resources.getString(id)).append(' ').appendLine(value) }
        line(R.string.navdiag_version, BuildConfig.VERSION_NAME)
        line(R.string.navdiag_duration, (if (end == 0L) SystemClock.elapsedRealtime() else end) - started)
        line(R.string.navdiag_rate, hz)
        line(R.string.navdiag_mem, peakHeap)
        for ((key, b) in buckets) {
            appendLine()
            line(R.string.navdiag_screen, key ?: resources.getString(R.string.navdiag_other))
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
            s.record(metrics.getMetric(FrameMetrics.TOTAL_DURATION), lost, budget)
        }
        window.addOnFrameMetricsAvailableListener(listener, Handler(worker.looper))
        onDispose {
            window.removeOnFrameMetricsAvailableListener(listener)
            worker.quitSafely()
        }
    }
    DisposableEffect(section, s, view) {
        s.enter(section, view.display?.refreshRate ?: 60f)
        onDispose { }
    }
    var reading by remember(s) { mutableStateOf(Triple(0L, 0L, 0L)) }
    LaunchedEffect(s) {
        var last = SystemClock.elapsedRealtime()
        while (s.running) {
            delay(1000)
            val now = SystemClock.elapsedRealtime()
            val sample = s.sample(now - last)
            if (s.overlay) reading = sample
            last = now
            if (now - s.started >= 600_000L) s.stop()
        }
    }
    if (s.overlay && !fullscreen) {
        Text(
            stringResource(R.string.navdiag_live, reading.first, reading.second, reading.third),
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
    Column(Modifier.fillMaxWidth().padding(horizontal = 12.dp)) {
        OutlinedButton(onClick = { expanded = !expanded }, modifier = Modifier.fillMaxWidth()) {
            Text(stringResource(R.string.navdiag_title))
        }
        if (expanded) {
            Text(stringResource(R.string.navdiag_info), style = MaterialTheme.typography.bodySmall)
            if (s == null) {
                Button(onClick = { session = NavSession() }) { Text(stringResource(R.string.navdiag_start)) }
            } else if (s.running) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(stringResource(R.string.navdiag_overlay), modifier = Modifier.weight(1f))
                    Switch(checked = s.overlay, onCheckedChange = { s.overlay = it })
                }
                Button(onClick = { s.stop() }) { Text(stringResource(R.string.navdiag_stop)) }
            } else {
                Button(onClick = { export.launch(fileName) }) {
                    Text(stringResource(R.string.navdiag_export))
                }
                TextButton(onClick = { session = null }) { Text(stringResource(R.string.navdiag_clear)) }
            }
        }
    }
}
