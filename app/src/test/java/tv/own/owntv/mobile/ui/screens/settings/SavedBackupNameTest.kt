package tv.own.owntv.mobile.ui.screens.settings

import org.junit.Assert.assertEquals
import org.junit.Test

class SavedBackupNameTest {
    @Test
    fun usesTheProviderNameEvenWhenTheDocumentIdIsOpaque() {
        assertEquals("Backup (2).own", savedBackupName("Backup (2).own", "1234"))
        assertEquals("Saved.own", savedBackupName("", "primary:Documents/Saved.own"))
    }
}
