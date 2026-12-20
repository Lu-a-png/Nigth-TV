package tv.own.owntv.core.resolvers

import android.util.Log
import kotlinx.coroutines.CancellationException
import org.json.JSONObject
import tv.own.owntv.core.network.HttpClient
import java.io.IOException

/**
 * Resolvedor iracema:// — roda NO APARELHO, na hora do play (padrão TvPlay).
 * Lista guarda só `iracema://<num>` (id numérico do catálogo TV); endpoint
 * stream do addon Iracemaflix (sem credencial no caminho):
 *   GET https://iracemaflix-addon.eu.cc/stream/tv/xtream-tv-source-clbtw-<num>.json
 * → streams[] com a URL do painel, buscada fresca no play e nunca gravada
 * na lista/código. Sem cache.
 */
class IracemaResolver(private val http: HttpClient) {

    fun isIracema(url: String): Boolean =
        url.startsWith("iracema://", ignoreCase = true)

    /** iracema://<id> → HLS fresco do endpoint stream, sem cache. */
    suspend fun resolve(url: String): String {
        val id = parse(url)
            ?: throw IOException("iracema:// inválido: $url")
        try {
            val json = http.getText(
                "https://iracemaflix-addon.eu.cc/stream/tv/xtream-tv-source-clbtw-$id.json",
                userAgent = RESOLVER_UA,
                timeoutMs = RESOLVER_HTTP_TIMEOUT_MS,
            )
            val chosen = streamDe(json)
                ?: throw IOException("iracema sem stream para $id")
            chosen.second?.let { ResolverHeaders.put(url, it); ResolverHeaders.put(chosen.first, it) }
            Log.d("NightResolver", "headers=" + (chosen.second?.lineSequence()?.count() ?: 0))
            return chosen.first
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.w("NightResolver", "falhou: " + e.message)
            throw resolverFailure("iracema://$id", e)
        }
    }

    companion object {
        private val URL = Regex("""(?i)^iracema://([0-9]+)/?(?:\?.*)?$""")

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
