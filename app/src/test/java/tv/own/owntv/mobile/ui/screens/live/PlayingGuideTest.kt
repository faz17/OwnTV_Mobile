package tv.own.owntv.mobile.ui.screens.live

import tv.own.owntv.core.database.entity.EpgProgrammeEntity
import tv.own.owntv.core.live.EpgNowNext
import tv.own.owntv.core.parser.XtEpgEntry
import org.junit.Assert.assertEquals
import org.junit.Assert.assertSame
import org.junit.Test

class PlayingGuideTest {
    @Test
    fun liveRefreshCannotReplaceReplay() {
        val replay = EpgProgrammeEntity(7L, 1L, "ch", 10L, 20L, "Replay", "Details")
        val live = EpgNowNext(XtEpgEntry("Live", null, 30L, 40L), XtEpgEntry("Next", null, 40L, 50L))
        val expected = EpgNowNext(XtEpgEntry("Replay", "Details", 10L, 20L, 7L), null)
        assertEquals(expected, playingGuide(null, replay))
        assertEquals(expected, playingGuide(live, replay))
        assertSame(live, playingGuide(live, null))
    }
}
