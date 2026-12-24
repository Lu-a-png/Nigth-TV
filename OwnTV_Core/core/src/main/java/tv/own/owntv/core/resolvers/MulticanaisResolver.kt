package tv.own.owntv.core.resolvers

import android.util.Log
import kotlinx.coroutines.CancellationException
import tv.own.owntv.core.network.HttpClient
import java.io.IOException

/**
 * Resolvedor multicanais:// — roda NO APARELHO, na hora do play.
 * Canal ao vivo de RESERVA; o hash do HLS gira, então sem cache.
 *
 * A lista guarda só `multicanais://<slug>`:
 * página do canal → data-url do embed → redirect pro player →
 * HLS em texto claro (disfarçado de .txt) no JS.
 * Cabeçalhos de reprodução nas duas chaves.
 */
class MulticanaisResolver(private val http: HttpClient) {

    fun isMulticanais(url: String): Boolean =
        url.startsWith("multicanais://", ignoreCase = true)

    suspend fun resolve(multicanaisUrl: String): String {
        val slug = parse(multicanaisUrl)
            ?: throw IOException("multicanais:// inválido: $multicanaisUrl")
        try {
            val pagina = http.getText(
                "https://multicanaishd.solutions/canais/$slug/",
                userAgent = RESOLVER_UA,
                timeoutMs = RESOLVER_HTTP_TIMEOUT_MS,
            )
            val embed = DATA_URL.find(pagina)?.groupValues?.get(1)
                ?: throw IOException("multicanais sem embed para $slug")
            val player = http.getText(
                embed,
                userAgent = RESOLVER_UA,
                headers = mapOf("Referer" to "https://multicanaishd.solutions/"),
                timeoutMs = RESOLVER_HTTP_TIMEOUT_MS,
            )
            val hls = HLS.find(player.replace("\\/", "/"))?.value
                ?: throw IOException("multicanais sem hls para $slug")
            val headers = "User-Agent: $RESOLVER_UA\n" +
                "Referer: $embed\nOrigin: https://multicanaishd.solutions"
            ResolverHeaders.put(multicanaisUrl, headers)
            ResolverHeaders.put(hls, headers)
            Log.d("NightResolver", "headers=" + headers.lineSequence().count())
            return hls
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.w("NightResolver", "falhou: " + e.message)
            throw resolverFailure("multicanais://$slug", e)
        }
    }

    companion object {
        private val CODIGO = Regex("""(?i)^multicanais://([a-z0-9][a-z0-9_-]*)/?(?:\?.*)?$""")
        private val DATA_URL = Regex("""data-url="(https?://[^"]+)"""")
        private val HLS = Regex("""https?://[^\s"'<>]+\.(?:txt|m3u8)(?:\?[^\s"'<>]*)?""")

        fun parse(url: String): String? =
            CODIGO.matchEntire(url.trim())?.groupValues?.get(1)?.lowercase()
    }
}
