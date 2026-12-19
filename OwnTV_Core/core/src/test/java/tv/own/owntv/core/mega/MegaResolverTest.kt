package tv.own.owntv.core.mega

import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class MegaResolverTest {

    @Test
    fun `parse mega url`() {
        assertEquals("87271" to "dub", MegaResolver.parse("mega://87271"))
        assertEquals("87271" to "dub", MegaResolver.parse("mega://87271?audio=dub"))
        assertEquals("87271" to "leg", MegaResolver.parse("mega://87271?audio=leg"))
        assertEquals("168" to "dub", MegaResolver.parse("mega://168?audio=outro"))
        assertNull(MegaResolver.parse("https://exemplo.com/filme.mp4"))
        assertNull(MegaResolver.parse("mega://abc"))
    }

    @Test
    fun `parse gold mesmo id outro dominio primario`() {
        assertEquals(
            MegaResolver.Parsed("gold", "93224", "leg"),
            MegaResolver.parseEsquema("gold://93224?audio=leg"),
        )
        assertEquals(
            MegaResolver.Parsed("mega", "93224", "dub"),
            MegaResolver.parseEsquema("mega://93224"),
        )
        assertNull(MegaResolver.parseEsquema("gold://abc"))
    }

    @Test
    fun `bases dos players vem do json`() {
        val json = org.json.JSONObject(
            """{"players":[
                {"label":"MixDrop","url":"https://mxdrop.st/e/"},
                {"label":"Byse","url":"https://bysebuho.com/e/"}
            ]}""",
        )
        assertEquals("https://mxdrop.st/e/", MegaResolver.basesDosPlayers(json)["mixdrop"])
        assertEquals("https://bysebuho.com/e/", MegaResolver.basesDosPlayers(json)["byse"])
    }

    @Test
    fun `gold cai pro dominio reserva quando primario falha`() = runBlocking {
        val pedidos = ArrayList<String>()
        val http = okhttp3.OkHttpClient.Builder().addInterceptor { chain ->
            val url = chain.request().url.toString()
            pedidos += url
            val (code, body) = when {
                url.contains("pobreflixtv.gold") -> 500 to "fora"
                url.contains("playerData") -> 200 to
                    """{"servers_dub":"mixdrop=abc123",
                        "players":[{"label":"MixDrop","url":"https://mxdrop.st/e/"}]}"""
                else -> 200 to
                    """eval(function(p,a,c,k,e,d){}('MDCore.wurl="https://cdn.example/v.mp4?e=9999999999"',10,1,'x'.split('|')))"""
            }
            okhttp3.Response.Builder()
                .request(chain.request())
                .protocol(okhttp3.Protocol.HTTP_1_1)
                .code(code).message("OK")
                .body(with(okhttp3.ResponseBody.Companion) { body.toResponseBody(null) })
                .build()
        }.build()
        val resolver = MegaResolver(tv.own.owntv.core.network.HttpClient(http))
        assertEquals(
            "https://cdn.example/v.mp4?e=9999999999",
            resolver.resolve("gold://93224?audio=dub"),
        )
        // Primário gold primeiro, reserva mega depois, embed por último.
        assertTrue(pedidos[0].contains("pobreflixtv.gold"))
        assertTrue(pedidos[1].contains("megafilmeshd.city"))
        assertTrue(pedidos[2].contains("mxdrop.st/e/abc123"))
    }

    @Test
    fun `cache reaproveitado entre mega e gold do mesmo titulo`() = runBlocking {
        var pedidos = 0
        val http = okhttp3.OkHttpClient.Builder().addInterceptor { chain ->
            pedidos++
            val body = if (chain.request().url.toString().contains("playerData")) {
                """{"servers_dub":"mixdrop=abc123"}"""
            } else {
                """eval(function(p,a,c,k,e,d){}('MDCore.wurl="https://cdn.example/v.mp4?e=9999999999"',10,1,'x'.split('|')))"""
            }
            okhttp3.Response.Builder()
                .request(chain.request())
                .protocol(okhttp3.Protocol.HTTP_1_1)
                .code(200).message("OK")
                .body(with(okhttp3.ResponseBody.Companion) { body.toResponseBody(null) })
                .build()
        }.build()
        val resolver = MegaResolver(tv.own.owntv.core.network.HttpClient(http))
        assertEquals("https://cdn.example/v.mp4?e=9999999999", resolver.resolve("mega://93224?audio=dub"))
        val depoisDoMega = pedidos
        // Same bank, same id+audio: the gold:// twin reuses the minted URL, no new hops.
        assertEquals("https://cdn.example/v.mp4?e=9999999999", resolver.resolve("gold://93224?audio=dub"))
        assertEquals(depoisDoMega, pedidos)
    }

    @Test
    fun `codigos dos embeds com amp escapado`() {
        val codigos = MegaResolver.parseCodigos("mixdrop=abc123&amp;byse=def&amp;doodstream=hide")
        assertEquals("abc123", codigos["mixdrop"])
        assertEquals("def", codigos["byse"])
        assertEquals("hide", codigos["doodstream"])
    }

    @Test
    fun `desempacota packer e acha o wurl`() {
        // Fixture no formato que o embed MixDrop serve (sem rede):
        // tokens 0/1/2 viram MDCore/wurl/URL.
        val packed = """eval(function(p,a,c,k,e,d){while(c--)if(k[c])p=p.replace(new RegExp('\\b'+c+'\\b','g'),k[c]);return p}('0.1="//cdn.exemplo.net/v2/abc.mp4?s=tok&e=1797709771";',10,2,'MDCore|wurl'.split('|')))"""
        val js = MegaResolver.desempacotar(packed)
        assertTrue(js.contains("""MDCore.wurl="//cdn.exemplo.net/v2/abc.mp4?s=tok&e=1797709771""""))
    }

    @Test
    fun `desempacotar sem packer devolve vazio`() {
        assertEquals("", MegaResolver.desempacotar("<html>sem player</html>"))
    }
}
