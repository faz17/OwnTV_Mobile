package tv.own.owntv.mobile.ui.components

import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.runtime.*
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.Dp
import coil3.SingletonImageLoader
import coil3.request.ImageRequest
import coil3.request.allowHardware
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.collectLatest

/** Prefetch only adjacent artwork. Do not fetch more pages or keep inactive screens alive. */
@Composable
internal fun WarmArtwork(
    state: LazyListState,
    width: Dp,
    height: Dp,
    logo: Boolean = false,
    urlAt: (Int) -> String?,
) {
    val context = LocalContext.current.applicationContext
    val density = LocalDensity.current
    val latest by rememberUpdatedState(urlAt)
    LaunchedEffect(state, density, width, height, logo, context) {
        val loader = SingletonImageLoader.get(context)
        val w = with(density) { width.roundToPx() }
        val h = with(density) { height.roundToPx() }
        snapshotFlow {
            val info = state.layoutInfo
            val backwards = state.lastScrolledBackward
            val edge = if (backwards) info.visibleItemsInfo.firstOrNull() else info.visibleItemsInfo.lastOrNull()
            if (edge == null) emptyList() else (1..2).mapNotNull { distance ->
                val index = edge.index + if (backwards) -distance else distance
                if (index in 0 until info.totalItemsCount) latest(index)?.takeIf { it.isNotBlank() } else null
            }
        }.collectLatest { urls ->
            // Cancel during fast flings and when a rail leaves composition.
            delay(100)
            for (url in urls.distinct()) {
                val request = ImageRequest.Builder(context).data(url).size(w, h)
                if (logo) request.allowHardware(false)
                loader.execute(request.build())
            }
        }
    }
}
