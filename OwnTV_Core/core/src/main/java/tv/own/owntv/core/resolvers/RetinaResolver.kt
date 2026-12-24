package tv.own.owntv.core.resolvers

import android.util.Log
import kotlinx.coroutines.CancellationException
import tv.own.owntv.core.network.HttpClient
import java.io.IOException

/** retina://tt1234567 — filme dub via cadeia embedplayer, no aparelho. */
class RetinaResolver(
    private val embed: EmbedPlayerResolver,
    private val http: HttpClient? = null,
) {
    suspend fun resolve(url: String): String {
        val tt = parse(url) ?: throw IOException("retina:// invalido")
        return try {
            try {
                embed.resolveFilm(tt, "dub", "https://cudofilmes.com/", validateMaster = true)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                try {
                    embed.resolveFilm(tt, "dub", "https://myfilmebi.org/", validateMaster = true)
                } catch (e2: CancellationException) {
                    throw e2
                } catch (e2: Exception) {
                    watchplay(tt, url) ?: throw e2
                }
            }
        } catch (e: CancellationException) { throw e }
        catch (e: Exception) {
            Log.w("NightResolver", "falhou: " + e.message)
            throw resolverFailure(url.substringBefore('?'), e)
        }
    }

    /** Rota reserva v2.watchplay.shop/movie/<tt> → playlist no HTML. */
    private suspend fun watchplay(tt: String, schemeUrl: String): String? {
        val client = http ?: return null
        val pagina = "https://v2.watchplay.shop/movie/$tt"
        val html = runCatching {
            client.getText(
                pagina,
                userAgent = RESOLVER_UA,
                timeoutMs = RESOLVER_HTTP_TIMEOUT_MS,
                headers = mapOf("Referer" to "https://myfilmebi.org/"),
            )
        }.getOrNull() ?: return null
        val playlist = PLAYLIST.find(html.replace("\\/", "/"))?.value ?: return null
        val headers = "Referer: $pagina"
        ResolverHeaders.put(schemeUrl, headers)
        ResolverHeaders.put(playlist, headers)
        return playlist
    }

    companion object {
        private val RE = Regex("""(?i)^retina://(tt\d+)/?(?:\?.*)?$""")
        private val PLAYLIST = Regex("""https?://[^\s"'<>]+playlist\.m3u8[^\s"'<>]*""")
        fun parse(url: String): String? = RE.matchEntire(url.trim())?.groupValues?.get(1)?.lowercase()
    }
}
