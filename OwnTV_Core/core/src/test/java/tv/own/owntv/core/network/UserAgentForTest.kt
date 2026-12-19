package tv.own.owntv.core.network

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** The identity a fetch sends: mxcontent.net (MixDrop CDN behind mega://) refuses the
 *  VLC UA by name — measured 2026-12-19, 403 to VLC and 206 to a Chrome UA on the
 *  identical URL — so it starts on the browser identity; everything else keeps the
 *  player identity panels expect, and a configured UA always wins. */
class UserAgentForTest {

    @Test
    fun `mxcontent shards are known UA blockers`() {
        assertTrue(HttpClient.knownBlocksDefaultUserAgent("https://s1.mxcontent.net/v.mp4?e=1"))
        assertTrue(HttpClient.knownBlocksDefaultUserAgent("https://mxcontent.net/v.mp4"))
        assertFalse(HttpClient.knownBlocksDefaultUserAgent("https://notmxcontent.net/v.mp4"))
        assertFalse(HttpClient.knownBlocksDefaultUserAgent("https://mxcontent.net.evil.example/v.mp4"))
        assertFalse(HttpClient.knownBlocksDefaultUserAgent("https://panel.example/live/1.ts"))
    }

    @Test
    fun `userAgentFor picks fallback only on known blockers`() {
        assertEquals(
            HttpClient.FALLBACK_USER_AGENT,
            HttpClient.userAgentFor("https://s1.mxcontent.net/v.mp4", null),
        )
        assertEquals(
            HttpClient.DEFAULT_USER_AGENT,
            HttpClient.userAgentFor("https://panel.example/live/1.ts", null),
        )
        assertEquals(HttpClient.DEFAULT_USER_AGENT, HttpClient.userAgentFor(null, null))
        assertEquals(
            "Custom/1.0",
            HttpClient.userAgentFor("https://s1.mxcontent.net/v.mp4", "Custom/1.0"),
        )
    }
}
