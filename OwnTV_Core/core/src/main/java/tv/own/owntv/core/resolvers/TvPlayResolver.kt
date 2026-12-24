package tv.own.owntv.core.resolvers

import android.util.Log
import kotlinx.coroutines.CancellationException
import org.json.JSONObject
import tv.own.owntv.core.network.HttpClient
import java.io.IOException

/**
 * Resolvedor tvplay:// — roda NO APARELHO, na hora do play (padrão MegaResolver).
 *
 * A lista de canais guarda só `tvplay://<id>` (ex.: `tvplay://hbo`); o endereço
 * real gira a cada ~30 s (`cacheMaxAge: 30` na resposta), então NÃO há cache:
 * cada play/reconnect resolve fresco no endpoint stream do addon TVPlay
 * (Stremio, config `livegirls:false` — adulto desligado):
 *   GET <base>/stream/tv/tvplay:<id>.json
 *   → `streams[]` com 1 URL .m3u8 direta (host d1-<hash>.cdn11embed.xyz) +
 *     `proxyHeaders` (UA Chrome + Referer) e um segundo item só de apoio
 *     (`externalUrl`, sem `url`) — ignorado.
 *
 * Opção A mínima (desenho 2026-12-20): o resolvedor devolve só a URL e o play
 * sai com UA de navegador porque `cdn11embed.xyz` está em
 * KNOWN_UA_BLOCKING_HOST_SUFFIXES do HttpClient. O Referer NÃO vai — na
 * vetagem o CDN deu 403 na máquina com e sem headers, então se o Referer é
 * exigido só a prova no aparelho diz; se der 403 lá, aí sim a opção B
 * (URL+headers no caminho de play). Falha limpa = cai pra próxima fonte do
 * bloco (98 dos 143 tvplay são reserva).
 */
class TvPlayResolver(private val http: HttpClient) {

    fun isTvPlay(url: String): Boolean =
        url.startsWith("tvplay://", ignoreCase = true)

    /** tvplay://<id> → HLS fresco do endpoint stream, sem cache. */
    suspend fun resolve(tvplayUrl: String): String {
        val id = parse(tvplayUrl)
            ?: throw IOException("tvplay:// inválido: $tvplayUrl")
        try {
            var chosen: Pair<String, String?>? = null
            var ultimoErro: Exception? = null
            for (base in BASES) {
                try {
                    val json = http.getText(
                        "$base/stream/tv/tvplay:$id.json",
                        userAgent = RESOLVER_UA,
                        timeoutMs = RESOLVER_HTTP_TIMEOUT_MS,
                    )
                    chosen = streamDe(json)
                    if (chosen != null) break
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    ultimoErro = e
                }
            }
            val chosenFinal = chosen
                ?: throw (ultimoErro ?: IOException("tvplay sem stream para $id"))
            chosenFinal.second?.let { ResolverHeaders.put(tvplayUrl, it); ResolverHeaders.put(chosenFinal.first, it) }
            Log.d("NightResolver", "headers=" + (chosenFinal.second?.lineSequence()?.count() ?: 0))
            return chosenFinal.first
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.w("NightResolver", "falhou: " + e.message)
            throw resolverFailure("tvplay://$id", e)
        }
    }

    companion object {
        /** Base do addon (subdomínio com hash + config codificada, livegirls:false). */
        private val BASES = listOf(
            "https://c69e439124f3-tvplay.baby-beamup.club/c-eyJsaXZlZ2lybHMiOmZhbHNlfQ",
            "https://tvplay.megaembed-frost.workers.dev/c-eyJsaXZlZ2lybHMiOmZhbHNlfQ",
        )

        private val URL = Regex("""(?i)^tvplay://([a-z0-9][a-z0-9-]*)/?(?:\?.*)?$""")

        /** tvplay://<id> → id do canal no catálogo do addon. */
        fun parse(url: String): String? =
            URL.matchEntire(url.trim())?.groupValues?.get(1)?.lowercase()

        fun streamUrlDe(json: String): String? = streamDe(json)?.first

        /** Primeira URL http(s) de `streams[]` com os proxyHeaders dela. */
        fun streamDe(json: String): Pair<String, String?>? {
            val streams = runCatching { JSONObject(json) }.getOrNull()
                ?.optJSONArray("streams") ?: return null
            for (i in 0 until streams.length()) {
                val item = streams.optJSONObject(i) ?: continue
                val url = item.optString("url").orEmpty()
                if (!url.startsWith("http")) continue
                val req = item.optJSONObject("behaviorHints")
                    ?.optJSONObject("proxyHeaders")?.optJSONObject("request")
                val headers = req?.keys()?.asSequence()
                    ?.mapNotNull { k ->
                        val v = req.optString(k).takeIf { it.isNotBlank() } ?: return@mapNotNull null
                        "$k: $v"
                    }
                    ?.joinToString(System.lineSeparator())
                    ?.takeIf { it.isNotBlank() }
                return url to headers
            }
            return null
        }
    }
}
