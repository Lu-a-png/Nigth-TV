package tv.own.owntv.core.resolvers

import android.util.Log
import kotlinx.coroutines.CancellationException
import org.json.JSONObject
import tv.own.owntv.core.network.HttpClient
import java.io.IOException

/**
 * Resolvedor kingcine:// — roda NO APARELHO, na hora do play (padrão TvPlay).
 * Fonte de RESERVA (servidor único, latência 15–25 s no VOD).
 *
 * A lista guarda só o código:
 *  - canal:  kingcine://tv/<id>            → GET /stream/tv/kc-tv:<id>.json
 *  - filme:  kingcine://tt1234567?audio=dub|leg
 *  - série:  kingcine://tt1234567:1:2?audio=dub|leg  (1 linha por episódio)
 *            → GET /stream/movie|series/<tt>[:temp:ep].json
 *
 * A resposta traz dezenas de streams; o 1º é promo (externalUrl, sem url) e
 * cai fora. Filtra pelo áudio do bloco (dub/leg; dual serve pros dois),
 * prefere 1080p > 720p > resto, e grava os proxyHeaders nas duas chaves
 * (código da lista e URL final), como os outros resolvedores. Sem cache:
 * token curto (1–5 h) e cacheMaxAge de 60–120 s.
 */
class KingCineResolver(private val http: HttpClient) {

    fun isKingCine(url: String): Boolean =
        url.startsWith("kingcine://", ignoreCase = true)

    suspend fun resolve(kingUrl: String): String {
        val parsed = parse(kingUrl)
            ?: throw IOException("kingcine:// inválido: $kingUrl")
        try {
            val json = http.getText(
                "$BASE${parsed.path}",
                userAgent = RESOLVER_UA,
                timeoutMs = TIMEOUT_MS,
            )
            val chosen = streamDe(json, parsed.audio)
                ?: throw IOException("kingcine sem stream para ${parsed.path}")
            chosen.second?.let {
                ResolverHeaders.put(kingUrl, it)
                ResolverHeaders.put(chosen.first, it)
            }
            Log.d("NightResolver", "headers=" + (chosen.second?.lineSequence()?.count() ?: 0))
            return chosen.first
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.w("NightResolver", "falhou: " + e.message)
            throw resolverFailure(kingUrl.substringBefore('?'), e)
        }
    }

    data class Parsed(val path: String, val audio: String?)

    companion object {
        private const val BASE = "https://79-182-27-188.sslip.io"

        /** Latência medida 15–25 s agregando origens; teto folgado. */
        private const val TIMEOUT_MS = 40_000L

        private val TV = Regex("""(?i)^kingcine://tv/([a-z0-9][a-z0-9._-]*)/?(?:\?.*)?$""")
        private val VOD = Regex(
            """(?i)^kingcine://(tt\d+)(?::(\d+):(\d+))?/?(?:\?(.*))?$""",
        )

        fun parse(url: String): Parsed? {
            val clean = url.trim()
            TV.matchEntire(clean)?.let {
                return Parsed("/stream/tv/kc-tv:${it.groupValues[1].lowercase()}.json", null)
            }
            val m = VOD.matchEntire(clean) ?: return null
            val tt = m.groupValues[1].lowercase()
            val season = m.groupValues[2]
            val episode = m.groupValues[3]
            val audio = m.groupValues[4]
                .split('&').firstOrNull { it.startsWith("audio=", ignoreCase = true) }
                ?.substringAfter('=')?.lowercase()
                ?.takeIf { it == "dub" || it == "leg" }
            val path = if (season.isNotBlank()) {
                "/stream/series/$tt:$season:$episode.json"
            } else {
                "/stream/movie/$tt.json"
            }
            return Parsed(path, audio)
        }

        fun streamUrlDe(json: String, audio: String? = null): String? =
            streamDe(json, audio)?.first

        /**
         * Melhor stream http(s) de `streams[]`: promo (sem url) fora, áudio do
         * bloco primeiro (dual serve pros dois), 1080p > 720p > resto, ordem
         * original como desempate. Devolve URL + proxyHeaders dela.
         */
        fun streamDe(json: String, audio: String? = null): Pair<String, String?>? {
            val streams = runCatching { JSONObject(json) }.getOrNull()
                ?.optJSONArray("streams") ?: return null
            data class Cand(val url: String, val headers: String?, val score: Int, val idx: Int)
            val cands = mutableListOf<Cand>()
            for (i in 0 until streams.length()) {
                val item = streams.optJSONObject(i) ?: continue
                val url = item.optString("url").orEmpty()
                if (!url.startsWith("http")) continue
                val rotulo = (item.optString("name") + " " + item.optString("title"))
                    .lowercase()
                var score = 0
                if (audio != null) {
                    val dual = "dual" in rotulo
                    val bate = when (audio) {
                        "dub" -> dual || "dublado" in rotulo || "🇧🇷" in rotulo
                        else -> dual || "legendado" in rotulo || "legenda" in rotulo
                    }
                    if (bate) score += 100
                }
                score += when {
                    "1080" in rotulo -> 30
                    "720" in rotulo -> 20
                    "4k" in rotulo || "2160" in rotulo -> 10
                    "480" in rotulo || "360" in rotulo || "240" in rotulo -> 0
                    else -> 5
                }
                val req = item.optJSONObject("behaviorHints")
                    ?.optJSONObject("proxyHeaders")?.optJSONObject("request")
                val headers = req?.keys()?.asSequence()
                    ?.mapNotNull { k ->
                        val v = req.optString(k).takeIf { it.isNotBlank() }
                            ?: return@mapNotNull null
                        "$k: $v"
                    }
                    ?.joinToString(System.lineSeparator())
                    ?.takeIf { it.isNotBlank() }
                cands += Cand(url, headers, score, i)
            }
            val best = cands.maxWithOrNull(
                compareBy<Cand> { it.score }.thenBy { -it.idx },
            ) ?: return null
            return best.url to best.headers
        }
    }
}
