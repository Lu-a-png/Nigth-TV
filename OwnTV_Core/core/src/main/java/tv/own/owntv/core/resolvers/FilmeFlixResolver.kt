package tv.own.owntv.core.resolvers

import kotlinx.coroutines.CancellationException
import org.json.JSONObject
import tv.own.owntv.core.network.HttpClient
import java.io.IOException

/**
 * Resolvedor filmeflix:// — roda NO APARELHO, na hora do play (padrão MegaResolver).
 *
 * A lista guarda `filmeflix://movie/<post_id>?nume=<opção>` (filme) ou
 * `filmeflix://tv/<post_id>?nume=<opção>` (episódio), com o áudio no rótulo da fonte.
 * O `nume` gravado na coleta é o que torna a resolução direta: a página do título não
 * é buscável pelo id (403 medido), então o app não teria como descobrir qual opção é
 * dub/leg em tempo de play.
 *
 * Mecanismo provado em 2026-12-19 (5 casos, dub/leg/episódio):
 *   1. POST filmeflix.courses/wp-admin/admin-ajax.php
 *      action=doo_player_ajax&post=<id>&nume=<n>&type=<movie|tv> (sem nonce/login)
 *      → {"embed_url":"https://vidmoly.org/embed-<código>.html"} (opção 1 = Vidmoly;
 *      a opção 2/Abyss não tem extração provada e não entra na lista).
 *   2. GET do embed → master HLS *.vmptp.online/.../master.m3u8?t=…&s=<epoch>&e=43200
 *      (12h, parâmetro asn sugere vínculo com a rede de quem resolve).
 * Cache em memória até s+e−30min. Resolução é lenta (ajax+embed ≈14–18s medidos):
 * só no play, nunca em massa na navegação. 1 repetição do passo que falhou, exceto
 * ajax 403 (host instável conhecido — não insistir, cai pra próxima fonte do bloco).
 */
class FilmeFlixResolver(private val http: HttpClient) {

    private val cache = ResolvedUrlCache()

    fun isFilmeFlix(url: String): Boolean = url.startsWith("filmeflix://", ignoreCase = true)

    /** filmeflix://movie|tv/<post_id>?nume=<n> → master HLS com token fresco. */
    suspend fun resolve(filmeFlixUrl: String): String {
        val parsed = parse(filmeFlixUrl) ?: throw IOException("filmeflix:// inválido: $filmeFlixUrl")
        cache.get(filmeFlixUrl)?.let { return it }
        val master = resolveSemCache(parsed)
        val agora = System.currentTimeMillis() / 1000
        val emitido = tokenExpiryEpochSec(master, "s")
        val validade = tokenExpiryEpochSec(master, "e")
        val expira = if (emitido != null && validade != null) {
            emitido + validade - CACHE_MARGIN_SEC
        } else {
            agora + FALLBACK_TTL_SEC
        }
        cache.put(filmeFlixUrl, master, expira)
        return master
    }

    private suspend fun resolveSemCache(parsed: Parsed): String {
        val embedUrl = comRetry {
            val raw = try {
                http.postForm(
                    "https://filmeflix.courses/wp-admin/admin-ajax.php",
                    form = mapOf(
                        "action" to "doo_player_ajax",
                        "post" to parsed.postId,
                        "nume" to parsed.nume.toString(),
                        "type" to parsed.type,
                    ),
                    userAgent = RESOLVER_UA,
                    timeoutMs = RESOLVER_HTTP_TIMEOUT_MS,
                    headers = mapOf(
                        "Referer" to "https://filmeflix.courses/",
                        "X-Requested-With" to "XMLHttpRequest",
                    ),
                )
            } catch (e: HttpClient.HttpStatusException) {
                // 403 do ajax é o bloqueio intermitente conhecido: não repetir.
                if (e.code == 403) throw SemRetry(e)
                throw e
            }
            val embed = runCatching { JSONObject(raw) }.getOrNull()?.optString("embed_url").orEmpty()
            embed.ifBlank { throw IOException("filmeflix ajax sem embed_url") }
        }
        return comRetry {
            val html = http.getText(
                embedUrl,
                userAgent = RESOLVER_UA,
                timeoutMs = RESOLVER_HTTP_TIMEOUT_MS,
                headers = mapOf("Referer" to "https://filmeflix.courses/"),
            )
            firstMediaUrl(html)?.takeIf { it.contains(".m3u8") }
                ?: throw IOException("filmeflix embed sem HLS")
        }
    }

    /** 1 repetição do passo que falhou (host lento/instável), salvo [SemRetry]. */
    private suspend fun <T> comRetry(passo: suspend () -> T): T {
        try {
            return passo()
        } catch (e: CancellationException) {
            throw e
        } catch (e: SemRetry) {
            throw e.cause ?: e
        } catch (e: Exception) {
            return passo()
        }
    }

    private class SemRetry(cause: Exception) : Exception(cause)

    data class Parsed(val type: String, val postId: String, val nume: Int)

    companion object {
        private const val CACHE_MARGIN_SEC = 30 * 60L
        private const val FALLBACK_TTL_SEC = 60 * 60L
        private val URL = Regex("""(?i)^filmeflix://(movie|tv)/(\d+)(?:\?(.*))?$""")

        /** filmeflix://movie/5775?nume=3 → (movie, 5775, 3); nume ausente = 1. */
        fun parse(url: String): Parsed? {
            val m = URL.matchEntire(url.trim()) ?: return null
            val nume = m.groupValues[3].split('&')
                .firstNotNullOfOrNull { par ->
                    val eq = par.indexOf('=')
                    if (eq > 0 && par.substring(0, eq).equals("nume", ignoreCase = true)) {
                        par.substring(eq + 1).toIntOrNull()
                    } else {
                        null
                    }
                } ?: 1
            return Parsed(m.groupValues[1].lowercase(), m.groupValues[2], nume)
        }
    }
}
