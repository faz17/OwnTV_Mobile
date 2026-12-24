package tv.own.owntv.mobile.ui.nav

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.tween
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.graphics.graphicsLayer
import androidx.navigation.NavBackStackEntry
import kotlinx.coroutines.CompletableDeferred
import tv.own.owntv.mobile.ui.shell.LocalNavigationPrefs
import tv.own.owntv.mobile.ui.theme.LocalMobileMotion

internal fun shouldStage(previous: String?, next: String?): Boolean =
    previous != next && previous in browsingTabs && next in browsingTabs

internal class TabHistory {
    private var last: String? = null
    private var target: NavBackStackEntry? = null

    fun enter(entry: NavBackStackEntry?, route: String?) {
        if (route == last && entry === target) return
        target = if (shouldStage(last, route)) entry else null
        last = route
    }

    fun arriving(entry: NavBackStackEntry) = entry === target
}

@Composable
internal fun StagedTab(history: TabHistory, entry: NavBackStackEntry, content: @Composable () -> Unit) {
    val enabled = LocalNavigationPrefs.current?.staged == true && !LocalMobileMotion.current.instant
    val arriving = remember(entry) { history.arriving(entry) }
    if (!enabled || !arriving) {
        content()
        return
    }

    // The animation clock starts only after the new page has drawn once.
    // Read alpha in the layer block so ticks never recompose the screen.
    val drawn = remember(entry) { CompletableDeferred<Unit>() }
    val opacity = remember(entry) { Animatable(0.78f) }
    LaunchedEffect(entry) {
        drawn.await()
        opacity.animateTo(1f, tween(180, easing = FastOutSlowInEasing))
    }
    Box(
        Modifier.fillMaxSize()
            .graphicsLayer { alpha = opacity.value }
            .drawWithContent {
                drawContent()
                if (!drawn.isCompleted) drawn.complete(Unit)
            },
        propagateMinConstraints = true,
    ) { content() }
}
