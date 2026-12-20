package tv.own.owntv.core.resolvers

import kotlinx.coroutines.runBlocking
import okhttp3.Interceptor
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import tv.own.owntv.core.network.HttpClient
import java.io.IOException
import java.util.Base64

/**
 * Scheme resolvers (filmeflix://, megafilmeshd1://, pobreflix://) with the HTTP hops
 * faked at the OkHttp layer, in the shapes the 2026-12-19 vettings proved. No network.
 */
class ResolversTest {

    /** Records every request URL; [handler] maps URL → (code, body). */
    private class FakeHttp(val handler: (String) -> Pair<Int, String>) {
        val requests = ArrayList<String>()
        val bodies = ArrayList<String>()

        fun client(): HttpClient {
            val http = OkHttpClient.Builder().addInterceptor(Interceptor { chain ->
                val request = chain.request()
                val url = request.url.toString()
                requests += url
                bodies += request.body?.let { body ->
                    val buffer = okio.Buffer()
                    body.writeTo(buffer)
                    buffer.readUtf8()
                } ?: ""
                val (code, text) = handler(url)
                Response.Builder()
                    .request(request)
                    .protocol(Protocol.HTTP_1_1)
                    .code(code).message("OK")
                    .body(text.toResponseBody(null))
                    .build()
            }).build()
            return HttpClient(http)
        }
    }

    // --- filmeflix:// ------------------------------------------------------

    @Test
    fun `filmeflix parse`() {
        assertEquals(
            FilmeFlixResolver.Parsed("movie", "5775", 3),
            FilmeFlixResolver.parse("filmeflix://movie/5775?nume=3"),
        )
        assertEquals(
            FilmeFlixResolver.Parsed("tv", "5494", 1),
            FilmeFlixResolver.parse("filmeflix://tv/5494?nume=1"),
        )
        assertEquals(1, FilmeFlixResolver.parse("filmeflix://movie/151")?.nume)
        assertNull(FilmeFlixResolver.parse("filmeflix://filme/151?nume=1"))
        assertNull(FilmeFlixResolver.parse("https://exemplo.com/filme.mp4"))
    }

    @Test
    fun `filmeflix resolve ajax embed master e cache`() = runBlocking {
        val agora = System.currentTimeMillis() / 1000
        val master = "https://prx-1.vmptp.online/hls2/x/master.m3u8?t=tok&s=$agora&e=43200&asn=1"
        val fake = FakeHttp { url ->
            when {
                url.contains("admin-ajax") ->
                    200 to """{"embed_url":"https://vidmoly.org/embed-abc.html","type":"iframe"}"""
                url.contains("vidmoly") -> 200 to """<script>var u="$master";</script>"""
                else -> 404 to ""
            }
        }
        val resolver = FilmeFlixResolver(fake.client())
        assertEquals(master, resolver.resolve("filmeflix://movie/5775?nume=3"))
        assertTrue(fake.bodies[0].contains("action=doo_player_ajax"))
        assertTrue(fake.bodies[0].contains("post=5775"))
        assertTrue(fake.bodies[0].contains("nume=3"))
        assertTrue(fake.bodies[0].contains("type=movie"))
        // Cache: second resolve inside the token window makes no new request.
        val antes = fake.requests.size
        assertEquals(master, resolver.resolve("filmeflix://movie/5775?nume=3"))
        assertEquals(antes, fake.requests.size)
    }

    @Test
    fun `filmeflix ajax 403 nao repete`() = runBlocking {
        val fake = FakeHttp { 403 to "Access denied." }
        try {
            FilmeFlixResolver(fake.client()).resolve("filmeflix://movie/151?nume=1")
            fail("403 devia falhar a fonte")
        } catch (expected: IOException) {
            assertEquals(1, fake.requests.size)
        }
    }

    // --- embedplayer (compartilhado) ---------------------------------------

    @Test
    fun `embedplayer idS prefere bloco do idioma`() {
        val dubId = "A".repeat(96)
        val legId = "B".repeat(96)
        val html = """
            <div class="players_select_items" lang="dub"><a idS="$dubId"></a></div>
            <div class="players_select_items" lang="leg"><a idS="$legId"></a></div>
        """.trimIndent()
        assertEquals(listOf(dubId), EmbedPlayerResolver.idSCandidates(html, "dub"))
        assertEquals(listOf(legId), EmbedPlayerResolver.idSCandidates(html, "leg"))
        assertEquals(listOf(dubId), EmbedPlayerResolver.idSCandidates(html, null))
        assertTrue(EmbedPlayerResolver.idSCandidates("<p>Nenhum Servidor Disponível</p>", "dub").isEmpty())
    }

    @Test
    fun `embedplayer codigo do stream json ou texto escapado`() {
        assertEquals(
            "abc123",
            EmbedPlayerResolver.embedCode(
                """{"resources":{"sources":[{"file":"https://embedplayer2.xyz/video/abc123"}]}}""",
            ),
        )
        assertEquals(
            "def456",
            EmbedPlayerResolver.embedCode("""{"x":"https:\/\/embedplayer2.xyz\/video\/def456"}"""),
        )
        assertNull(EmbedPlayerResolver.embedCode("""{"resources":{}}"""))
    }

    // --- megafilmeshd1:// ---------------------------------------------------

    @Test
    fun `megafilmeshd1 parse`() {
        assertEquals(
            MegaFilmesHd1Resolver.Parsed("filme", "lilo-stitch-2025", null, null),
            MegaFilmesHd1Resolver.parse("megafilmeshd1://filme/lilo-stitch-2025"),
        )
        assertEquals(
            MegaFilmesHd1Resolver.Parsed("serie", "breaking-bad", 1, 1),
            MegaFilmesHd1Resolver.parse("megafilmeshd1://serie/breaking-bad/1/1"),
        )
        assertNull(MegaFilmesHd1Resolver.parse("megafilmeshd1://serie/breaking-bad"))
        assertNull(MegaFilmesHd1Resolver.parse("megafilmeshd1://filme/x/1/1"))
        assertNull(MegaFilmesHd1Resolver.parse("megafilmeshd1://canal/x"))
    }

    @Test
    fun `megafilmeshd1 ids da pagina e do embedy`() {
        assertEquals(
            MegaFilmesHd1Resolver.Ids("552524", null),
            MegaFilmesHd1Resolver.idsDaPagina(
                """<iframe src="/player.php?type=filme&tmdb=552524&layout=2"></iframe>""",
            ),
        )
        assertEquals(
            MegaFilmesHd1Resolver.Ids(null, "tt34890576"),
            MegaFilmesHd1Resolver.idsDaPagina(
                """<iframe src="/player.php?type=filme&id=tt34890576"></iframe>""",
            ),
        )
        assertEquals(
            MegaFilmesHd1Resolver.Ids("1396", null),
            MegaFilmesHd1Resolver.idsDaPagina(
                """<button data-url="/player.php?type=serie&id=1396&season=1&episode=1">""",
            ),
        )
        val embedy = """
            <button data-src="https://domeflix.cv/embed/movie/552524"></button>
            <button data-src="https://embed.embedplayer.site/tt11655566"></button>
        """.trimIndent()
        assertEquals(
            MegaFilmesHd1Resolver.Ids("552524", "tt11655566"),
            MegaFilmesHd1Resolver.idsDoEmbedy(embedy),
        )
    }

    @Test
    fun `megafilmeshd1 resolve via domeflix`() = runBlocking {
        val expira = System.currentTimeMillis() / 1000 + 14400
        val mp4 = "https://cdn.domeflix.cv/movies/552524/source.mp4?expires=$expira&token=x"
        val fake = FakeHttp { url ->
            when {
                url.contains("megafilmeshd1.com/filme/") ->
                    200 to """<iframe src="/player.php?type=filme&tmdb=552524&layout=2">"""
                url.contains("domeflix.cv/api") ->
                    200 to """{"success":true,"data":{"videoUrl":"$mp4"}}"""
                url.contains("embedyplayer.xyz") ->
                    200 to """<button data-src="https://embed.embedplayer.site/tt11655566">"""
                else -> 404 to ""
            }
        }
        val resolver = MegaFilmesHd1Resolver(fake.client())
        assertEquals(mp4, resolver.resolve("megafilmeshd1://filme/lilo-stitch-2025"))
    }

    @Test
    fun `megafilmeshd1 domeflix 404 cai pro embedplayer`() = runBlocking {
        val expira = System.currentTimeMillis() / 1000 + 7200
        val master = "https://cdn.example/cdn/hls/abc/master.m3u8?md5=x&expires=$expira"
        val idS = "C".repeat(96)
        val fake = FakeHttp { url ->
            when {
                url.contains("megafilmeshd1.com/filme/") ->
                    200 to """<iframe src="/player.php?type=filme&tmdb=1022789&layout=2">"""
                url.contains("domeflix.cv/api") -> 404 to """{"error":"CONTENT_UNAVAILABLE"}"""
                url.contains("embedyplayer.xyz") ->
                    200 to """<button data-src="https://embed.embedplayer.site/tt22022452">"""
                url == "https://embed.embedplayer.site/tt22022452" ->
                    200 to """<div class="players_select_items" lang="dub"><a idS="$idS"></div>"""
                url.contains("embed.embedplayer.site/stream") ->
                    200 to """{"resources":{"sources":[{"file":"https://embedplayer2.xyz/video/cod1"}]}}"""
                url.contains("getVideo") -> 200 to """{"securedLink":"$master"}"""
                url == master -> 200 to "#EXTM3U\n#EXT-X-STREAM-INF:BANDWIDTH=1\n720p.m3u8\n"
                else -> 404 to ""
            }
        }
        val resolver = MegaFilmesHd1Resolver(
            fake.client(),
            EmbedPlayerResolver(fake.client()) { },
        )
        // Note: two FakeHttp clients share the handler; requests land in the same list
        // only for the first — assert on the result, which needs the whole chain.
        assertEquals(master, resolver.resolve("megafilmeshd1://filme/divertida-mente-2-2024"))
    }

    // --- pobreflix:// --------------------------------------------------------

    @Test
    fun `pobreflix parse`() {
        assertEquals(
            PobreflixResolver.Parsed("filme", "cara-de-barro", null, null, "dub"),
            PobreflixResolver.parse("pobreflix://filme/cara-de-barro?audio=dub"),
        )
        assertEquals(
            PobreflixResolver.Parsed("serie", "game-of-thrones", 1, 1, "leg"),
            PobreflixResolver.parse("pobreflix://serie/game-of-thrones/1/1?audio=leg"),
        )
        assertEquals(
            "dub",
            PobreflixResolver.parse("seriesflix://serie/x/2/3", "seriesflix")?.audio,
        )
        assertNull(PobreflixResolver.parse("pobreflix://serie/x"))
        assertNull(PobreflixResolver.parse("pobreflix://filme/x/1/1"))
    }

    @Test
    fun `pobreflix data-id da aba e base64`() {
        val html = """
            <div class="players_select_items" data-target="1">
              <div class="player_select_item" data-id="dyn:movie:1:vaiquecol"></div>
              <div class="player_select_item" data-id="dyn:movie:1:superflix"></div>
            </div>
            <div class="players_select_items" data-target="2">
              <div class="player_select_item" data-id="dyn:movie:1:vidsrc"></div>
            </div>
        """.trimIndent()
        assertEquals(
            listOf("dyn:movie:1:vaiquecol", "dyn:movie:1:superflix"),
            PobreflixResolver.dataIdsDaAba(html, "1"),
        )
        val embed = "https://vaiquecol.com/embed2/tt34890576"
        val b64 = Base64.getEncoder().encodeToString(embed.toByteArray())
        assertEquals(embed, PobreflixResolver.decodificarBase64(b64))
        assertNull(PobreflixResolver.decodificarBase64("!!!"))
        assertNull(PobreflixResolver.decodificarBase64(""))
    }

    @Test
    fun `pobreflix leg resolve via embedplayer`() = runBlocking {
        val expira = System.currentTimeMillis() / 1000 + 7200
        val master = "https://cdn.example/cdn/hls/abc/master.m3u8?md5=x&expires=$expira"
        val idS = "D".repeat(96)
        val fake = FakeHttp { url ->
            when {
                url.contains("pobreflixtv.channel/filme/") ->
                    200 to """<button data-url="https://plenoflu.com/movie/tt34890576">"""
                url == "https://embed.embedplayer.site/tt34890576" ->
                    200 to """<div class="players_select_items" lang="leg"><a idS="$idS"></div>"""
                url.contains("embed.embedplayer.site/stream") ->
                    200 to """{"resources":{"sources":[{"file":"https://embedplayer2.xyz/video/cod2"}]}}"""
                url.contains("getVideo") -> 200 to """{"securedLink":"$master"}"""
                else -> 404 to ""
            }
        }
        val http = fake.client()
        val resolver = PobreflixResolver(http, embedPlayer = EmbedPlayerResolver(http) { })
        assertEquals(master, resolver.resolve("pobreflix://filme/cara-de-barro?audio=leg"))
    }

    @Test
    fun `pobreflix dub via plenoflu getPlayer e scrape do embed`() = runBlocking {
        val embed = "https://vaiquecol.com/embed2/tt34890576"
        val b64 = Base64.getEncoder().encodeToString(embed.toByteArray())
        val hls = "https://cdn.example/hls/filme/master.m3u8?token=x"
        val fake = FakeHttp { url ->
            when {
                url.contains("pobreflixtv.channel/filme/") ->
                    200 to """<button data-url="https://plenoflu.com/movie/tt34890576">"""
                url == "https://plenoflu.com/movie/tt34890576" -> 200 to """
                    <script>player_token: '9999999999.hash'</script>
                    <div class="players_select_items" data-target="1">
                      <div class="player_select_item" data-id="dyn:movie:1:vaiquecol"></div>
                      <div class="player_select_item" data-id="dyn:movie:1:superflix"></div>
                    </div>
                    <div class="players_select_items" data-target="2">
                      <div class="player_select_item" data-id="dyn:movie:1:vidsrc"></div>
                    </div>
                """.trimIndent()
                url == "https://plenoflu.com/api" ->
                    200 to """{"data":{"video_url":"$b64","video_caption_url":""}}"""
                url == embed -> 200 to """<script>var src = "$hls";</script>"""
                else -> 404 to ""
            }
        }
        val http = fake.client()
        val resolver = PobreflixResolver(http, embedPlayer = EmbedPlayerResolver(http) { })
        assertEquals(hls, resolver.resolve("pobreflix://filme/cara-de-barro?audio=dub"))
        // getPlayer só pros itens da aba dub, na ordem da página.
        val apiBodies = fake.bodies.filter { it.contains("getPlayer") }
        assertEquals(2, apiBodies.size)
        assertTrue(apiBodies.none { it.contains("vidsrc") })
    }

    @Test
    fun `pobreflix dub episodio via getOptions`() = runBlocking {
        val hls = "https://cdn.example/hls/ep/master.m3u8"
        val fake = FakeHttp { url ->
            when {
                url.contains("pobreflixtv.channel/serie/") ->
                    200 to """<button data-url="https://plenoflu.com/tvshow/1399/1/1">"""
                url == "https://plenoflu.com/tvshow/1399/1/1" -> 200 to """
                    <script>TVSHOW_ID = 1399; TVSHOW_TOKEN = '9999999999.hash';
                    DIRECT_EPISODE_ID = 4242;</script>
                """.trimIndent()
                url == "https://plenoflu.com/api" -> 200 to """
                    {"data":{"options":[
                      {"ID":1,"type":1,"url":"https://vaiquecol.com/embed2/1399-1-1"},
                      {"ID":2,"type":2,"url":"https://vidsrc.sh/embed/tv/1399/1/1"}
                    ]}}
                """.trimIndent()
                url.contains("vaiquecol") -> 200 to """<source src="$hls">"""
                else -> 404 to ""
            }
        }
        val http = fake.client()
        val resolver = PobreflixResolver(http, embedPlayer = EmbedPlayerResolver(http) { })
        assertEquals(hls, resolver.resolve("pobreflix://serie/game-of-thrones/1/1?audio=dub"))
    }

    @Test
    fun `pobreflix dub embeds bloqueados falha limpo sem trocar audio`() = runBlocking {
        val embed = "https://vaiquecol.com/embed2/tt1"
        val b64 = Base64.getEncoder().encodeToString(embed.toByteArray())
        val fake = FakeHttp { url ->
            when {
                url.contains("pobreflixtv.channel/filme/") ->
                    200 to """<button data-url="https://plenoflu.com/movie/tt0000001">"""
                url == "https://plenoflu.com/movie/tt0000001" -> 200 to """
                    <script>player_token: '9999999999.hash'</script>
                    <div class="players_select_items" data-target="1">
                      <div class="player_select_item" data-id="dyn:movie:1:vaiquecol"></div>
                    </div>
                """.trimIndent()
                url == "https://plenoflu.com/api" ->
                    200 to """{"data":{"video_url":"$b64"}}"""
                url == embed -> 403 to "Your request was blocked."
                else -> 404 to ""
            }
        }
        val http = fake.client()
        val resolver = PobreflixResolver(http, embedPlayer = EmbedPlayerResolver(http) { })
        try {
            resolver.resolve("pobreflix://filme/x?audio=dub")
            fail("dub bloqueado devia falhar, não virar leg")
        } catch (expected: IOException) {
            assertTrue(expected.message!!.contains("dublado indisponível"))
        }
    }

    @Test
    fun `peliculaplay filme e episodio resolvem pelo NEXT_DATA`() = runBlocking {
        val media = "https://media-limit-xr8a2.peliculaplay.com/x/microframe-sd.m3u8?hdnts=exp=1999999999"
        fun pagina(url: String) = """<script id="__NEXT_DATA__" type="application/json">
            {"props":{"pageProps":{"mediaInfoList":[
              {"currentDefinition":"GROOT_LD","mediaUrl":"https://media-limit-xr8a2.peliculaplay.com/x/ld.m3u8"},
              {"currentDefinition":"GROOT_SD","mediaUrl":"$url"}
            ]}}}</script>""".trimIndent()
        val fake = FakeHttp { url ->
            when {
                url == "https://peliculaplay.com/pt/detail/movie/abc123" -> 200 to pagina(media)
                url == "https://peliculaplay.com/pt/detail/drama/xyz789/3" -> 200 to pagina(media)
                else -> 404 to ""
            }
        }
        val resolver = PeliculaplayResolver(fake.client())
        assertEquals(media, resolver.resolve("peliculaplay://movie/abc123"))
        assertEquals(media, resolver.resolve("peliculaplay://drama/xyz789/3"))
        // Cache: repetir o filme não busca de novo.
        assertEquals(media, resolver.resolve("peliculaplay://movie/abc123"))
        assertEquals(2, fake.requests.size)
    }

    @Test
    fun `peliculaplay cai pro dominio reserva e falha limpo sem media`() = runBlocking {
        val media = "https://media-limit-xr8a2.peliculaplay.com/x/microframe-sd.m3u8?hdnts=exp=1999999999"
        val fake = FakeHttp { url ->
            when {
                url.startsWith("https://peliculaplay.com/") -> 403 to "blocked"
                url == "https://ver.123pelicula.com/pt/detail/movie/abc123" ->
                    200 to """<script id="__NEXT_DATA__" type="application/json">
                        {"props":{"pageProps":{"mediaInfoList":[
                          {"currentDefinition":"GROOT_SD","mediaUrl":"$media"}]}}}</script>""".trimIndent()
                else -> 404 to ""
            }
        }
        val resolver = PeliculaplayResolver(fake.client())
        assertEquals(media, resolver.resolve("peliculaplay://movie/abc123"))

        val semMedia = PeliculaplayResolver(FakeHttp { 200 to "<html>sem dados</html>" }.client())
        try {
            semMedia.resolve("peliculaplay://movie/abc123")
            fail("sem mediaInfoList devia falhar limpo")
        } catch (expected: IOException) {
            assertTrue(expected.message!!.contains("não resolveu"))
        }
        assertNull(PeliculaplayResolver.parse("peliculaplay://movie/abc/2"))
    }

    // --- tvplay:// ---------------------------------------------------------

    @Test
    fun `tvplay resolve fresco e ignora item de apoio`() = runBlocking {
        val media = "https://d1-abc.cdn11embed.xyz/hbo/index.m3u8"
        val fake = FakeHttp { url ->
            if (url.endsWith("/stream/tv/tvplay:hbo.json")) {
                200 to """{"streams":[
                  {"name":"TVPlay (direto)","url":"$media",
                   "behaviorHints":{"proxyHeaders":{"request":{"User-Agent":"Chrome","Referer":"https://x.playerembcanais.com/hbo/"}}}},
                  {"name":"TVPlay","externalUrl":"https://livepix.gg/exemplo"}
                ],"cacheMaxAge":30}"""
            } else {
                404 to ""
            }
        }
        val resolver = TvPlayResolver(fake.client())
        assertEquals(media, resolver.resolve("tvplay://hbo"))
        // Sem cache: endereço gira ~30 s, repetir busca de novo.
        assertEquals(media, resolver.resolve("tvplay://hbo"))
        assertEquals(2, fake.requests.size)
        assertEquals("hbo", TvPlayResolver.parse("tvplay://HBO"))
        assertEquals("amazon-prime-02", TvPlayResolver.parse("tvplay://amazon-prime-02"))
        assertNull(TvPlayResolver.parse("tvplay://hbo/extra"))
        assertNull(TvPlayResolver.parse("tvplay://"))
    }

    @Test
    fun `tvplay sem stream falha limpo`() = runBlocking {
        val resolver = TvPlayResolver(FakeHttp { 200 to """{"streams":[]}""" }.client())
        try {
            resolver.resolve("tvplay://hbo")
            fail("sem stream devia falhar limpo")
        } catch (expected: IOException) {
            assertTrue(expected.message!!.contains("não resolveu"))
        }
    }

    // --- tvvio:// ----------------------------------------------------------

    @Test
    fun `tvvio resolve fresco e ignora item de apoio`() = runBlocking {
        val media = "https://c69e439124f3-tvvio.baby-beamup.club/hls/ae.m3u8?exp=1&sig=abc"
        val fake = FakeHttp { url ->
            if (url.endsWith("/stream/tv/ec:ae.json")) {
                200 to """{"streams":[
                  {"title":"AE (relay)","url":"$media"},
                  {"name":"Tvvio","externalUrl":"https://livepix.gg/exemplo"}
                ]}"""
            } else {
                404 to ""
            }
        }
        val resolver = TvVioResolver(fake.client())
        assertEquals(media, resolver.resolve("tvvio://ae"))
        // Sem cache: assinatura gira, repetir busca de novo.
        assertEquals(media, resolver.resolve("tvvio://ae"))
        assertEquals(2, fake.requests.size)
        assertEquals("ae", TvVioResolver.parse("tvvio://AE"))
        assertEquals("24h_chaves", TvVioResolver.parse("tvvio://24h_chaves"))
        assertNull(TvVioResolver.parse("tvvio://ae/extra"))
        assertNull(TvVioResolver.parse("tvvio://"))
    }

    @Test
    fun `tvvio sem stream falha limpo`() = runBlocking {
        val resolver = TvVioResolver(FakeHttp { 200 to """{"streams":[]}""" }.client())
        try {
            resolver.resolve("tvvio://ae")
            fail("sem stream devia falhar limpo")
        } catch (expected: IOException) {
            assertTrue(expected.message!!.contains("não resolveu"))
        }
    }

    // --- ntctv:// / guirepo:// / iracema:// --------------------------------

    @Test
    fun `ntctv resolve fresco`() = runBlocking {
        val media = "https://ntcstudios.com.br/ntctv/play/live/ntctv-br-band-fhd.m3u8?s=1"
        val fake = FakeHttp { url ->
            if (url.endsWith("/ntctv/stream/tv/ntctv-br-band-fhd.json")) {
                200 to """{"streams":[{"url":"$media"}]}"""
            } else 404 to ""
        }
        val resolver = NtcTvResolver(fake.client())
        assertEquals(media, resolver.resolve("ntctv://ntctv-br-band-fhd"))
        assertEquals(media, resolver.resolve("ntctv://ntctv-br-band-fhd"))
        assertEquals(2, fake.requests.size)
        assertEquals("ntctv-br-band-fhd", NtcTvResolver.parse("ntctv://NTCTV-BR-BAND-FHD"))
        assertNull(NtcTvResolver.parse("ntctv://a/b"))
        assertNull(NtcTvResolver.parse("ntctv://"))
    }

    @Test
    fun `guirepo resolve fresco e ignora item de apoio`() = runBlocking {
        val media = "https://vipwaytvcdn.multtv.tv.br:5444/band/index.m3u8"
        val fake = FakeHttp { url ->
            if (url.endsWith("/stream/channel/grtv:ch:band.json")) {
                200 to """{"streams":[
                  {"name":"TV a Cabo","url":"$media"},
                  {"name":"Apoio","externalUrl":"https://exemplo.invalid"}
                ]}"""
            } else 404 to ""
        }
        val resolver = GuiRepoResolver(fake.client())
        assertEquals(media, resolver.resolve("guirepo://band"))
        assertEquals(media, resolver.resolve("guirepo://band"))
        assertEquals(2, fake.requests.size)
        assertEquals("band-ba", GuiRepoResolver.parse("guirepo://BAND-BA"))
        assertNull(GuiRepoResolver.parse("guirepo://band/extra"))
        assertNull(GuiRepoResolver.parse("guirepo://"))
    }

    @Test
    fun `iracema resolve fresco so pelo numero`() = runBlocking {
        val media = "https://painel.exemplo.invalid/live/canal.m3u8"
        val fake = FakeHttp { url ->
            if (url.endsWith("/stream/tv/xtream-tv-source-clbtw-71764.json")) {
                200 to """{"streams":[{"url":"$media"}]}"""
            } else 404 to ""
        }
        val resolver = IracemaResolver(fake.client())
        assertEquals(media, resolver.resolve("iracema://71764"))
        assertEquals(media, resolver.resolve("iracema://71764"))
        assertEquals(2, fake.requests.size)
        assertEquals("71764", IracemaResolver.parse("iracema://71764"))
        assertNull(IracemaResolver.parse("iracema://abc"))
        assertNull(IracemaResolver.parse("iracema://"))
    }

    @Test
    fun `ntctv guirepo iracema sem stream falha limpo`() = runBlocking {
        val empty = FakeHttp { 200 to """{"streams":[]}""" }.client()
        for (resolve in listOf<suspend () -> String>(
            { NtcTvResolver(empty).resolve("ntctv://ntctv-br-band-fhd") },
            { GuiRepoResolver(empty).resolve("guirepo://band") },
            { IracemaResolver(empty).resolve("iracema://71764") },
        )) {
            try {
                resolve()
                fail("sem stream devia falhar limpo")
            } catch (expected: IOException) {
                assertTrue(expected.message!!.contains("não resolveu"))
            }
        }
    }
}
