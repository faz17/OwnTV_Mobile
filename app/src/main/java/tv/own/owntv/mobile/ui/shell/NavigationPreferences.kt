package tv.own.owntv.mobile.ui.shell

import android.content.Context
import androidx.compose.runtime.*
import tv.own.owntv.mobile.R

enum class RenderMode(val title: Int, val hint: Int) {
    QUALITY(R.string.nav_quality, R.string.nav_quality_info),
    BALANCED(R.string.nav_balanced, R.string.nav_balanced_info),
    FAST(R.string.nav_fast, R.string.nav_fast_info)
}
private enum class PreferenceKey { NAVIGATION, RENDER, STAGED }

internal class NavigationPrefs(context: Context) {
    private val prefs = context.applicationContext.getSharedPreferences(PreferenceKey.NAVIGATION.name, Context.MODE_PRIVATE)
    var mode by mutableStateOf(RenderMode.entries.firstOrNull { it.name == prefs.getString(PreferenceKey.RENDER.name, null) } ?: RenderMode.BALANCED)
        private set

    var staged by mutableStateOf(prefs.getBoolean(PreferenceKey.STAGED.name, true))
        private set

    fun stageTabs(value: Boolean) {
        staged = value
        prefs.edit().putBoolean(PreferenceKey.STAGED.name, value).apply()
    }

    fun render(value: RenderMode) {
        mode = value
        prefs.edit().putString(PreferenceKey.RENDER.name, value.name).apply()
    }
}

internal val LocalNavigationPrefs = staticCompositionLocalOf<NavigationPrefs?> { null }
internal val LocalRenderMode = staticCompositionLocalOf { RenderMode.BALANCED }
