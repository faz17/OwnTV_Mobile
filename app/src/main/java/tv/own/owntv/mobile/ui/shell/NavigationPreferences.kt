package tv.own.owntv.mobile.ui.shell

import android.content.Context
import android.os.Build
import android.view.WindowManager
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import tv.own.owntv.mobile.R
import tv.own.owntv.mobile.ui.stage.stageAccent

internal fun BarMode.usesRail(width: Int): Boolean = when (this) {
    BarMode.AUTO -> width >= 600
    BarMode.BOTTOM -> false
    else -> true
}

internal fun classifyDisplay(width: Int, height: Int, density: Int): DisplayKind =
    if (density > 0 && minOf(width, height).toLong() * 160 >= 600L * density) DisplayKind.INNER else DisplayKind.OUTER

internal enum class BarMode(val title: Int) {
    AUTO(R.string.nav_auto), BOTTOM(R.string.nav_bottom), LEFT(R.string.nav_left),
    RIGHT(R.string.nav_right), DRAWER(R.string.nav_drawer)
}
enum class RenderMode(val title: Int, val hint: Int) {
    QUALITY(R.string.nav_quality, R.string.nav_quality_info),
    BALANCED(R.string.nav_balanced, R.string.nav_balanced_info),
    FAST(R.string.nav_fast, R.string.nav_fast_info)
}
internal enum class DisplayKind(val title: Int) {
    OUTER(R.string.nav_external), INNER(R.string.nav_internal)
}

private enum class PreferenceKey { NAVIGATION, RENDER }

internal class NavigationPrefs(context: Context) {
    private val prefs = context.applicationContext.getSharedPreferences(PreferenceKey.NAVIGATION.name, Context.MODE_PRIVATE)
    private fun read(kind: DisplayKind): BarMode =
        BarMode.entries.firstOrNull { it.name == prefs.getString(kind.name, null) } ?: BarMode.AUTO
    var outer by mutableStateOf(read(DisplayKind.OUTER))
        private set
    var inner by mutableStateOf(read(DisplayKind.INNER))
        private set
    var mode by mutableStateOf(RenderMode.entries.firstOrNull { it.name == prefs.getString(PreferenceKey.RENDER.name, null) } ?: RenderMode.BALANCED)
        private set

    fun bar(kind: DisplayKind) = if (kind == DisplayKind.INNER) inner else outer

    fun choose(kind: DisplayKind, value: BarMode) {
        if (kind == DisplayKind.INNER) inner = value else outer = value
        prefs.edit().putString(kind.name, value.name).apply()
    }

    fun render(value: RenderMode) {
        mode = value
        prefs.edit().putString(PreferenceKey.RENDER.name, value.name).apply()
    }
}

internal val LocalNavigationPrefs = staticCompositionLocalOf<NavigationPrefs?> { null }
internal val LocalRenderMode = staticCompositionLocalOf { RenderMode.BALANCED }

@Composable
internal fun displayKind(): DisplayKind {
    val cfg = LocalConfiguration.current
    val context = LocalContext.current
    val metrics = if (Build.VERSION.SDK_INT >= 30) {
        context.getSystemService(WindowManager::class.java)?.maximumWindowMetrics?.bounds
    } else null
    return if (metrics != null && cfg.densityDpi > 0) {
        classifyDisplay(metrics.width(), metrics.height(), cfg.densityDpi)
    } else classifyDisplay(cfg.smallestScreenWidthDp, cfg.smallestScreenWidthDp, 160)
}

@Composable
internal fun NavigationOptions() {
    val prefs = LocalNavigationPrefs.current ?: return
    val active = displayKind()
    var expanded by remember { mutableStateOf(false) }
    Column(Modifier.fillMaxWidth().padding(horizontal = 12.dp)) {
        OutlinedButton(onClick = { expanded = !expanded }, modifier = Modifier.fillMaxWidth()) {
            Text(stringResource(R.string.nav_options))
        }
        if (expanded) {
            for (kind in DisplayKind.entries) {
                val bar = prefs.bar(kind)
                var menu by remember { mutableStateOf(false) }
                Text(stringResource(kind.title), style = MaterialTheme.typography.titleSmall)
                if (kind == active) Text(stringResource(R.string.nav_active), color = MaterialTheme.colorScheme.primary)
                Box {
                    FilledTonalButton(onClick = { menu = true }, modifier = Modifier.fillMaxWidth()) {
                        Text(stringResource(bar.title))
                    }
                    DropdownMenu(expanded = menu, onDismissRequest = { menu = false }) {
                        BarMode.entries.forEach { option ->
                            DropdownMenuItem(text = { Text(stringResource(option.title)) }, onClick = {
                                menu = false
                                prefs.choose(kind, option)
                            })
                        }
                    }
                }
                if (bar == BarMode.DRAWER) Text(stringResource(R.string.nav_hint), style = MaterialTheme.typography.bodySmall)
            }
            Text(stringResource(R.string.nav_preset), style = MaterialTheme.typography.titleMedium)
            RenderMode.entries.forEach { option ->
                Row(
                    Modifier.fillMaxWidth().clickable { prefs.render(option) }.padding(vertical = 8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    RadioButton(selected = option == prefs.mode, onClick = null)
                    Column(Modifier.weight(1f).padding(start = 12.dp)) {
                        Text(stringResource(option.title))
                        Text(stringResource(option.hint), style = MaterialTheme.typography.bodySmall)
                    }
                }
            }
        }
    }
}

@Composable
internal fun BoxScope.RailDrawer(open: Boolean, change: (Boolean) -> Unit, rail: @Composable () -> Unit) {
    val threshold = with(LocalDensity.current) { 16.dp.toPx() }
    BackHandler(enabled = open) { change(false) }
    if (open) {
        Box(Modifier.fillMaxSize().background(androidx.compose.ui.graphics.Color.Black.copy(alpha = 0.42f))
            .clickable(onClickLabel = stringResource(R.string.nav_dismiss)) { change(false) })
        Box(Modifier.align(androidx.compose.ui.AbsoluteAlignment.CenterLeft).safeDrawingPadding()) { rail() }
    } else {
        Box(
            Modifier.align(androidx.compose.ui.AbsoluteAlignment.CenterLeft)
                .width(32.dp).height(88.dp)
                .clickable(onClickLabel = stringResource(R.string.nav_handle)) { change(true) }
                .pointerInput(threshold) {
                    var dx = 0f
                    detectHorizontalDragGestures(onDragStart = { dx = 0f }) { event, amount ->
                        event.consume()
                        dx += amount
                        if (dx >= threshold) change(true)
                    }
                },
            contentAlignment = Alignment.Center,
        ) {
            Box(Modifier.width(6.dp).height(52.dp).background(stageAccent.accent, RoundedCornerShape(6.dp)))
        }
    }
}
