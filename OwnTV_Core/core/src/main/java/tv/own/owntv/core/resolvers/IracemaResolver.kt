package tv.own.owntv.core.resolvers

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
            return streamUrlDe(json)
                ?: throw IOException("iracema sem stream para $id")
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            throw resolverFailure("iracema://$id", e)
        }
    }

    companion object {
        private val URL = Regex("""(?i)^iracema://([0-9]+)$""")

        fun parse(url: String): String? =
            URL.matchEntire(url.trim())?.groupValues?.get(1)?.lowercase()

        /** Primeira URL http(s) de `streams[]` (item de apoio só tem externalUrl). */
        fun streamUrlDe(json: String): String? {
            val streams = runCatching { JSONObject(json) }.getOrNull()
                ?.optJSONArray("streams") ?: return null
            for (i in 0 until streams.length()) {
                val url = streams.optJSONObject(i)?.optString("url").orEmpty()
                if (url.startsWith("http")) return url
            }
            return null
        }
    }
}
