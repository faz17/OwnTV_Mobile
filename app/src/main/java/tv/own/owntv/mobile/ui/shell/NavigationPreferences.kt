package tv.own.owntv.mobile.ui.shell

import android.content.Context
import androidx.compose.runtime.*
import androidx.compose.ui.res.stringResource
import tv.own.owntv.mobile.R
import tv.own.owntv.mobile.ui.components.MobileIcons
import tv.own.owntv.mobile.ui.screens.settings.SettingsChoice
import tv.own.owntv.mobile.ui.screens.settings.SettingsChoiceSheet
import tv.own.owntv.mobile.ui.stage.StageChevron
import tv.own.owntv.mobile.ui.stage.StageRowValue
import tv.own.owntv.mobile.ui.stage.StageSettingRow

enum class RenderMode(val title: Int, val hint: Int) {
    QUALITY(R.string.nav_quality, R.string.nav_quality_info),
    BALANCED(R.string.nav_balanced, R.string.nav_balanced_info),
    FAST(R.string.nav_fast, R.string.nav_fast_info)
}
private enum class PreferenceKey { NAVIGATION, RENDER }

internal class NavigationPrefs(context: Context) {
    private val prefs = context.applicationContext.getSharedPreferences(PreferenceKey.NAVIGATION.name, Context.MODE_PRIVATE)
    var mode by mutableStateOf(RenderMode.entries.firstOrNull { it.name == prefs.getString(PreferenceKey.RENDER.name, null) } ?: RenderMode.BALANCED)
        private set

    fun render(value: RenderMode) {
        mode = value
        prefs.edit().putString(PreferenceKey.RENDER.name, value.name).apply()
    }
}

internal val LocalNavigationPrefs = staticCompositionLocalOf<NavigationPrefs?> { null }
internal val LocalRenderMode = staticCompositionLocalOf { RenderMode.BALANCED }

@Composable
internal fun NavigationOptions() {
    val prefs = LocalNavigationPrefs.current ?: return
    var open by remember { mutableStateOf(false) }
    val title = stringResource(R.string.nav_preset)
    StageSettingRow(title = title, icon = MobileIcons.Tune, onClick = { open = true }) {
        StageRowValue(stringResource(prefs.mode.title), StageChevron.DOWN)
    }
    if (open) {
        SettingsChoiceSheet(
            title = title,
            choices = RenderMode.entries.map { SettingsChoice(it, stringResource(it.title), stringResource(it.hint)) },
            selected = prefs.mode,
            onSelect = prefs::render,
            onDismiss = { open = false },
        )
    }
}
