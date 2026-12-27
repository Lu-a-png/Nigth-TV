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
        var ultimoErro: Exception? = null
        for (base in BASES) {
        try {
            val pagina = http.getText(
                "$base/canais/$slug/",
                userAgent = RESOLVER_UA,
                timeoutMs = RESOLVER_HTTP_TIMEOUT_MS,
            )
            val embed = DATA_URL.find(pagina)?.groupValues?.get(1)
                ?: throw IOException("multicanais sem embed para $slug")
            val player = http.getText(
                embed,
                userAgent = RESOLVER_UA,
                headers = mapOf("Referer" to "$base/"),
                timeoutMs = RESOLVER_HTTP_TIMEOUT_MS,
            )
            val hls = HLS.find(player.replace("\\/", "/"))?.value
                ?: throw IOException("multicanais sem hls para $slug")
            val headers = "User-Agent: $RESOLVER_UA\n" +
                "Referer: $embed\nOrigin: $base"
            ResolverHeaders.put(multicanaisUrl, headers)
            ResolverHeaders.put(hls, headers)
            Log.d("NightResolver", "headers=" + headers.lineSequence().count())
            return hls
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            ultimoErro = e
        }
        }
        Log.w("NightResolver", "falhou: " + ultimoErro?.message)
        throw resolverFailure("multicanais://$slug", ultimoErro ?: IOException("sem base"))
    }

    companion object {
        private val BASES = listOf(
            "https://multicanaishd.democrat",
            "https://multicanaishd.solutions",
            "https://multicanaishd.directory",
            "https://multicanaishd.now",
        )
        private val CODIGO = Regex("""(?i)^multicanais://([a-z0-9][a-z0-9_-]*)/?(?:\?.*)?$""")
        private val DATA_URL = Regex("""data-url="(https?://[^"]+)"""")
        private val HLS = Regex("""https?://[^\s"'<>]+\.(?:txt|m3u8)(?:\?[^\s"'<>]*)?""")

        fun parse(url: String): String? =
            CODIGO.matchEntire(url.trim())?.groupValues?.get(1)?.lowercase()
    }
}
