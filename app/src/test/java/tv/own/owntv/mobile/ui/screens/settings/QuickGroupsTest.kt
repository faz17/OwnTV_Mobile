package tv.own.owntv.mobile.ui.screens.settings

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class QuickGroupsTest {
    @Test fun resolvesPinsBySourceGroup() {
        assertEquals(SettingsGroup.SOUND, quickGroup("vp_audio_lang"))
        assertEquals(SettingsGroup.APP, quickGroup("NAV_DIAGNOSTICS"))
        assertEquals(SettingsGroup.SOURCES, quickGroup("tab_EPG"))
        assertEquals(SettingsGroup.LIVE, quickGroup("vp_live_preview"))
        assertEquals(SettingsGroup.PICTURE, quickGroup("vp_hdr"))
        assertNull(quickGroup("future_pin"))
    }
}
