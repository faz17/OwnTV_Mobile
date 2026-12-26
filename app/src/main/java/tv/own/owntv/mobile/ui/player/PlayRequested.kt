package tv.own.owntv.mobile.ui.player

import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import tv.own.owntv.player.PlaybackEngine
import tv.own.owntv.player.playRequestedUpdates

/** What a Play/Pause button shows: Pause from the tune on, not from the first picture. */
@Composable
internal fun rememberPlayRequested(engine: PlaybackEngine): Boolean {
    val updates = remember(engine) { engine.playRequestedUpdates() }
    val requested by updates.collectAsStateWithLifecycle(engine.playRequested)
    return requested
}
