package tv.own.owntv.core.resolvers

import android.util.Log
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
            val chosen = streamDe(json) ?: throw IOException("guirepo sem stream para $id")
            chosen.second?.let { ResolverHeaders.put(url, it); ResolverHeaders.put(chosen.first, it) }
            Log.d("NightResolver", "headers=" + (chosen.second?.lineSequence()?.count() ?: 0))
            return chosen.first
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.w("NightResolver", "falhou: " + e.message)
            throw resolverFailure("guirepo://$id", e)
        }
    }

    companion object {
        private val URL = Regex("""(?i)^guirepo://([a-z0-9][a-z0-9_-]*)/?(?:\?.*)?$""")

        fun parse(url: String): String? =
            URL.matchEntire(url.trim())?.groupValues?.get(1)?.lowercase()

        fun streamUrlDe(json: String): String? = streamDe(json)?.first

        /** URL direta primeiro; proxy só se for a única, com os proxyHeaders dele. */
        fun streamDe(json: String): Pair<String, String?>? {
            val streams = runCatching { JSONObject(json) }.getOrNull()
                ?.optJSONArray("streams") ?: return null
            var proxy: Pair<String, String?>? = null
            for (i in 0 until streams.length()) {
                val item = streams.optJSONObject(i) ?: continue
                val url = item.optString("url").orEmpty()
                if (!url.startsWith("http")) continue
                val req = item.optJSONObject("behaviorHints")
                    ?.optJSONObject("proxyHeaders")?.optJSONObject("request")
                val headers = req?.keys()?.asSequence()
                    ?.joinToString("\n") { k -> "$k: ${req.optString(k)}" }
                    ?.takeIf { it.isNotBlank() }
                if (url.contains("guirepo-tv-addon.guirepo.workers.dev")) {
                    if (proxy == null) proxy = url to headers
                } else return url to headers
            }
            return proxy
        }
    }
}
