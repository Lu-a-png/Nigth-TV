package tv.own.owntv.core.resolvers

import android.util.Log
import kotlinx.coroutines.CancellationException
import org.json.JSONObject
import tv.own.owntv.core.network.HttpClient
import java.io.IOException

/**
 * Resolvedor rivo:// — roda NO APARELHO, na hora do play.
 * A lista guarda só o código por tmdb:
 *  - filme: rivo://<tmdb>?audio=dub|leg
 *  - série: rivo://<tmdb>:1:2?audio=dub|leg (fonte-serie expande)
 * Catálogo lista servidores; cada servidor devolve sources com
 * rótulo de áudio. Tenta servidor a servidor até um entregar
 * stream do áudio pedido. Sem cache: stream assinado.
 */
class RivoResolver(private val http: HttpClient) {

    fun isRivo(url: String): Boolean =
        url.startsWith("rivo://", ignoreCase = true)

    suspend fun resolve(rivoUrl: String): String {
        val parsed = parse(rivoUrl)
            ?: throw IOException("rivo:// inválido: $rivoUrl")
        try {
            val servidoresJson = http.getText(
                "$BASE/api/servers?v=7",
                userAgent = RESOLVER_UA,
                headers = apiHeaders(),
                timeoutMs = TIMEOUT_MS,
            )
            val servidores = JSONObject(servidoresJson).optJSONArray("servers")
                ?: throw IOException("rivo sem servidores")
            val tipo = if (parsed.season != null) "tv" else "movie"
            var reserva: String? = null
            var ultimoErro: Exception? = null
            for (i in 0 until servidores.length()) {
                val servidor = servidores.optJSONObject(i) ?: continue
                val id = servidor.optString("id")
                if (id.isBlank()) continue
                try {
                    var url = "$BASE/api/source/$tipo/${parsed.tmdb}?server=$id"
                    if (parsed.season != null) {
                        url = "$BASE/api/source/$tipo/${parsed.tmdb}" +
                            "?s=${parsed.season}&e=${parsed.episode}&server=$id"
                    }
                    val json = http.getText(
                        url,
                        userAgent = RESOLVER_UA,
                        headers = apiHeaders(),
                        timeoutMs = TIMEOUT_MS,
                    )
                    val sources = JSONObject(json).optJSONArray("sources") ?: continue
                    for (j in 0 until sources.length()) {
                        val s = sources.optJSONObject(j) ?: continue
                        val stream = s.optString("url")
                        if (!stream.startsWith("http")) continue
                        val rotulo = (s.optString("label") + " " +
                            s.optString("language")).lowercase()
                        val dublado = rotulo.contains("dublado") ||
                            rotulo.contains("portugu")
                        val legendado = rotulo.contains("legendado")
                        val casa = when (parsed.audio) {
                            "dub" -> dublado && !legendado
                            "leg" -> legendado || !dublado
                            else -> true
                        }
                        if (casa) return entregar(rivoUrl, stream)
                        if (reserva == null) reserva = stream
                    }
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    ultimoErro = e
                }
            }
            val streamFinal = reserva
                ?: throw (ultimoErro ?: IOException("rivo sem stream"))
            return entregar(rivoUrl, streamFinal)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.w("NightResolver", "falhou: " + e.message)
            throw resolverFailure(rivoUrl.substringBefore('?'), e)
        }
    }

    private fun entregar(rivoUrl: String, stream: String): String {
        val headers = "User-Agent: $RESOLVER_UA\nReferer: $BASE/\nOrigin: $BASE"
        ResolverHeaders.put(rivoUrl, headers)
        ResolverHeaders.put(stream, headers)
        Log.d("NightResolver", "headers=" + headers.lineSequence().count())
        return stream
    }

    private fun apiHeaders(): Map<String, String> = mapOf(
        "Referer" to "$BASE/",
        "Accept" to "application/json, text/plain, */*",
        "X-Requested-With" to "XMLHttpRequest",
    )

    data class Parsed(
        val tmdb: String,
        val season: String?,
        val episode: String?,
        val audio: String?,
    )

    companion object {
        private const val BASE = "https://f.rivo.st"
        private const val TIMEOUT_MS = 10_000L
        private val CODIGO = Regex(
            """(?i)^rivo://(\d+)(?::(\d+):(\d+))?/?(?:\?.*)?$""",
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
