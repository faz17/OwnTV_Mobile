package tv.own.owntv.mobile.ui.nav

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class StagedTabTest {
    @Test fun onlyDistinctBrowsingTabs() {
        val home = MobileDestination.HOME.route
        val live = MobileDestination.LIVE.route
        val settings = MobileDestination.SETTINGS.route
        assertTrue(shouldStage(home, live))
        assertTrue(shouldStage(live, home))
        assertFalse(shouldStage(null, home))
        assertFalse(shouldStage(home, home))
        assertFalse(shouldStage(home, settings))
        assertFalse(shouldStage(settings, live))
    }
}
