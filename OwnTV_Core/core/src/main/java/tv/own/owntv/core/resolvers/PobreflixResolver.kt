package tv.own.owntv.core.resolvers

import kotlinx.coroutines.CancellationException
import org.json.JSONObject
import tv.own.owntv.core.network.HttpClient
import java.io.File
import java.io.IOException
import java.util.Base64

/**
 * Resolvedor pobreflix:// (e seriesflix://, mesmo desenho com outro domínio) — roda
 * NO APARELHO, na hora do play (padrão MegaResolver).
 *
 * A lista guarda o slug do site:
 *   pobreflix://filme/<slug>?audio=dub|leg
 *   pobreflix://serie/<slug>/<temporada>/<episódio>?audio=dub|leg
 * O site (pobreflixtv.channel; seriesflixtube.net é estrutura irmã, mesmos caminhos)
 * não tem host próprio: a página do título aponta pro agregador plenoflu.com
 * (movie/<imdb> ou tvshow/<tmdb>/<t>/<e>), que só entrega embeds de terceiros.
 *
 * Desenho provado em 2026-12-19 + play dublado confirmado no aparelho do dono:
 *   1. Página do título → caminho plenoflu (slug→caminho em cache persistente, 7 dias).
 *   2. legendado: embedplayer primeiro (provado ponta a ponta: master HLS 2h com
 *      legendas, áudio original — ver [EmbedPlayerResolver]); vidsrc fica fora da v1
 *      (gate amarrado a IP + WASM; só via WebView, não HTTP puro).
 *   3. dublado: plenoflu — filme: player_token + data-id da aba 1 (dub), POST /api
 *      action=getPlayer → data.video_url em base64 = embed; episódio: TVSHOW_TOKEN +
 *      DIRECT_EPISODE_ID, POST /api action=getOptions → options type=1 (dub) com a
 *      URL do embed aberta. Embeds na ordem da página (vaiquecol → superflix →
 *      streambetter): GET do embed procurando .m3u8/.mp4 no HTML/JSON. Na máquina de
 *      vetagem vaiquecol/superflix deram 403 anti-robô e streambetter é Turnstile
 *      (não contornado — página de desafio não tem URL de mídia e cai fora sozinha);
 *      no aparelho do dono o dublado tocou, então o scrape genérico é o caminho
 *      desenhado até o parsing real de um host ser provado. Esgotou → erro limpo e o
 *      app oferece a próxima fonte do bloco. Nunca troca dub↔leg em silêncio.
 * Cache: URL resolvida só em memória até expires−5min (embedplayer 2h → ≤1h50);
 * sem expires parseável, teto curto. player_token/idS/gate nunca guardados entre plays.
 */
class PobreflixResolver(
    private val http: HttpClient,
    /** Esquema na lista: "pobreflix" ou "seriesflix". */
    private val scheme: String = "pobreflix",
    /** Domínio do site-irmão, sem barra final. */
    private val siteBase: String = "https://pobreflixtv.productions",
    private val embedPlayer: EmbedPlayerResolver = EmbedPlayerResolver(http),
    caminhoCacheFile: File? = null,
) {

    private val cache = ResolvedUrlCache()
    private val caminhoCache = PersistentStringCache(caminhoCacheFile)

    fun isPobreflix(url: String): Boolean = url.startsWith("$scheme://", ignoreCase = true)

    /** pobreflix://filme|serie/<slug>[/<t>/<e>]?audio=dub|leg → URL direta com token fresco. */
    suspend fun resolve(url: String): String {
        val parsed = parse(url, scheme) ?: throw IOException("$scheme:// inválido: $url")
        cache.get(url)?.let { return it }
        val destino = resolveSemCache(parsed)
        val agora = System.currentTimeMillis() / 1000
        val expira = (tokenExpiryEpochSec(destino, "expires", "e") ?: (agora + FALLBACK_TTL_SEC)) -
            CACHE_MARGIN_SEC
        cache.put(url, destino, expira)
        return destino
    }

    private suspend fun resolveSemCache(parsed: Parsed): String {
        val caminhoFinal = caminhoPlenoflu(parsed)
        return if (parsed.audio == "leg") {
            resolverLegendado(parsed, caminhoFinal)
        } else {
            resolverDublado(parsed, caminhoFinal)
        }
    }

    // --- página do título → caminho plenoflu ------------------------------

    private suspend fun caminhoPlenoflu(parsed: Parsed): String {
        val chave = "${parsed.tipo}/${parsed.slug}" +
            if (parsed.temporada != null) "/${parsed.temporada}/${parsed.episodio}" else ""
        caminhoCache.get(chave)?.let { bruto ->
            val partes = bruto.split('|')
            val gravadoEm = partes.getOrNull(1)?.toLongOrNull()
            if (partes.size == 2 && gravadoEm != null &&
                System.currentTimeMillis() / 1000 - gravadoEm <= CAMINHO_TTL_SEC
            ) {
                return partes[0]
            }
        }
        val bases = if (scheme == "pobreflix") {
            listOf(siteBase, "https://www.pobreflixtv.channel", "https://www.pobreflixtv.now")
        } else {
            listOf(siteBase)
        }
        var caminho: String? = null
        var ultimoErro: Exception? = null
        for (base in bases) {
            try {
                val paginaUrl = if (parsed.temporada == null) {
                    "$base/filme/${parsed.slug}"
                } else {
                    "$base/serie/${parsed.slug}/temporada-${parsed.temporada}/episodio-${parsed.episodio}"
                }
                val html = http.getText(
                    paginaUrl,
                    userAgent = RESOLVER_UA,
                    timeoutMs = RESOLVER_HTTP_TIMEOUT_MS,
                    headers = mapOf(
                        "Referer" to "$base/",
                        "Accept-Language" to "pt-BR",
                    ),
                )
                caminho = PLENOFLU_PATH.find(html)?.groupValues?.get(1)
                if (caminho != null) break
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                ultimoErro = e
            }
        }
        val caminhoFinal = caminho
            ?: throw (ultimoErro
                ?: IOException("$scheme título sem player plenoflu: ${parsed.slug}"))
        caminhoCache.put(chave, "$caminhoFinal|${System.currentTimeMillis() / 1000}")
        return caminhoFinal
    }

    // --- legendado: embedplayer provado -----------------------------------

    private suspend fun resolverLegendado(parsed: Parsed, caminho: String): String {
        val referer = "$siteBase/"
        return if (parsed.temporada == null) {
            val imdb = IMDB.find(caminho)?.value
                ?: throw IOException("$scheme filme sem IMDb no plenoflu: ${parsed.slug}")
            embedPlayer.resolveFilm(imdb, "leg", referer, validateMaster = false)
        } else {
            val tmdb = caminho.removePrefix("tvshow/").substringBefore('/')
            embedPlayer.resolveEpisode(
                tmdb, parsed.temporada, parsed.episodio ?: 1, "leg", referer,
                validateMaster = false,
            )
        }
    }

    // --- dublado: plenoflu → embeds na ordem da página --------------------

    private suspend fun resolverDublado(parsed: Parsed, caminho: String): String {
        val plenofluUrl = "https://plenoflu.com/$caminho"
        val html = http.getText(
            plenofluUrl,
            userAgent = RESOLVER_UA,
            timeoutMs = RESOLVER_HTTP_TIMEOUT_MS,
            headers = mapOf(
                "Referer" to "$siteBase/",
                "Accept-Language" to "pt-BR",
            ),
        )
        val embeds = if (parsed.temporada == null) {
            embedsFilme(html, plenofluUrl)
        } else {
            embedsEpisodio(html, plenofluUrl)
        }
        if (embeds.isEmpty()) {
            throw IOException("$scheme dublado sem embeds no plenoflu: ${parsed.slug}")
        }
        var ultimoErro: Exception? = null
        // Bounded walk: each embed is a full HTTP hop, and the page can list many.
        for (embed in embeds.take(MAX_EMBED_CANDIDATES)) {
            try {
                val embedHtml = http.getText(
                    embed,
                    userAgent = RESOLVER_UA,
                    timeoutMs = RESOLVER_HTTP_TIMEOUT_MS,
                    headers = mapOf(
                        "Referer" to "https://plenoflu.com/",
                        "Accept-Language" to "pt-BR",
                    ),
                )
                firstMediaUrl(embedHtml)?.let { return it }
                ultimoErro = IOException("embed sem URL de mídia: ${embed.substringBefore('?')}")
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                // 403 anti-robô / Turnstile / host fora: próximo embed da aba.
                ultimoErro = e
            }
        }
        throw IOException("$scheme dublado indisponível nesta fonte: ${parsed.slug}", ultimoErro)
    }

    /** Filme: data-id da aba dub (data-target=1) → getPlayer → video_url base64. */
    private suspend fun embedsFilme(html: String, plenofluUrl: String): List<String> {
        val token = PLAYER_TOKEN.find(html)?.groupValues?.get(1)
            ?: throw IOException("plenoflu sem player_token")
        val dataIds = dataIdsDaAba(html, "1")
        val embeds = ArrayList<String>()
        for (dataId in dataIds.take(MAX_EMBED_CANDIDATES)) {
            val raw = runCatching {
                http.postForm(
                    "https://plenoflu.com/api",
                    form = mapOf(
                        "action" to "getPlayer",
                        "video_id" to dataId,
                        "player_token" to token,
                    ),
                    userAgent = RESOLVER_UA,
                    timeoutMs = RESOLVER_HTTP_TIMEOUT_MS,
                    headers = mapOf(
                        "Referer" to plenofluUrl,
                        "X-Requested-With" to "XMLHttpRequest",
                        "Accept-Language" to "pt-BR",
                    ),
                )
            }.getOrNull() ?: continue
            val videoUrl = runCatching { JSONObject(raw) }.getOrNull()
                ?.optJSONObject("data")?.optString("video_url").orEmpty()
            val embed = decodificarBase64(videoUrl)
            if (!embed.isNullOrBlank()) embeds += embed
        }
        return embeds
    }

    /** Episódio: getOptions → options type=1 (dub) já com a URL do embed aberta. */
    private suspend fun embedsEpisodio(html: String, plenofluUrl: String): List<String> {
        val token = TVSHOW_TOKEN.find(html)?.groupValues?.get(1)
            ?: throw IOException("plenoflu sem TVSHOW_TOKEN")
        val directId = DIRECT_EPISODE_ID.find(html)?.groupValues?.get(1)
            ?: throw IOException("plenoflu sem DIRECT_EPISODE_ID")
        val raw = http.postForm(
            "https://plenoflu.com/api",
            form = mapOf(
                "action" to "getOptions",
                "contentid" to directId,
                "player_token" to token,
            ),
            userAgent = RESOLVER_UA,
            timeoutMs = RESOLVER_HTTP_TIMEOUT_MS,
            headers = mapOf(
                "Referer" to plenofluUrl,
                "X-Requested-With" to "XMLHttpRequest",
                "Accept-Language" to "pt-BR",
            ),
        )
        val options = runCatching { JSONObject(raw) }.getOrNull()
            ?.optJSONObject("data")?.optJSONArray("options") ?: return emptyList()
        return buildList {
            for (i in 0 until options.length()) {
                val option = options.optJSONObject(i) ?: continue
                if (option.optInt("type") == 1) {
                    option.optString("url").takeIf { it.isNotBlank() }?.let { add(it) }
                }
            }
        }
    }

    data class Parsed(
        val tipo: String,
        val slug: String,
        val temporada: Int?,
        val episodio: Int?,
        val audio: String,
    )

    companion object {
        private const val CACHE_MARGIN_SEC = 5 * 60L
        private const val FALLBACK_TTL_SEC = 30 * 60L
        private const val CAMINHO_TTL_SEC = 7L * 24 * 3600
        private val PLENOFLU_PATH = Regex("""plenoflu\.com/(movie/tt\d+|tvshow/\d+/\d+/\d+)""")
        private val PLAYER_TOKEN = Regex("""player_token:\s*'([^']+)'""")
        private val TVSHOW_TOKEN = Regex("""TVSHOW_TOKEN\s*=\s*'([^']+)'""")
        private val DIRECT_EPISODE_ID = Regex("""DIRECT_EPISODE_ID\s*=\s*(\d+)""")
        private val ABA = Regex(
            """players_select_items[^>]*data-target="(\d)"(.*?)(?=players_select_items|<!--|$)""",
            RegexOption.DOT_MATCHES_ALL,
        )
        private val DATA_ID = Regex("""data-id="([^"]+)"""")
        private val IMDB = Regex("""tt\d+""")

        /** pobreflix://serie/slug/1/2?audio=leg → Parsed; áudio ausente = dub. */
        fun parse(url: String, scheme: String = "pobreflix"): Parsed? {
            val regex = Regex(
                """(?i)^${Regex.escape(scheme)}://(filme|serie)/([a-z0-9][a-z0-9-]*)(?:/(\d+)/(\d+))?(?:\?(.*))?$""",
            )
            val m = regex.matchEntire(url.trim()) ?: return null
            val tipo = m.groupValues[1].lowercase()
            val temporada = m.groupValues[3].toIntOrNull()
            val episodio = m.groupValues[4].toIntOrNull()
            if (tipo == "filme" && temporada != null) return null
            if (tipo == "serie" && temporada == null) return null
            val audio = m.groupValues[5].split('&')
                .firstNotNullOfOrNull { par ->
                    val eq = par.indexOf('=')
                    if (eq > 0 && par.substring(0, eq).equals("audio", ignoreCase = true)) {
                        par.substring(eq + 1).lowercase()
                    } else {
                        null
                    }
                }
            return Parsed(
                tipo, m.groupValues[2].lowercase(), temporada, episodio,
                if (audio == "leg") "leg" else "dub",
            )
        }

        /** data-id dos itens da aba [target] (1=dub, 2=leg), na ordem da página. */
        fun dataIdsDaAba(html: String, target: String): List<String> =
            ABA.findAll(html)
                .filter { it.groupValues[1] == target }
                .flatMap { DATA_ID.findAll(it.groupValues[2]).map { m -> m.groupValues[1] } }
                .toList()

        /** video_url do getPlayer vem em base64; inválido/vazio → null. */
        fun decodificarBase64(texto: String): String? {
            if (texto.isBlank()) return null
            if (texto.startsWith("http")) return texto
            return runCatching {
                String(Base64.getMimeDecoder().decode(texto.trim()), Charsets.UTF_8)
            }.getOrNull()?.takeIf { it.startsWith("http") }
        }
    }
}
