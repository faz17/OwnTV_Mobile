package tv.own.owntv.mobile.ui.screens.downloads

import tv.own.owntv.core.download.DownloadDestination.Step
import tv.own.owntv.core.download.DownloadServerProfile
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class DownloadBackTest {
    @Test
    fun cancelInsteadOfRequestingTheParentWhileBusy() {
        val server = DownloadServerProfile("id", "Server", "https://example.org", "")
        val folder = Step.Browse(server, listOf("folder"), emptyList())
        assertTrue(cancelOnBack(folder, busy = true))
        assertFalse(cancelOnBack(folder, busy = false))
        assertFalse(cancelOnBack(folder.copy(path = emptyList()), busy = true))
        assertFalse(cancelOnBack(Step.Choose, busy = true))
    }
}
