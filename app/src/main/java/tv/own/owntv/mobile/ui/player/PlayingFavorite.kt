package tv.own.owntv.mobile.ui.player

import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.launch
import org.koin.compose.koinInject
import tv.own.owntv.core.database.entity.ChannelEntity
import tv.own.owntv.core.model.MediaType
import tv.own.owntv.mobile.ui.screens.ContentActions
import tv.own.owntv.mobile.ui.screens.library.VodPlayback

/** Favourite, for what is playing: whether it is one, and the switch. */
internal class PlayingFavorite(val marked: Boolean, val toggle: () -> Unit)

/** The favourite button of what is playing, or null when there is nothing to mark. */
@Composable
internal fun rememberPlayingFavorite(
    channel: ChannelEntity?,
    film: VodPlayback?,
    actions: ContentActions = koinInject(),
): PlayingFavorite? {
    val scope = rememberCoroutineScope()
    val target = favoriteTarget(channel?.id, film)
    val ids by remember(target?.first) {
        target?.let { actions.favoriteIds(it.first) } ?: flowOf(emptySet())
    }.collectAsStateWithLifecycle(emptySet())
    val (type, id) = target ?: return null
    return PlayingFavorite(marked = id in ids, toggle = { scope.launch { actions.toggleFavorite(type, id) } })
}

/**
 * What Favourite marks: the channel, the film, or for an episode the show it is from, because an episode is
 * never a favourite on its own. Null for a recording or a file on the phone, which are no catalogue item, and
 * for a downloaded episode, which does not say which show it is from.
 */
internal fun favoriteTarget(channelId: Long?, film: VodPlayback?): Pair<MediaType, Long>? = when {
    channelId != null -> MediaType.LIVE to channelId
    film == null || film.itemId < 0 -> null
    film.mediaType == MediaType.EPISODE -> film.seriesId?.let { MediaType.SERIES to it }
    else -> film.mediaType to film.itemId
}
