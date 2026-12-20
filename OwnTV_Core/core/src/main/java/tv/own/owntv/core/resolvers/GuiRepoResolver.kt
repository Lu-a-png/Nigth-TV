package tv.own.owntv.core.resolvers

import kotlinx.coroutines.CancellationException
import org.json.JSONObject
import tv.own.owntv.core.network.HttpClient
import java.io.IOException

/**
 * Resolvedor guirepo:// — roda NO APARELHO, na hora do play (padrão TvPlay).
 * Lista guarda só `guirepo://<slug>` (ex.: `guirepo://band`); endpoint stream
 * do addon GuiRepo TV (prefixo grtv:ch:, tipo channel):
 *   GET https://guirepo-tv-addon.guirepo.workers.dev/stream/channel/grtv:ch:<slug>.json
 * → streams[] (TV a Cabo/EmbedTV) com proxyHeaders UA+Referer. Opção A mínima:
 * UA de navegador via KNOWN_UA_BLOCKING_HOST_SUFFIXES pro CDN principal;
 * Referer não vai — se 403 no aparelho, opção B (URL+headers). Sem cache.
 */
class GuiRepoResolver(private val http: HttpClient) {

    fun isGuiRepo(url: String): Boolean =
        url.startsWith("guirepo://", ignoreCase = true)

    /** guirepo://<id> → HLS fresco do endpoint stream, sem cache. */
    suspend fun resolve(url: String): String {
        val id = parse(url)
            ?: throw IOException("guirepo:// inválido: $url")
        try {
            val json = http.getText(
                "https://guirepo-tv-addon.guirepo.workers.dev/stream/channel/grtv:ch:$id.json",
                userAgent = RESOLVER_UA,
                timeoutMs = RESOLVER_HTTP_TIMEOUT_MS,
            )
            return streamUrlDe(json)
                ?: throw IOException("guirepo sem stream para $id")
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            throw resolverFailure("guirepo://$id", e)
        }
    }

    companion object {
        private val URL = Regex("""(?i)^guirepo://([a-z0-9][a-z0-9_-]*)$""")

        fun parse(url: String): String? =
            URL.matchEntire(url.trim())?.groupValues?.get(1)?.lowercase()

        /** URL direta primeiro (proxy do addon exige headers e cai); proxy só se for a única. */
        fun streamUrlDe(json: String): String? {
            val streams = runCatching { JSONObject(json) }.getOrNull()
                ?.optJSONArray("streams") ?: return null
            var proxy: String? = null
            for (i in 0 until streams.length()) {
                val url = streams.optJSONObject(i)?.optString("url").orEmpty()
                if (!url.startsWith("http")) continue
                if (url.contains("guirepo-tv-addon.guirepo.workers.dev")) {
                    if (proxy == null) proxy = url
                } else return url
            }
            return proxy
        }
    }
}
