package tv.own.owntv.core.resolvers

import android.util.Log
import kotlinx.coroutines.CancellationException
import org.json.JSONObject
import tv.own.owntv.core.network.HttpClient
import java.io.IOException

/**
 * Resolvedor tvvio:// — roda NO APARELHO, na hora do play (padrão TvPlayResolver).
 *
 * A lista de canais guarda só `tvvio://<id>` (ex.: `tvvio://ae`); o endereço
 * real é um relay HLS assinado (`exp`/`sig`, ~1 dia de validade conferido na
 * vetagem 2026-12-20), então NÃO há cache: resolver fresco a cada
 * play/reconnect custa 1 GET e nunca entrega assinatura vencida. Endpoint
 * stream do addon Tvvio (Stremio, prefixo `ec:`):
 *   GET <base>/stream/tv/ec:<id>.json
 *   → `streams[]` com 1 URL .m3u8 de relay (baby-beamup.club) e um segundo
 *     item só de apoio (`externalUrl`, sem `url`) — ignorado.
 *
 * Sem headers: a resposta não traz `proxyHeaders` e o relay respondeu 200
 * sem UA/Referer na conferência — nada entra em
 * KNOWN_UA_BLOCKING_HOST_SUFFIXES (o host é genérico do beamup, mexeria em
 * outros resolvedores). Falha limpa = cai pra próxima fonte do bloco.
 */
class TvVioResolver(private val http: HttpClient) {

    fun isTvVio(url: String): Boolean =
        url.startsWith("tvvio://", ignoreCase = true)

    /** tvvio://<id> → HLS fresco do endpoint stream, sem cache. */
    suspend fun resolve(tvvioUrl: String): String {
        val id = parse(tvvioUrl)
            ?: throw IOException("tvvio:// inválido: $tvvioUrl")
        try {
            var chosen: Pair<String, String?>? = null
            var ultimoErro: Exception? = null
            for (base in BASES) {
                try {
                    val json = http.getText(
                        "$base/stream/tv/ec:$id.json",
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
                ?: throw (ultimoErro ?: IOException("tvvio sem stream para $id"))
            chosenFinal.second?.let { ResolverHeaders.put(tvvioUrl, it); ResolverHeaders.put(chosenFinal.first, it) }
            Log.d("NightResolver", "headers=" + (chosenFinal.second?.lineSequence()?.count() ?: 0))
            return chosenFinal.first
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.w("NightResolver", "falhou: " + e.message)
            throw resolverFailure("tvvio://$id", e)
        }
    }

    companion object {
        /** Base do addon (Worker; manifest em /manifest.json, sem config). */
        private val BASES = listOf(
            "https://tvvio.megaembed-frost.workers.dev",
            "https://c69e439124f3-tvvio.baby-beamup.club",
        )

        private val URL = Regex("""(?i)^tvvio://([a-z0-9][a-z0-9_-]*)/?(?:\?.*)?$""")

        /** tvvio://<id> → id do canal no catálogo do addon (prefixo ec:). */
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
