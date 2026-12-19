package tv.own.owntv.core.resolvers

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import org.json.JSONObject
import tv.own.owntv.core.network.HttpClient
import java.io.IOException

/**
 * The embedplayer chain, shared by megafilmeshd1:// (fallback 2) and pobreflix://
 * (legendado, proven path). Proven 2026-12-19 in both vettings:
 *
 *   GET embed.embedplayer.site/<imdb>            (film; lang blocks dub/leg, each with idS)
 *   GET embed.embedplayer.site/tv/<tmdb>/<t>/<e>/dub|leg   (episode; leg is unstable)
 *   POST embed.embedplayer.site/stream          form idS=<idS> → embedplayer2.xyz/video/<code>
 *   POST embedplayer2.xyz/player/index.php?data=<code>&do=getVideo
 *        form hash=<code>&r=<referer> → {securedLink: master HLS, md5+expires, 2h}
 *
 * Film masters carry original audio + subtitles (and, when the dub block is picked, a
 * Portuguese audio track too — proven on Lilo & Stitch). The idS changes every visit and
 * is never cached. getVideo sometimes answers empty: retry up to 3 times, 1s apart.
 * "Nenhum Servidor Disponível" / no idS = no source in this embed.
 */
class EmbedPlayerResolver(
    private val http: HttpClient,
    /** Waits between getVideo retries; tests pass their own. */
    private val wait: suspend (Long) -> Unit = { delay(it) },
) {

    /**
     * Film by IMDb id. [preferredLang] ("dub"/"leg") picks that lang block's idS when the
     * page has one; otherwise the first block. [pageReferer] is who linked here (embedy /
     * pobreflix). [validateMaster] GETs the master before returning it (megafilmeshd1
     * design: a securedLink whose master 404s was measured). Returns the master URL.
     */
    suspend fun resolveFilm(
        imdbId: String,
        preferredLang: String?,
        pageReferer: String,
        validateMaster: Boolean,
        getVideoReferer: String? = null,
    ): String = resolvePath(imdbId, preferredLang, pageReferer, validateMaster, getVideoReferer)

    /** Episode by TMDB id + season/episode + audio ("dub"/"leg"). */
    suspend fun resolveEpisode(
        tmdbId: String,
        season: Int,
        episode: Int,
        audio: String,
        pageReferer: String,
        validateMaster: Boolean,
        getVideoReferer: String? = null,
    ): String = resolvePath(
        "tv/$tmdbId/$season/$episode/$audio", null, pageReferer, validateMaster, getVideoReferer,
    )

    private suspend fun resolvePath(
        path: String,
        preferredLang: String?,
        pageReferer: String,
        validateMaster: Boolean,
        getVideoReferer: String?,
    ): String {
        val pageUrl = "https://embed.embedplayer.site/$path"
        val html = http.getText(pageUrl, userAgent = RESOLVER_UA, timeoutMs = RESOLVER_HTTP_TIMEOUT_MS, headers = mapOf("Referer" to pageReferer))
        val candidates = idSCandidates(html, preferredLang)
        if (candidates.isEmpty()) {
            throw IOException("embedplayer sem servidor/idS: $path")
        }
        var ultimoErro: Exception? = null
        for (idS in candidates) {
            try {
                val link = resolveIdS(idS, pageUrl, getVideoReferer ?: pageUrl)
                if (validateMaster) {
                    // A minted securedLink can still 404 at the master (measured); only
                    // hand the player a master that answers.
                    http.getText(link, userAgent = RESOLVER_UA, timeoutMs = RESOLVER_HTTP_TIMEOUT_MS)
                }
                return link
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                ultimoErro = e
            }
        }
        throw IOException("embedplayer não resolveu: $path", ultimoErro)
    }

    private suspend fun resolveIdS(idS: String, pageUrl: String, getVideoReferer: String): String {
        val streamJson = http.postForm(
            "https://embed.embedplayer.site/stream",
            form = mapOf("idS" to idS),
            userAgent = RESOLVER_UA,
            timeoutMs = RESOLVER_HTTP_TIMEOUT_MS,
            headers = mapOf(
                "Referer" to pageUrl,
                "X-Requested-With" to "XMLHttpRequest",
            ),
        )
        val codigo = embedCode(streamJson)
            ?: throw IOException("embedplayer /stream sem código de embed")
        var ultimoErro: Exception? = null
        repeat(GET_VIDEO_ATTEMPTS) { attempt ->
            try {
                val raw = http.postForm(
                    "https://embedplayer2.xyz/player/index.php?data=$codigo&do=getVideo",
                    form = mapOf("hash" to codigo, "r" to getVideoReferer),
                    userAgent = RESOLVER_UA,
                    timeoutMs = RESOLVER_HTTP_TIMEOUT_MS,
                    headers = mapOf(
                        "Referer" to "https://embedplayer2.xyz/video/$codigo",
                        "X-Requested-With" to "XMLHttpRequest",
                    ),
                )
                val link = runCatching { JSONObject(raw) }.getOrNull()
                    ?.let { it.optString("securedLink").ifBlank { it.optString("videoSource") } }
                    .orEmpty()
                if (link.isNotBlank()) return link
                ultimoErro = IOException("embedplayer getVideo vazio")
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                ultimoErro = e
            }
            if (attempt < GET_VIDEO_ATTEMPTS - 1) wait(GET_VIDEO_WAIT_MS)
        }
        throw IOException("embedplayer getVideo não resolveu", ultimoErro)
    }

    companion object {
        private const val GET_VIDEO_ATTEMPTS = 3
        private const val GET_VIDEO_WAIT_MS = 1_000L
        private val IDS = Regex("""idS="([0-9A-Fa-f]{32,})"""")
        private val LANG_BLOCK = Regex("""players_select_items[^>]*lang="(\w+)"""")
        private val EMBED_CODE = Regex("""embedplayer2\.xyz\\?/video\\?/([A-Za-z0-9]+)""")

        /**
         * idS candidates from an embedplayer page, preferred lang block first (film pages
         * split dub/leg blocks, each with its own idS), at most 2 — the vetting tried 2
         * per block. No lang blocks (episode page) → the page's idS in order.
         */
        fun idSCandidates(html: String, preferredLang: String?): List<String> {
            val blocks = ArrayList<Pair<String, String>>()
            val matches = LANG_BLOCK.findAll(html).toList()
            for ((index, match) in matches.withIndex()) {
                val start = match.range.last + 1
                val end = matches.getOrNull(index + 1)?.range?.first ?: html.length
                blocks += match.groupValues[1].lowercase() to html.substring(start, end)
            }
            val ordered = if (preferredLang == null) {
                blocks
            } else {
                blocks.sortedByDescending { it.first == preferredLang }
            }
            val fromBlocks = ordered.firstOrNull { IDS.containsMatchIn(it.second) }
                ?.let { IDS.findAll(it.second).map { m -> m.groupValues[1] }.toList() }
            val all = fromBlocks ?: IDS.findAll(html).map { it.groupValues[1] }.toList()
            return all.distinct().take(2)
        }

        /** embedplayer2 video code from the /stream answer (JSON file field or raw text). */
        fun embedCode(streamAnswer: String): String? {
            val fromJson = runCatching { JSONObject(streamAnswer) }.getOrNull()
                ?.optJSONObject("resources")?.optJSONArray("sources")
                ?.optJSONObject(0)?.optString("file")
            val text = fromJson?.takeIf { it.isNotBlank() } ?: streamAnswer
            return EMBED_CODE.find(text)?.groupValues?.get(1)
        }
    }
}
