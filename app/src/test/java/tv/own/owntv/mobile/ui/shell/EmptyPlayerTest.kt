package tv.own.owntv.mobile.ui.shell

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class EmptyPlayerTest {
    @Test
    fun onlyCloseAfterTheLastItemAndPendingTuneAreGone() {
        assertFalse(playerIsEmpty(hasChannel = false, hasFilm = false, waiting = true))
        assertTrue(playerIsEmpty(hasChannel = false, hasFilm = false, waiting = false))
        assertFalse(playerIsEmpty(hasChannel = true, hasFilm = false, waiting = false))
        assertFalse(playerIsEmpty(hasChannel = false, hasFilm = true, waiting = false))
    }
}
