package tv.own.owntv.core.resolvers

import android.util.Log
import kotlinx.coroutines.CancellationException
import org.json.JSONObject
import tv.own.owntv.core.network.HttpClient
import java.io.IOException

/**
 * Resolvedor kairou:// — roda NO APARELHO, na hora do play.
 * A lista guarda só o código por tmdb:
 *  - filme: kairou://<tmdb>?audio=dub|leg
 *  - série: kairou://<tmdb>:1:2?audio=dub|leg (fonte-serie expande)
 * API de extração devolve sources com faixa de áudio declarada;
 * escolhe a que casa com o áudio do bloco. Sem cache.
 */
class KairouResolver(private val http: HttpClient) {

    fun isKairou(url: String): Boolean =
        url.startsWith("kairou://", ignoreCase = true)

    suspend fun resolve(kairouUrl: String): String {
        val parsed = parse(kairouUrl)
            ?: throw IOException("kairou:// inválido: $kairouUrl")
        try {
            val tipo = if (parsed.season != null) "tv" else "movie"
            var url = "https://www.kairou.space/api/extract?type=$tipo&tmdbId=${parsed.tmdb}"
            if (parsed.season != null) {
                url += "&season=${parsed.season}&episode=${parsed.episode}"
            }
            val cookie = sessao()
            val json = http.getText(
                url,
                userAgent = RESOLVER_UA,
                headers = mapOf(
                    "Referer" to "https://www.kairou.space/",
                    "Accept" to "application/json, text/plain, */*",
                    "Cookie" to cookie,
                ),
                timeoutMs = TIMEOUT_MS,
            )
            val obj = JSONObject(json)
            if (!obj.optBoolean("ok")) throw IOException("kairou recusou")
            val sources = obj.optJSONArray("sources")
                ?: throw IOException("kairou sem sources")
            var escolhida: String? = null
            var reserva: String? = null
            for (i in 0 until sources.length()) {
                val s = sources.optJSONObject(i) ?: continue
                val kind = s.optString("kind").lowercase()
                if (kind != "hls" && kind != "mp4") continue
                val altura = s.optInt("height", 0)
                if (altura >= 2160) continue
                val stream = s.optString("url").ifBlank { s.optString("proxiedUrl") }
                if (!stream.startsWith("http")) continue
                val faixas = mutableListOf<String>()
                val tracks = s.optJSONArray("audioTracks")
                if (tracks != null) {
                    for (j in 0 until tracks.length()) {
                        faixas.add(tracks.optJSONObject(j)?.optString("language") ?: "")
                    }
                }
                val dublado = faixas.any { it.lowercase().startsWith("pt") }
                val casa = if (parsed.audio == "dub") dublado else !dublado
                if (casa && escolhida == null) escolhida = stream
                if (reserva == null) reserva = stream
            }
            val streamFinal = escolhida ?: reserva
                ?: throw IOException("kairou sem stream")
            val headers = "User-Agent: $RESOLVER_UA\n" +
                "Referer: https://www.kairou.space/\nOrigin: https://www.kairou.space"
            ResolverHeaders.put(kairouUrl, headers)
            ResolverHeaders.put(streamFinal, headers)
            Log.d("NightResolver", "headers=" + headers.lineSequence().count())
            return streamFinal
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.w("NightResolver", "falhou: " + e.message)
            throw resolverFailure(kairouUrl.substringBefore('?'), e)
        }
    }

    /** Sessão com desafio: prova de trabalho SHA-256 curta, cookie volta. */
    private suspend fun sessao(): String {
        val desafioJson = http.getText(
            "https://www.kairou.space/api/playback/challenge",
            userAgent = RESOLVER_UA,
            headers = mapOf(
                "Referer" to "https://www.kairou.space/",
                "X-Kairou-Playback" to "1",
            ),
            timeoutMs = TIMEOUT_MS,
        )
        val desafio = JSONObject(desafioJson).optString("challenge")
        if (desafio.isBlank()) throw IOException("kairou sem desafio")
        val bits = desafio.split('.').getOrNull(2)?.toIntOrNull() ?: 12
        val digest = java.security.MessageDigest.getInstance("SHA-256")
        var nonce = 0
        while (nonce < 2_000_000) {
            val hash = digest.digest("$desafio:$nonce".toByteArray())
            var zeros = 0
            for (byte in hash) {
                val v = byte.toInt() and 0xFF
                if (v == 0) {
                    zeros += 8
                } else {
                    zeros += Integer.numberOfLeadingZeros(v) - 24
                    break
                }
            }
            if (zeros >= bits) break
            nonce++
        }
        return http.postForCookies(
            "https://www.kairou.space/api/playback/session",
            userAgent = RESOLVER_UA,
            headers = mapOf(
                "Referer" to "https://www.kairou.space/",
                "X-Kairou-Playback" to "1",
                "X-Kairou-Challenge" to desafio,
                "X-Kairou-Nonce" to nonce.toString(),
            ),
            timeoutMs = TIMEOUT_MS,
        )
    }

    data class Parsed(
        val tmdb: String,
        val season: String?,
        val episode: String?,
        val audio: String?,
    )

    companion object {
        private const val TIMEOUT_MS = 15_000L
        private val CODIGO = Regex(
            """(?i)^kairou://(\d+)(?::(\d+):(\d+))?/?(?:\?.*)?$""",
        )

        fun parse(url: String): Parsed? {
            val m = CODIGO.matchEntire(url.trim()) ?: return null
            val audio = when {
                url.contains("audio=dub", true) -> "dub"
                url.contains("audio=leg", true) -> "leg"
                else -> null
            }
            return Parsed(
                m.groupValues[1],
                m.groupValues[2].ifBlank { null },
                m.groupValues[3].ifBlank { null },
                audio,
            )
        }
    }
}
