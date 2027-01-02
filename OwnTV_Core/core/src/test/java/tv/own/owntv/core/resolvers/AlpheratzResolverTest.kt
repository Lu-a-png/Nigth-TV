package tv.own.owntv.core.resolvers

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/** Alpheratz: parse do esquema e escolha de variante do mestre (sem rede). */
class AlpheratzResolverTest {

    @Test
    fun parseAlpheratzComDuracao() {
        val p = AlpheratzResolver.parse("alpheratz://dailymotion/x1zkbno?audio=dub&dur=1320")
        assertEquals("x1zkbno", p?.id)
        assertEquals(1320L, p?.durEsperada)
    }

    @Test
    fun parseRascunhoAntigoESemPrefixo() {
        assertEquals("x86v3cu", AlpheratzResolver.parse("fantomas://dailymotion/x86v3cu")?.id)
        assertEquals("x86v3cu", AlpheratzResolver.parse("alpheratz://x86v3cu")?.id)
    }

    @Test
    fun youtubeNaoEDaqui() {
        assertNull(AlpheratzResolver.parse("fantomas://youtube/kxE8PrNDmQU"))
        assertNull(AlpheratzResolver.parse("alpheratz://"))
        assertNull(AlpheratzResolver.parse("https://example.com/video/x1zkbno"))
    }

    @Test
    fun varianteAte720ComAudioEmbutido() {
        val mestre = """
            #EXTM3U
            #EXT-X-STREAM-INF:BANDWIDTH=800000,RESOLUTION=640x360
            https://vod.cf.dmcdn.net/sec2(a)/video/x1/360.m3u8
            #EXT-X-STREAM-INF:BANDWIDTH=2500000,RESOLUTION=1280x720
            https://vod.cf.dmcdn.net/sec2(b)/video/x1/720.m3u8
            #EXT-X-STREAM-INF:BANDWIDTH=5000000,RESOLUTION=1920x1080
            https://vod.cf.dmcdn.net/sec2(c)/video/x1/1080.m3u8
        """.trimIndent()
        val escolha = AlpheratzResolver.escolherVariante(
            mestre, "https://cdndirector.dailymotion.com/cdn/manifest/video/x1.m3u8?sec=z",
        )
        assertEquals(720, escolha?.altura)
        assertEquals("https://vod.cf.dmcdn.net/sec2(b)/video/x1/720.m3u8", escolha?.url)
        assertNull(escolha?.audioUrl)
    }

    @Test
    fun audioSeparadoVaiJunto() {
        val mestre = """
            #EXTM3U
            #EXT-X-MEDIA:TYPE=AUDIO,GROUP-ID="group_A2",NAME="und",URI="https://vod.cf.dmcdn.net/audio.m3u8"
            #EXT-X-STREAM-INF:BANDWIDTH=2500000,RESOLUTION=1280x720,AUDIO="group_A2"
            https://vod.cf.dmcdn.net/video.m3u8
        """.trimIndent()
        val escolha = AlpheratzResolver.escolherVariante(
            mestre, "https://cdndirector.dailymotion.com/cdn/manifest/video/x1.m3u8?sec=z",
        )
        assertEquals("https://vod.cf.dmcdn.net/audio.m3u8", escolha?.audioUrl)
    }

    @Test
    fun semVarianteAteTetoPegaMenorAcima() {
        val mestre = """
            #EXTM3U
            #EXT-X-STREAM-INF:BANDWIDTH=9000000,RESOLUTION=2560x1440
            https://vod.cf.dmcdn.net/1440.m3u8
            #EXT-X-STREAM-INF:BANDWIDTH=5000000,RESOLUTION=1920x1080
            https://vod.cf.dmcdn.net/1080.m3u8
        """.trimIndent()
        val escolha = AlpheratzResolver.escolherVariante(mestre, "https://example.com/m.m3u8")
        assertEquals(1080, escolha?.altura)
    }
}
