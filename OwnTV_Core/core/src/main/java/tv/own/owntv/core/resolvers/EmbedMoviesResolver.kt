package tv.own.owntv.core.resolvers

import android.util.Log
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch
import org.json.JSONObject
import tv.own.owntv.core.network.HttpClient
import java.io.IOException

/**
 * Resolvedor embedmovies:// — roda NO APARELHO, na hora do play.
 * Fonte de RESERVA dublada (cadeia longa, ~16 s medidos).
 *
 * A lista guarda só o código por tmdb:
 *  - filme: embedmovies://<tmdb>?audio=dub
 *  - série: embedmovies://<tmdb>:1:2?audio=dub (fonte-serie expande)
 *
 * Cadeia: busca por tmdb no catálogo → invólucro myembed (Sec-Fetch-Dest
 * iframe) → opções PlayerFlix → WatchPlay (playlist no HTML) ou VIP
 * embedplayer2 (getVideo, mesmo motor da Aldebarã). Cabeçalhos de
 * reprodução nas duas chaves. Sem cache: URL final assinada/expira.
 */
class EmbedMoviesResolver(
    private val http: HttpClient,
    /** Cache de mapeamento tmdb->embed em disco leve; null em testes. */
    private val mappingCacheFile: java.io.File? = null,
) {
    private val mappingCache = PersistentStringCache(mappingCacheFile)

    fun isEmbedMovies(url: String): Boolean =
        url.startsWith("embedmovies://", ignoreCase = true)

    suspend fun resolve(embedUrl: String): String {
        val parsed = parse(embedUrl)
            ?: throw IOException("embedmovies:// inválido: $embedUrl")
        try {
            val embed = buscaEmbed(parsed)
                ?: throw IOException("embedmovies sem titulo")
            val playerPage = paginaPlayer(embed, parsed)
            val opcoes = opcoes(playerPage, parsed).take(3)
            if (opcoes.isEmpty()) throw IOException("embedmovies sem opcao")
            // Opções em paralelo: primeira que entregar vence, resto cancela.
            val (url, headers) = kotlinx.coroutines.coroutineScope {
                val winner = kotlinx.coroutines.CompletableDeferred<Pair<String, String>>()
                var failures = 0
                var ultimo: Exception? = null
                val jobs = opcoes.map { opcao ->
                    launch {
                        try {
                            winner.complete(resolveOpcao(opcao, playerPage))
                        } catch (e: CancellationException) {
                            throw e
                        } catch (e: Exception) {
                            synchronized(winner) {
                                ultimo = e
                                if (++failures == opcoes.size) {
                                    winner.completeExceptionally(
                                        ultimo ?: IOException("embedmovies sem opcao"),
                                    )
                                }
                            }
                        }
                    }
                }
                try {
                    winner.await()
                } finally {
                    jobs.forEach { it.cancel() }
                }
            }
            ResolverHeaders.put(embedUrl, headers)
            ResolverHeaders.put(url, headers)
            Log.d("NightResolver", "headers=" + headers.lineSequence().count())
            return url
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.w("NightResolver", "falhou: " + e.message)
            throw resolverFailure(embedUrl.substringBefore('?'), e)
        }
    }

    private suspend fun buscaEmbed(parsed: Parsed): String? {
        val tipoCache = if (parsed.season != null) "tv" else "movie"
        mappingCache.get(parsed.tmdb + "|" + tipoCache)?.let { return it }
        val json = http.postForm(
            "https://embedmovies.org/inc/Ajax.php",
            mapOf("type" to "search", "search" to parsed.tmdb),
            userAgent = UA_DESKTOP,
            headers = apiHeaders("https://embedmovies.org/"),
            timeoutMs = TIMEOUT_MS,
        )
        val results = JSONObject(json).optJSONArray("results") ?: return null
        val tipo = if (parsed.season != null) "tv" else "movie"
        for (i in 0 until results.length()) {
            val item = results.optJSONObject(i) ?: continue
            if (item.optString("tmdb_id") == parsed.tmdb &&
                item.optString("type") == tipo
            ) {
                val embed = item.optString("embed")
                if (embed.startsWith("https://") &&
                    (embed.contains("myembed.biz") || embed.contains("playerflix.ink"))
                ) {
                    mappingCache.put(parsed.tmdb + "|" + tipo, embed)
                    return embed
                }
            }
        }
        return null
    }

    private suspend fun paginaPlayer(embed: String, parsed: Parsed): String {
        var url = embed
        if (parsed.season != null) url = "$embed/${parsed.season}/${parsed.episode}"
        if (url.contains("playerflix.ink")) return url
        val html = http.getText(
            url,
            userAgent = UA_DESKTOP,
            headers = mapOf(
                "Referer" to "https://embedmovies.org/",
                "Sec-Fetch-Dest" to "iframe",
                "Accept-Language" to "pt-BR,pt;q=0.9",
            ),
            timeoutMs = TIMEOUT_MS,
        )
        val iframe = IFRAME.find(html)?.groupValues?.get(1)
            ?: throw IOException("embedmovies sem iframe")
        return iframe.replace("&amp;", "&")
    }

    private data class Opcao(val embed: String, val embedId: String)

    private suspend fun opcoes(playerPage: String, parsed: Parsed): List<Opcao> {
        val id = playerPage.substringAfterLast('/').substringBefore('?')
        val ajax = if (parsed.season != null) {
            "https://playerflix.ink/inc/Ajax.php?type=tv&id=$id" +
                "&season=${parsed.season}&episode=${parsed.episode}"
        } else {
            "https://playerflix.ink/inc/Ajax.php?type=movie&id=$id" +
                "&season=null&episode=null"
        }
        val json = http.getText(
            ajax,
            userAgent = UA_DESKTOP,
            headers = apiHeaders(playerPage),
            timeoutMs = TIMEOUT_MS,
        )
        val options = JSONObject(json).optJSONObject("data")
            ?.optJSONArray("options") ?: return emptyList()
        val lista = mutableListOf<Opcao>()
        for (i in 0 until options.length()) {
            val o = options.optJSONObject(i) ?: continue
            if (o.optString("budget") == "danger") continue
            val embed = o.optString("embed")
            if (embed.contains("watchplay.shop") ||
                embed.contains("embedplayer2.xyz") ||
                embed.contains("vaiquecol.com")
            ) {
                lista.add(Opcao(embed, o.optString("embed_id")))
            }
        }
        // VIP primeiro: master com variantes; WatchPlay de reserva.
        return lista.sortedBy { if (it.embed.contains("watchplay")) 0 else 1 }
    }

    private suspend fun resolveOpcao(opcao: Opcao, playerPage: String): Pair<String, String> {
        val origem = "https://" + playerPage.substringAfter("://").substringBefore('/') + "/"
        if (opcao.embed.contains("watchplay.shop")) {
            val urls = listOf(
                opcao.embed,
                opcao.embed.replace("v1.watchplay.shop", "v2.watchplay.shop"),
            ).distinct()
            var ultimoErro: Exception? = null
            for (url in urls) {
                try {
                    val html = http.getText(
                        url,
                        userAgent = UA_DESKTOP,
                        headers = mapOf("Referer" to origem),
                        timeoutMs = TIMEOUT_MS,
                    )
                    val playlist = PLAYLIST.find(html.replace("\\/", "/"))?.value
                        ?: throw IOException("embedmovies sem playlist")
                    // Valida o manifesto: playlist morta não vence a corrida.
                    val manifesto = http.getText(
                        playlist,
                        userAgent = UA_DESKTOP,
                        headers = mapOf("Referer" to url),
                        timeoutMs = TIMEOUT_MS,
                    )
                    if (!manifesto.contains("#EXTM3U")) {
                        throw IOException("embedmovies playlist invalida")
                    }
                    return playlist to headersReproducao(url)
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    ultimoErro = e
                }
            }
            throw ultimoErro ?: IOException("embedmovies sem playlist")
        }
        val hash = opcao.embedId.takeIf { it.length == 32 }
            ?: throw IOException("embedmovies sem hash")
        val host = "https://" + opcao.embed.substringAfter("://").substringBefore('/')
        val json = http.postForm(
            "$host/player/index.php?data=$hash&do=getVideo",
            mapOf("hash" to hash, "r" to origem),
            userAgent = UA_DESKTOP,
            headers = apiHeaders(opcao.embed),
            timeoutMs = TIMEOUT_MS,
        )
        val obj = JSONObject(json)
        val url = obj.optString("securedLink").ifBlank { obj.optString("videoSource") }
        if (url.isBlank() || !obj.optBoolean("hls")) {
            throw IOException("embedmovies getVideo vazio")
        }
        return url to headersReproducao(opcao.embed)
    }

    private fun apiHeaders(referer: String): Map<String, String> = mapOf(
        "Referer" to referer,
        "X-Requested-With" to "XMLHttpRequest",
        "Accept-Language" to "pt-BR,pt;q=0.9",
    )

    private fun headersReproducao(pagina: String): String {
        val origem = "https://" + pagina.substringAfter("://").substringBefore('/')
        return "User-Agent: $UA_DESKTOP\nReferer: $pagina\nOrigin: $origem"
    }

    data class Parsed(val tmdb: String, val season: String?, val episode: String?)

    companion object {
        private const val TIMEOUT_MS = 8_000L
        private const val UA_DESKTOP =
            "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 " +
                "(KHTML, like Gecko) Chrome/137.0.0.0 Safari/537.36"

        private val CODIGO = Regex(
            """(?i)^embedmovies://(\d+)(?::(\d+):(\d+))?/?(?:\?.*)?$""",
        )
        private val IFRAME = Regex("""<iframe[^>]+src="([^"]+)"""")
        private val PLAYLIST = Regex("""https?://[^\s"'<>]+playlist\.m3u8[^\s"'<>]*""")

        fun parse(url: String): Parsed? {
            val m = CODIGO.matchEntire(url.trim()) ?: return null
            return Parsed(
                m.groupValues[1],
                m.groupValues[2].ifBlank { null },
                m.groupValues[3].ifBlank { null },
            )
        }
    }
}
