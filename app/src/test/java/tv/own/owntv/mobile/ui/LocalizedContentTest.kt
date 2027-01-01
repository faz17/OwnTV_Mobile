package tv.own.owntv.mobile.ui

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class LocalizedContentTest {
    @Test
    fun scriptChangeWaitsForMultiviewToClose() {
        assertFalse(shouldRecreateForScript("Latn", "Arab", multiviewOpen = true))
        assertTrue(shouldRecreateForScript("Latn", "Arab", multiviewOpen = false))
    }

    @Test
    fun returningToTheOriginalScriptBeforeClosingNeedsNoRebuild() {
        assertFalse(shouldRecreateForScript("Latn", "Arab", multiviewOpen = true))
        assertFalse(shouldRecreateForScript("Latn", "Latn", multiviewOpen = false))
    }
}
