package tv.own.owntv.features.shell.components

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** Source labels on the details page: only what the list declared, never invented. */
class VodSourcesTest {

    private fun option(label: String?, url: String, manifest: String? = null) =
        VodSourceOption(label, url, manifest)

    @Test fun `declared quality and audio are parsed`() {
        val parts = vodSourceLabelParts(option("HD · leg", "http://h/f.mp4"))
        assertEquals(listOf(VodSourceAudio.SUBTITLED), parts.audio)
        assertEquals("hd", parts.quality)

        val dubbed = vodSourceLabelParts(option("720p dub", "http://h/f.mp4"))
        assertEquals(listOf(VodSourceAudio.DUBBED), dubbed.audio)
        assertEquals("720p", dubbed.quality)

        assertEquals("4k", vodSourceLabelParts(option("4k", "http://h/f.mkv")).quality)
        assertEquals("fhd", vodSourceLabelParts(option("Full HD dublado", "http://h/f.mkv")).quality)
        assertEquals(
            listOf(VodSourceAudio.DUBBED),
            vodSourceLabelParts(option("Full HD dublado", "http://h/f.mkv")).audio,
        )
        assertEquals(
            listOf(VodSourceAudio.SUBTITLED),
            vodSourceLabelParts(option("legendado", "http://h/f.mkv")).audio,
        )
    }

    @Test fun `nothing declared means nothing shown`() {
        val none = vodSourceLabelParts(option(null, "http://h/f.mp4"))
        assertTrue(none.audio.isEmpty())
        assertNull(none.quality)

        val blank = vodSourceLabelParts(option("  ", "http://h/f.mp4"))
        assertTrue(blank.audio.isEmpty())
        assertNull(blank.quality)

        // A quality-only label must not gain an audio, and vice versa.
        assertTrue(vodSourceLabelParts(option("1080p", "http://h/f.mp4")).audio.isEmpty())
        assertNull(vodSourceLabelParts(option("dub", "http://h/f.mp4")).quality)
    }

    @Test fun `mega url audio counts as declared when the label is missing`() {
        // Rows synced before source labels existed carry the audio only in the URL.
        assertEquals(
            listOf(VodSourceAudio.DUBBED),
            vodSourceLabelParts(option(null, "mega://123?audio=dub")).audio,
        )
        assertEquals(
            listOf(VodSourceAudio.SUBTITLED),
            vodSourceLabelParts(option(null, "mega://123?x=1&audio=leg")).audio,
        )
        // Unknown audio values and non-mega URLs declare nothing.
        assertTrue(vodSourceLabelParts(option(null, "mega://123?audio=dual")).audio.isEmpty())
        assertTrue(vodSourceLabelParts(option(null, "http://h/f.mp4?audio=dub")).audio.isEmpty())
        // A declared label wins over the URL.
        assertEquals(
            listOf(VodSourceAudio.SUBTITLED),
            vodSourceLabelParts(option("leg", "mega://123?audio=dub")).audio,
        )
    }

    @Test fun `reserve flag is carried, audio still only what was declared`() {
        // A twin from another playlist is the reserve; its own block sources are not.
        val reserve = VodSourceOption("720p dub", "http://h/f.mp4", isReserve = true)
        assertTrue(reserve.isReserve)
        assertEquals(listOf(VodSourceAudio.DUBBED), vodSourceLabelParts(reserve).audio)
        // Undeclared audio stays undeclared even on a reserve (label: plain "Reserva").
        assertTrue(vodSourceLabelParts(VodSourceOption(null, "http://h/f.mp4", isReserve = true)).audio.isEmpty())
        assertTrue(!VodSourceOption("dub", "mega://1?audio=dub").isReserve)
    }

    @Test fun `failover continues after the picked source and wraps`() {
        assertEquals(listOf(1, 2, 3), vodFailoverOrderAfter(4, 0))
        assertEquals(listOf(3, 0, 1), vodFailoverOrderAfter(4, 2))
        assertEquals(listOf(0, 1, 2), vodFailoverOrderAfter(4, 3))
        assertEquals(emptyList<Int>(), vodFailoverOrderAfter(1, 0))
        assertEquals(emptyList<Int>(), vodFailoverOrderAfter(0, 0))
        assertEquals(emptyList<Int>(), vodFailoverOrderAfter(3, 5))
    }

    @Test fun `automatic failover walk is bounded, manual list is not`() {
        // Picked source + 3 reserves, then the honest error — however many twins exist.
        assertTrue(vodAutoFailoverAllowed(0))
        assertTrue(vodAutoFailoverAllowed(MAX_AUTO_FAILOVER_SOURCES - 2))
        assertFalse(vodAutoFailoverAllowed(MAX_AUTO_FAILOVER_SOURCES - 1))
        assertEquals(4, MAX_AUTO_FAILOVER_SOURCES)
    }

    @Test fun `origin name comes from scheme or direct host`() {
        assertEquals("Mega", vodSourceOrigin("mega://123?audio=dub"))
        assertEquals("Gold", vodSourceOrigin("gold://123"))
        assertEquals("Peliculaplay", vodSourceOrigin("peliculaplay://movie/1"))
        assertEquals("TVPlay", vodSourceOrigin("tvplay://hbo"))
        assertEquals("Pobreflix", vodSourceOrigin("pobreflix://1"))
        assertEquals("Seriesflix", vodSourceOrigin("seriesflix://1"))
        assertEquals("Filmeflix", vodSourceOrigin("filmeflix://1"))
        assertEquals("MegafilmesHD1", vodSourceOrigin("megafilmeshd1://1"))
        assertEquals("Direto · cdn.exemplo.com", vodSourceOrigin("https://www.cdn.exemplo.com:8080/f.mp4?token=x"))
        assertEquals("Direto", vodSourceOrigin(""))
    }

    @Test fun `remembered source leads, rest keeps order`() {
        val sources = listOf("mega://1", "peliculaplay://2", "https://h/f.mp4")
        assertEquals(
            listOf("peliculaplay://2", "mega://1", "https://h/f.mp4"),
            vodRememberedFirst(sources, "peliculaplay://2") { it },
        )
        assertEquals(sources, vodRememberedFirst(sources, "mega://1") { it })
        assertEquals(sources, vodRememberedFirst(sources, "mega://gone") { it })
        assertEquals(sources, vodRememberedFirst(sources, null) { it })
    }

    @Test fun `source test verdict with fake resolver`() = kotlinx.coroutines.runBlocking {
        // Resolves and answers: OK.
        assertEquals(
            VodSourceTestState.OK,
            vodTestSource("mega://1", resolve = { "https://cdn/f.mp4" }, probe = { 206 }),
        )
        // Resolve failure never probes: FAILED.
        var probed = false
        assertEquals(
            VodSourceTestState.FAILED,
            vodTestSource("mega://1", resolve = { null }, probe = { probed = true; 200 }),
        )
        assertFalse(probed)
        // Resolved but refused / silent: FAILED.
        assertEquals(
            VodSourceTestState.FAILED,
            vodTestSource("https://h/f.mp4", resolve = { it }, probe = { 403 }),
        )
        assertEquals(
            VodSourceTestState.FAILED,
            vodTestSource("https://h/f.mp4", resolve = { it }, probe = { null }),
        )
        // HEAD refused but endpoint alive counts as OK at verdict level.
        assertEquals(VodSourceTestState.OK, vodSourceTestVerdict("https://h/f.m3u8", 405))
    }

    @Test fun `flow detail test play remember reopen`() = kotlinx.coroutines.runBlocking {
        // Detail list as synced, test verdicts per source, the one that played
        // is remembered, and reopening puts it first with the rest in order.
        val detail = listOf("mega://1?audio=dub", "peliculaplay://2", "https://h/f.mp4")
        val verdicts = detail.map { url ->
            vodTestSource(
                url,
                resolve = { if (it.startsWith("mega://")) null else "https://cdn/f.mp4" },
                probe = { 200 },
            )
        }
        assertEquals(
            listOf(VodSourceTestState.FAILED, VodSourceTestState.OK, VodSourceTestState.OK),
            verdicts,
        )
        val remembered = detail[1]
        val reopened = vodRememberedFirst(detail, remembered) { it }
        assertEquals(remembered, reopened.first())
        assertEquals(listOf(detail[0], detail[2]), reopened.drop(1))
        assertEquals("Peliculaplay", vodSourceOrigin(reopened.first()))
    }
}
