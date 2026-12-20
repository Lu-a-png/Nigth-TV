package tv.own.owntv.core.resolvers

import kotlinx.coroutines.CancellationException
import org.json.JSONObject
import tv.own.owntv.core.network.HttpClient
import java.io.IOException

/**
 * Resolvedor ntctv:// — roda NO APARELHO, na hora do play (padrão TvPlay).
 * Lista guarda só `ntctv://<id>` (ex.: `ntctv://ntctv-br-band-fhd`); endpoint
 * stream do addon NTC TV: GET https://ntcstudios.com.br/ntctv/stream/tv/<id>.json
 * → relay próprio /play/live/<id>.m3u8?s=<n> rotativo, sem cache. Vetagem
 * 2026-12-20 provou manifesto/segmento fora do Stremio; host em
 * KNOWN_UA_BLOCKING_HOST_SUFFIXES (play com UA de navegador).
 */
class NtcTvResolver(private val http: HttpClient) {

    fun isNtcTv(url: String): Boolean =
        url.startsWith("ntctv://", ignoreCase = true)

    /** ntctv://<id> → HLS fresco do endpoint stream, sem cache. */
    suspend fun resolve(url: String): String {
        val id = parse(url)
            ?: throw IOException("ntctv:// inválido: $url")
        try {
            val json = http.getText(
                "https://ntcstudios.com.br/ntctv/stream/tv/$id.json",
                userAgent = RESOLVER_UA,
                timeoutMs = RESOLVER_HTTP_TIMEOUT_MS,
            )
            return streamUrlDe(json)
                ?: throw IOException("ntctv sem stream para $id")
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            throw resolverFailure("ntctv://$id", e)
        }
    }

    companion object {
        private val URL = Regex("""(?i)^ntctv://([a-z0-9][a-z0-9_-]*)$""")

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
