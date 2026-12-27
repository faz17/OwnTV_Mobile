package tv.own.owntv.mobile.playback

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import tv.own.owntv.player.MediaMeta
import tv.own.owntv.player.PlaybackEngine

/**
 * A channel no engine has the stream of yet, as the media session and the notification see it.
 *
 * Fetching a portal's link, or the first data of a saved copy, takes seconds. The card has to be up by then:
 * once the user has pressed Home, Android no longer lets the app start its service, and the channel would
 * begin behind the launcher with nothing to pause it. Everything but the name goes to [engine], which
 * already takes Play and Pause for the channel being opened.
 */
class OpeningEngine(
    private val engine: PlaybackEngine,
    meta: MediaMeta,
    override val isLiveContent: Boolean,
) : PlaybackEngine by engine {
    override val currentMeta: StateFlow<MediaMeta> = MutableStateFlow(meta)
}
