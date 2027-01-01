package tv.own.owntv.mobile.ui.player

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import tv.own.owntv.core.model.MediaType
import tv.own.owntv.mobile.ui.screens.library.RECORDING_ITEM_ID
import tv.own.owntv.mobile.ui.screens.library.VodPlayback

class FavoriteTargetTest {
    @Test
    fun `a channel, a film and an episode's show`() {
        assertEquals(MediaType.LIVE to 5L, favoriteTarget(5L, null))
        assertEquals(MediaType.MOVIE to 7L, favoriteTarget(null, VodPlayback(MediaType.MOVIE, 7L, "Film")))
        assertEquals(MediaType.SERIES to 3L, favoriteTarget(null, VodPlayback(MediaType.EPISODE, 9L, "S1 E1", seriesId = 3L)))
    }

    @Test
    fun `nothing to mark on a recording, a file or a downloaded episode`() {
        assertNull(favoriteTarget(null, VodPlayback(MediaType.LIVE, RECORDING_ITEM_ID, "Recording")))
        assertNull(favoriteTarget(null, VodPlayback(MediaType.MOVIE, -2L, "File")))
        assertNull(favoriteTarget(null, VodPlayback(MediaType.EPISODE, 9L, "S1 E1")))
        assertNull(favoriteTarget(null, null))
    }
}
