package tv.own.owntv.mobile.cast

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import tv.own.owntv.core.model.HlsSupport
import tv.own.owntv.core.stalker.ReconnectUrlProvider

class CastTakeoverTest {
    private val request = CastRequest("spent", "Film", isLive = false)

    @Test
    fun releasePrecedesMintAndLiveStartsAtEdge() = runBlocking {
        var released = false
        val live = request.copy(isLive = true, freshLink = ReconnectUrlProvider {
            check(released)
            "fresh"
        })
        val result = live.forTakeover(4000) { released = true }
        assertEquals("fresh", result?.url)
        assertEquals(0L, result?.startPositionMs)
    }

    @Test
    fun aFilmKeepsItsPositionAndANormalUrl() = runBlocking {
        assertEquals(request.copy(startPositionMs = 4000), request.forTakeover(4000) {})
    }

    @Test
    fun failedMintNeverReplaysTheOldLink() = runBlocking {
        assertNull(request.copy(freshLink = ReconnectUrlProvider { null }).forTakeover(0) {})
        assertNull(request.copy(freshLink = ReconnectUrlProvider { error("offline") }).forTakeover(0) {})
    }

    @Test
    fun aLiveChannelIsOfferedByItsHlsAddress() {
        val ts = "http://tv.example/live/u/p/7.ts?token=a"
        assertEquals("http://tv.example/live/u/p/7.m3u8?token=a", castAddress(ts, HlsSupport.UNKNOWN))
        assertTrue(CastRequest(castAddress(ts, null), "Seven", isLive = true).castable())
    }

    @Test
    fun aProviderWithoutHlsKeepsAnAddressThatIsRefused() {
        val ts = "http://tv.example/live/u/p/7.ts"
        assertEquals(ts, castAddress(ts, HlsSupport.UNSUPPORTED))
        assertFalse(CastRequest(ts, "Seven", isLive = true).castable())
        assertFalse(CastRequest("http://tv.example/play/live.php?stream=7&extension=ts", "Seven", isLive = true).castable())
    }

    @Test
    fun aProtectedItemOrOneWithHeadersIsRefused() {
        assertFalse(request.copy(drm = true).castable())
        assertFalse(request.copy(httpHeaders = "Referer: http://tv.example").castable())
        assertTrue(request.castable())
    }

    @Test
    fun aRefusedItemIsKnownUnderANewLink() {
        assertEquals(request.item, request.copy(url = "fresh", startPositionMs = 9).item)
        assertFalse(request.item == request.copy(title = "Other").item)
    }

    @Test(expected = CancellationException::class)
    fun aNewTuneCancelsTheHandoff() {
        runBlocking { request.forTakeover(0) { throw CancellationException() } }
    }
}
