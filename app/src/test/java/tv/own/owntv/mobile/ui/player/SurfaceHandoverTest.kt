package tv.own.owntv.mobile.ui.player

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class SurfaceHandoverTest {
    private val handover = SurfaceHandover<String>()
    private var showing: String? = null

    private fun create(view: String) = handover.created(view) { showing = it }

    /** An engine lets go of a surface only while it is the one it draws on. */
    private fun destroy(view: String) =
        handover.destroyed(view, detach = { if (showing == it) showing = null }, attach = { showing = it })

    @Test
    fun theNewestViewTakesThePictureAndKeepsItWhenTheOldOneGoes() {
        create("preview")
        create("full screen")
        destroy("preview")
        assertEquals("full screen", showing)
    }

    @Test
    fun aViewThatComesAndGoesGivesThePictureBack() {
        create("preview")
        create("full screen")
        destroy("preview")
        create("rebuilt preview")
        destroy("rebuilt preview")
        assertEquals("full screen", showing)
    }

    @Test
    fun theLastViewLeavesNothingBehind() {
        create("full screen")
        destroy("full screen")
        assertNull(showing)
        create("full screen")
        assertEquals("full screen", showing)
    }
}
