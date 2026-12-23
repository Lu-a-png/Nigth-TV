package tv.own.owntv.core.resolvers

import android.util.Log
import kotlinx.coroutines.CancellationException
import java.io.IOException

/** retina://tt1234567 — filme dub via cadeia embedplayer, no aparelho. */
class RetinaResolver(private val embed: EmbedPlayerResolver) {
    suspend fun resolve(url: String): String {
        val tt = parse(url) ?: throw IOException("retina:// invalido")
        return try {
            embed.resolveFilm(tt, "dub", "https://mc-filmes.com/", validateMaster = true)
        } catch (e: CancellationException) { throw e }
        catch (e: Exception) {
            Log.w("NightResolver", "falhou: " + e.message)
            throw resolverFailure(url.substringBefore('?'), e)
        }
    }
    companion object {
        private val RE = Regex("""(?i)^retina://(tt\d+)/?(?:\?.*)?$""")
        fun parse(url: String): String? = RE.matchEntire(url.trim())?.groupValues?.get(1)?.lowercase()
    }
}
