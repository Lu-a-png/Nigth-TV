package tv.own.owntv.core.resolvers

import kotlinx.coroutines.CancellationException
import org.json.JSONObject
import tv.own.owntv.core.network.HttpClient
import java.io.IOException

/**
 * Resolvedor peliculaplay:// — roda NO APARELHO, na hora do play (padrão MegaResolver).
 *
 * A lista guarda `peliculaplay://movie/<paramIds>` (filme) ou
 * `peliculaplay://drama/<paramIds>/<episódio>` (série), com o áudio no rótulo da
 * fonte — cada variante dub/leg tem o seu paramIds próprio, então o código já
 * carrega o áudio. O slug do título não entra: a página de detalhe responde só
 * com o paramIds (provado em 2026-12-19).
 *
 * Mecanismo provado em 2026-12-19 (3 títulos dub/leg/episódio até o manifesto):
 *   1. GET https://peliculaplay.com/pt/detail/movie|drama/<paramIds>[/<ep>]
 *      com UA de navegador → HTML com `__NEXT_DATA__`.
 *   2. `props.pageProps.mediaInfoList` → item `currentDefinition=GROOT_SD`
 *      (720p; fallback GROOT_FD/GROOT_LD) → `mediaUrl` HLS assinado
 *      (hdnts exp ≈ 7 dias; segmentos assinados no próprio manifesto).
 * Cache em memória até exp−1h. O segmento deu 403 na máquina de vetagem
 * (provável amarra de IP/sessão): resolver e tocar no mesmo aparelho, com o
 * mesmo UA de navegador no play (host media-*.peliculaplay.com está na lista
 * de bloqueadores de UA do player), é o desenho — prova final no aparelho.
 * Domínios com o mesmo paramIds, nesta ordem: es.cuevana4br.com e
 * ww1.123flmsfree.com primeiro (segmento 206 provado em 2026-12-19; o
 * peliculaplay.com resolve mas o segmento deu 403 no aparelho dele, Rauls
 * T1) → peliculaplay.com → ver.123pelicula.com → irmãos vest como
 * tentativa (playspelis/cuevana.life/solo-latino, não provados) → espelhos
 * do mesmo catálogo somados em 2026-12-21 (dramasfree/321moviesfree/
 * latino.solo-latino/video.playspelis/flixlat; 12 domínios no total, prova
 * de segmento no aparelho ainda pendente). O domínio
 * que respondeu é lembrado na sessão. Sem mediaInfoList = falha limpa pra
 * próxima fonte do bloco.
 */
class PeliculaplayResolver(private val http: HttpClient) {

    private val cache = ResolvedUrlCache()

    @Volatile
    private var ultimoDominioBom: String? = null

    fun isPeliculaplay(url: String): Boolean =
        url.startsWith("peliculaplay://", ignoreCase = true)

    /** peliculaplay://movie|drama/<paramIds>[/<ep>] → HLS com token fresco. */
    suspend fun resolve(peliculaplayUrl: String): String {
        val parsed = parse(peliculaplayUrl)
            ?: throw IOException("peliculaplay:// inválido: $peliculaplayUrl")
        cache.get(peliculaplayUrl)?.let { return it }
        val media = resolveSemCache(parsed)
        val agora = System.currentTimeMillis() / 1000
        val expira = tokenExpiryEpochSec(media, "exp")?.minus(CACHE_MARGIN_SEC)
            ?: (agora + FALLBACK_TTL_SEC)
        cache.put(peliculaplayUrl, media, expira)
        return media
    }

    private suspend fun resolveSemCache(parsed: Parsed): String {
        var ultimoErro: Exception? = null
        for (dominio in dominiosEmOrdem()) {
            try {
                val caminho = buildString {
                    append("https://").append(dominio).append("/pt/detail/")
                    append(parsed.type).append('/').append(parsed.paramIds)
                    parsed.episode?.let { append('/').append(it) }
                }
                val html = http.getText(
                    caminho,
                    userAgent = RESOLVER_UA,
                    timeoutMs = RESOLVER_HTTP_TIMEOUT_MS,
                    headers = mapOf("Accept-Language" to "pt-BR,pt;q=0.9"),
                )
                val media = mediaUrlDe(html)
                if (media != null) {
                    ultimoDominioBom = dominio
                    return media
                }
                ultimoErro = IOException("peliculaplay sem mediaInfoList em $dominio")
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                ultimoErro = e
            }
        }
        throw resolverFailure("peliculaplay://${parsed.type}/${parsed.paramIds}", ultimoErro)
    }

    private fun dominiosEmOrdem(): List<String> {
        val bom = ultimoDominioBom
        return if (bom == null) DOMINIOS else listOf(bom) + DOMINIOS.filter { it != bom }
    }

    data class Parsed(val type: String, val paramIds: String, val episode: Int?)

    companion object {
        private const val CACHE_MARGIN_SEC = 60 * 60L
        private const val FALLBACK_TTL_SEC = 24 * 60 * 60L

        /** Segmento provado primeiro, principal e reservas depois, nesta ordem. */
        private val DOMINIOS = listOf(
            "es.cuevana4br.com",
            "ww1.123flmsfree.com",
            "peliculaplay.com",
            "ver.123pelicula.com",
            "playspelis.com",
            "cuevana.life",
            "solo-latino.com",
            "www3.dramasfree.com",
            "ww20.321moviesfree.com",
            "latino.solo-latino.com",
            "video.playspelis.com",
            "flixlat.com",
            "es.cuevanalatino.net",
            "play.cuevana19.com",
            "h5.swplayer.com",
            "play.cuevana.life",
            "play.cuevana28.com",
            "play.cuevana58.com",
        )

        /** Qualidade preferida: SD é o 720p provado; FD/LD só se SD faltar. */
        private val DEFINICOES = listOf("GROOT_SD", "GROOT_FD", "GROOT_LD")

        private val URL = Regex("""(?i)^peliculaplay://(movie|drama)/([^/?#]+)(?:/(\d+))?$""")
        private val NEXT_DATA = Regex("""__NEXT_DATA__"[^>]*>(.*?)</script>""", RegexOption.DOT_MATCHES_ALL)

        /** peliculaplay://movie/<paramIds> e peliculaplay://drama/<paramIds>/<ep>. */
        fun parse(url: String): Parsed? {
            val m = URL.matchEntire(url.trim()) ?: return null
            val type = m.groupValues[1].lowercase()
            val episode = m.groupValues[3].toIntOrNull()
            // Filme não tem episódio; drama sem número é o primeiro episódio da página.
            if (type == "movie" && episode != null) return null
            return Parsed(type, m.groupValues[2], episode)
        }

        /** mediaUrl do __NEXT_DATA__ da página de detalhe, na melhor definição provada. */
        fun mediaUrlDe(html: String): String? {
            val json = NEXT_DATA.find(html)?.groupValues?.get(1) ?: return null
            val pageProps = runCatching { JSONObject(json) }.getOrNull()
                ?.optJSONObject("props")?.optJSONObject("pageProps") ?: return null
            val lista = pageProps.optJSONArray("mediaInfoList") ?: return null
            val porDefinicao = HashMap<String, String>()
            for (i in 0 until lista.length()) {
                val item = lista.optJSONObject(i) ?: continue
                val definicao = item.optString("currentDefinition")
                val media = item.optString("mediaUrl")
                if (definicao.isNotBlank() && media.startsWith("http")) {
                    porDefinicao.putIfAbsent(definicao, media)
                }
            }
            return DEFINICOES.firstNotNullOfOrNull { porDefinicao[it] }
                ?: porDefinicao.values.firstOrNull()
        }
    }
}
