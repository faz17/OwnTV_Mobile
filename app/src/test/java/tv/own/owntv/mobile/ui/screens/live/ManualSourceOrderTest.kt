package tv.own.owntv.mobile.ui.screens.live

import org.junit.Assert.*
import org.junit.Test

class ManualSourceOrderTest {
    @Test fun manualChoiceAdvancesInOrderWithoutWrapping() {
        val order = ManualSourceOrder(listOf(10, 20, 30, 40, 50), 30)
        assertEquals(30, order.current)
        assertTrue(order.isEarlier(10))
        assertTrue(order.advance())
        assertEquals(40, order.current)
        assertTrue(order.advance())
        assertEquals(50, order.current)
        assertFalse(order.advance())
        assertEquals(50, order.current)
    }

    @Test fun serverFailoverCannotMoveCursorBackward() {
        val order = ManualSourceOrder(listOf(1, 2, 3, 4), 2)
        assertTrue(order.observeForward(4))
        assertFalse(order.observeForward(1))
        assertFalse(order.observeForward(null))
        assertFalse(order.observeForward(99))
        assertTrue(order.isEarlier(1))
        assertEquals(4, order.current)
    }
}
