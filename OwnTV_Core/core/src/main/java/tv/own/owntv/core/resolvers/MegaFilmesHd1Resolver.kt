package tv.own.owntv.core.resolvers

import kotlinx.coroutines.CancellationException
import org.json.JSONObject
import tv.own.owntv.core.network.HttpClient
import java.io.File
import java.io.IOException

/**
 * Resolvedor megafilmeshd1:// — roda NO APARELHO, na hora do play (padrão MegaResolver).
 *
 * A lista guarda o slug (único id que a listagem expõe sem baixar 48 mil páginas):
 *   megafilmeshd1://filme/<slug>
 *   megafilmeshd1://serie|anime|dorama|novela/<slug>/<temporada>/<episódio>
 * Sem selo dub/leg: a fonte não separa áudio no catálogo (domeflix não declara;
 * embedplayer de filme é dual) — nada inventado no rótulo.
 *
 * Desenho provado em 2026-12-19:
 *   1. Página do título → iframe/botões player.php?type=…&(tmdb=<id>|id=<tt…|id>)
 *      (slug→ids em cache persistente, 30 dias; invalidado se a página der 404).
 *   2. embedyplayer.xyz/embed/<id>[?type=filme | /<t>/<e>?type=serie] → data-src dos
 *      players, completando o id que faltar (TMDB × IMDb cruzados). Pulado quando os
 *      dois ids já estão em cache. generate_token.php não é chamado (só monta essa URL).
 *   3. Fallback 1 — domeflix.cv/api/v1/embed/source/movie|tv/… → data.videoUrl mp4,
 *      token de 4h (expires), redirect 302 pra CDN, range 206 provado.
 *      404 CONTENT_UNAVAILABLE/BLOCKED = sem fonte aqui, próximo fallback sem retry.
 *   4. Fallback 2 — embedplayer (ver [EmbedPlayerResolver]): HLS 720p, token 2h,
 *      filme com áudio por+eng e legenda por; episódio /dub (leg instável/não provado,
 *      não tentado — a fonte não promete áudio). Master validado antes de entregar.
 * Os outros players do agregador ficam fora: Turnstile (streambetter/redeflix — não
 * contornar), 403 anti-robô (superflix), conexão cortada (mgeb), 404 (clickhost/
 * comprarebom). URL resolvida em cache só em memória, até 30min antes do expires.
 */
class MegaFilmesHd1Resolver(
    private val http: HttpClient,
    private val embedPlayer: EmbedPlayerResolver = EmbedPlayerResolver(http),
    idsCacheFile: File? = null,
) {

    private val cache = ResolvedUrlCache()
    private val idsCache = PersistentStringCache(idsCacheFile)

    fun isMegaFilmesHd1(url: String): Boolean =
        url.startsWith("megafilmeshd1://", ignoreCase = true)

    /** megafilmeshd1://<tipo>/<slug>[/<t>/<e>] → mp4/HLS direto com token fresco. */
    suspend fun resolve(url: String): String {
        val parsed = parse(url) ?: throw IOException("megafilmeshd1:// inválido: $url")
        cache.get(url)?.let { return it }
        val destino = resolveSemCache(parsed)
        val agora = System.currentTimeMillis() / 1000
        val expira = (tokenExpiryEpochSec(destino, "expires") ?: (agora + FALLBACK_TTL_SEC)) -
            CACHE_MARGIN_SEC
        cache.put(url, destino, expira)
        return destino
    }

    private suspend fun resolveSemCache(parsed: Parsed): String {
        var ids = idsEmCache(parsed) ?: buscarIdsNaPagina(parsed).also { guardarIds(parsed, it) }
        if (ids.tmdb == null || ids.imdb == null) {
            // Cruzar ids no agregador; falha aqui não mata a resolução se um caminho
            // (domeflix por TMDB ou embedplayer por IMDb) já for tentável.
            val atuais = ids
            runCatching { completarIdsNoEmbedy(parsed, atuais) }
                .onSuccess { completos ->
                    if (completos != atuais) {
                        ids = completos
                        guardarIds(parsed, completos)
                    }
                }
        }
        var ultimoErro: Exception? = null
        ids.tmdb?.let { tmdb ->
            try {
                return resolverDomeflix(parsed, tmdb)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                ultimoErro = e
            }
        }
        try {
            return resolverEmbedPlayer(parsed, ids)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            ultimoErro = e
        }
        throw IOException(
            "megafilmeshd1://${parsed.tipo}/${parsed.slug} sem fonte nos embeds provados",
            ultimoErro,
        )
    }

    // --- slug → ids -------------------------------------------------------


    private fun chaveIds(parsed: Parsed): String = "${parsed.tipo}/${parsed.slug}"

    private fun idsEmCache(parsed: Parsed): Ids? {
        val bruto = idsCache.get(chaveIds(parsed)) ?: return null
        val partes = bruto.split('|')
        if (partes.size != 3) return null
        val gravadoEm = partes[2].toLongOrNull() ?: return null
        if (System.currentTimeMillis() / 1000 - gravadoEm > IDS_TTL_SEC) return null
        return Ids(partes[0].ifBlank { null }, partes[1].ifBlank { null })
            .takeIf { it.tmdb != null || it.imdb != null }
    }

    private fun guardarIds(parsed: Parsed, ids: Ids) {
        if (ids.tmdb == null && ids.imdb == null) return
        idsCache.put(
            chaveIds(parsed),
            "${ids.tmdb.orEmpty()}|${ids.imdb.orEmpty()}|${System.currentTimeMillis() / 1000}",
        )
    }

    private suspend fun buscarIdsNaPagina(parsed: Parsed): Ids {
        var pagina: String? = null
        var ultimoErro: Exception? = null
        for (base in listOf("https://megafilmeshd1.com", "https://megafilmeseserieshd.xyz")) {
            try {
                pagina = http.getText(
                    "$base/${parsed.tipo}/${parsed.slug}",
                    userAgent = RESOLVER_UA,
                    timeoutMs = RESOLVER_HTTP_TIMEOUT_MS,
                    headers = mapOf("Referer" to "$base/"),
                )
                break
            } catch (e: CancellationException) {
                throw e
            } catch (e: HttpClient.HttpStatusException) {
                if (e.code == 404) idsCache.remove(chaveIds(parsed))
                ultimoErro = e
            } catch (e: Exception) {
                ultimoErro = e
            }
        }
        val paginaFinal = pagina ?: throw (ultimoErro ?: IOException("megafilmeshd1 sem pagina"))
        val ids = idsDaPagina(paginaFinal)
        if (ids.tmdb == null && ids.imdb == null) {
            throw IOException("megafilmeshd1 página sem player.php: ${parsed.slug}")
        }
        return ids
    }

    private suspend fun completarIdsNoEmbedy(parsed: Parsed, ids: Ids): Ids {
        val base = ids.tmdb ?: ids.imdb ?: return ids
        val embedyUrl = if (parsed.temporada == null) {
            "https://embedyplayer.xyz/embed/$base?type=filme"
        } else {
            "https://embedyplayer.xyz/embed/$base/${parsed.temporada}/${parsed.episodio}?type=serie"
        }
        val html = http.getText(
            embedyUrl,
            userAgent = RESOLVER_UA,
            timeoutMs = RESOLVER_HTTP_TIMEOUT_MS,
            headers = mapOf("Referer" to "https://megafilmeshd1.com/"),
        )
        val cruzados = idsDoEmbedy(html)
        return Ids(ids.tmdb ?: cruzados.tmdb, ids.imdb ?: cruzados.imdb)
    }

    // --- embeds -----------------------------------------------------------

    private suspend fun resolverDomeflix(parsed: Parsed, tmdb: String): String {
        val caminho = if (parsed.temporada == null) {
            "movie/$tmdb"
        } else {
            "tv/$tmdb/${parsed.temporada}/${parsed.episodio}"
        }
        val raw = http.getText(
            "https://domeflix.cv/api/v1/embed/source/$caminho" +
                "?host=https%3A%2F%2Fembedyplayer.xyz",
            userAgent = RESOLVER_UA,
            timeoutMs = RESOLVER_HTTP_TIMEOUT_MS,
            headers = mapOf("Referer" to "https://domeflix.cv/embed/$caminho"),
        )
        val json = runCatching { JSONObject(raw) }.getOrNull()
        val videoUrl = json?.optJSONObject("data")?.optString("videoUrl").orEmpty()
        if (json?.optBoolean("success") != true || videoUrl.isBlank()) {
            throw IOException("domeflix sem videoUrl para tmdb $tmdb")
        }
        return videoUrl
    }

    private suspend fun resolverEmbedPlayer(parsed: Parsed, ids: Ids): String {
        val referer = "https://embedyplayer.xyz/"
        // getVideo com r= raiz, como na prova desta fonte (a do pobreflix usa a página).
        val r = "https://embed.embedplayer.site/"
        return if (parsed.temporada == null) {
            val imdb = ids.imdb ?: throw IOException("embedplayer filme sem IMDb")
            embedPlayer.resolveFilm(imdb, "dub", referer, validateMaster = true, getVideoReferer = r)
        } else {
            val tmdb = ids.tmdb ?: throw IOException("embedplayer episódio sem TMDB")
            embedPlayer.resolveEpisode(
                tmdb, parsed.temporada, parsed.episodio ?: 1, "dub", referer,
                validateMaster = true, getVideoReferer = r,
            )
        }
    }

    data class Parsed(val tipo: String, val slug: String, val temporada: Int?, val episodio: Int?)

    /** TMDB/IMDb ids cruzados da página/embedy; um dos dois pode faltar. */
    data class Ids(val tmdb: String?, val imdb: String?)

    companion object {
        private const val CACHE_MARGIN_SEC = 30 * 60L
        private const val FALLBACK_TTL_SEC = 60 * 60L
        private const val IDS_TTL_SEC = 30L * 24 * 3600
        private val URL = Regex(
            """(?i)^megafilmeshd1://(filme|serie|anime|dorama|novela)/([a-z0-9][a-z0-9-]*)(?:/(\d+)/(\d+))?$""",
        )
        private val PLAYER_PHP = Regex(
            """player\.php\?[^"'\s<>]*?(?:tmdb=(\d+)|id=(tt\d+|\d+))""",
        )
        private val DATA_SRC = Regex("""data-src="([^"]+)"""")
        private val TMDB_NO_SRC = Regex("""(?:filme|movie|serie|tv)/(\d+)""")
        private val IMDB = Regex("""tt\d+""")

        /** megafilmeshd1://serie/slug/1/2 → Parsed; filme com t/e ou série sem t/e = null. */
        fun parse(url: String): Parsed? {
            val m = URL.matchEntire(url.trim()) ?: return null
            val tipo = m.groupValues[1].lowercase()
            val temporada = m.groupValues[3].toIntOrNull()
            val episodio = m.groupValues[4].toIntOrNull()
            if (tipo == "filme" && temporada != null) return null
            if (tipo != "filme" && temporada == null) return null
            return Parsed(tipo, m.groupValues[2].lowercase(), temporada, episodio)
        }

        /** Ids do iframe/botões player.php da página do título. */
        fun idsDaPagina(html: String): Ids {
            var tmdb: String? = null
            var imdb: String? = null
            for (m in PLAYER_PHP.findAll(html)) {
                val tmdbDireto = m.groupValues[1]
                val id = m.groupValues[2]
                if (tmdbDireto.isNotBlank()) tmdb = tmdb ?: tmdbDireto
                if (id.startsWith("tt")) imdb = imdb ?: id
                // Episódio vem com TMDB no id= numérico; filme idem quando sem tmdb=.
                if (id.isNotBlank() && !id.startsWith("tt")) tmdb = tmdb ?: id
            }
            return Ids(tmdb, imdb)
        }

        /** Ids cruzados dos data-src do embedyplayer (players por TMDB e por IMDb). */
        fun idsDoEmbedy(html: String): Ids {
            var tmdb: String? = null
            var imdb: String? = null
            for (m in DATA_SRC.findAll(html)) {
                val src = m.groupValues[1]
                if (imdb == null) imdb = IMDB.find(src)?.value
                if (tmdb == null) tmdb = TMDB_NO_SRC.find(src)?.groupValues?.get(1)
            }
            return Ids(tmdb, imdb)
        }
    }

}
