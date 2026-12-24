package tv.own.owntv.mobile.ui.player

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class SourceQualityTest {
    @Test fun handlesRatesAndMissingValues() {
        assertEquals(SourceQuality("1920x1080", "50"), parseQuality("1920x1080", "50.0"))
        assertEquals(SourceQuality(null, "29.97"), parseQuality("", "30000/1001"))
        assertEquals(SourceQuality("720p", null), parseQuality("720p", "0/0"))
        assertNull(parseQuality("0x0", "NaN"))
        assertNull(parseQuality("null", "0"))
    }
}
