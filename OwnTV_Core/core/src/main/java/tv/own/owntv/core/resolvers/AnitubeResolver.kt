package tv.own.owntv.core.resolvers

import android.util.Log
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import org.json.JSONArray
import tv.own.owntv.core.network.HttpClient
import java.io.IOException
import java.net.URLEncoder

/**
 * Resolvedor anitube:// (Canopus) — roda NO APARELHO, na hora do play.
 * Desenho clássico dublado de nicho; fonte lenta (gateway 15–27 s medido),
 * teto total de 90 s no StreamUrlResolver.
 *
 * A lista guarda só o slug do post-índice (fonte-serie 1 linha); o app monta
 * `anitube://<slug>:<temporada>:<episódio>?audio=dub`. No play:
 *  1. WP REST busca o índice pelo slug e mapeia temporada/episódio pelo
 *     TÍTULO do link do episódio no conteúdo (ordem do índice ≠ número).
 *     Índice sem links (ex.: Drama Total) cai pra busca WP pelo slug-base +
 *     temporada/episódio, casando o slug do episódio.
 *  2. Gateway: x2episodio/?id=<página do episódio> → allappinc.com.
 *  3. Gerações, nesta ordem: Blogger (MP4 googlevideo, UA de navegador
 *     obrigatório) → Anivideo (embed/bgsrc, extrai stream da página) →
 *     MP4 direto em host IP. player.php fora (404 provado). Nunca segue
 *     link externo/adulto do gateway — só hosts de player conhecidos.
 *
 * URL resolvida assinada: só memória (cache de sessão do StreamUrlResolver),
 * nunca lista/log. Log só contagem/motivo, sem endereço.
 */
class AnitubeResolver(private val http: HttpClient) {

    fun isAnitube(url: String): Boolean =
        url.startsWith("anitube://", ignoreCase = true)

    suspend fun resolve(anitubeUrl: String): String {
        val parsed = parse(anitubeUrl)
            ?: throw IOException("anitube:// inválido")
        // Recorte desenho com filtro: slug adulto nunca resolve, nem reserva.
        if (ADULTO.containsMatchIn(parsed.slug)) throw IOException("anitube fora do recorte")
        var ultimoErro: Exception? = null
        repeat(1) { tentativa ->
        try {
            val epId = episodioId(parsed)
                ?: throw IOException("anitube sem episódio ${parsed.temporada}x${parsed.episodio}")
            val gateway = http.getText(
                "$BASE/x2episodio/?id=$BASE/$epId",
                userAgent = RESOLVER_UA,
                headers = mapOf("Referer" to "$BASE/$epId"),
                timeoutMs = GATEWAY_TIMEOUT_MS,
            )
            val stream = streamDoGateway(gateway)
                ?: throw IOException("anitube sem player no gateway")
            val headers = "User-Agent: $RESOLVER_UA\nReferer: $BASE/"
            ResolverHeaders.put(anitubeUrl, headers)
            ResolverHeaders.put(stream, headers)
            Log.d("NightResolver", "headers=" + headers.lineSequence().count())
            return stream
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            ultimoErro = e
            Log.w("NightResolver", "falhou tentativa ${tentativa + 1}: " + e.message)
            if (tentativa == 0) delay(2_000)
        }
        }
        throw resolverFailure(
            "anitube://${parsed.slug}:${parsed.temporada}:${parsed.episodio}",
            ultimoErro ?: IOException("anitube sem player"),
        )
    }

    /** Slug do índice + temporada/episódio → id do post do episódio. */
    private suspend fun episodioId(parsed: Parsed): String? {
        val indice = posts("slug=${enc(parsed.slug)}")
        val conteudo = indice?.optJSONObject(0)
            ?.optJSONObject("content")?.optString("rendered").orEmpty()
        episodioNoConteudo(conteudo, parsed)?.let { return it }
        // Índice que só lista temporadas: segue o link da temporada pedida.
        temporadaNoConteudo(conteudo, parsed.temporada)?.let { tempId ->
            val temp = posts("include=$tempId")
            val tempConteudo = temp?.optJSONObject(0)
                ?.optJSONObject("content")?.optString("rendered").orEmpty()
            episodioNoConteudo(tempConteudo, parsed)?.let { return it }
        }
        return episodioPorBusca(parsed)
    }

    private suspend fun posts(query: String): JSONArray? {
        val raw = http.getText(
            "$BASE/wp-json/wp/v2/posts?$query&_fields=id,slug,content",
            userAgent = RESOLVER_UA,
            timeoutMs = HTTP_TIMEOUT_MS,
        )
        return runCatching { JSONArray(raw) }.getOrNull()
    }

    /** Link cujo texto declara a temporada/episódio pedidos. */
    private fun episodioNoConteudo(conteudo: String, parsed: Parsed): String? {
        if (conteudo.isBlank()) return null
        for (m in LINK.findAll(conteudo)) {
            val texto = textoLimpo(m.groupValues[2])
            val ep = EPISODIO.find(texto)?.groupValues?.get(1)?.toIntOrNull() ?: continue
            val temp = TEMPORADA.find(texto)?.groupValues?.get(1)?.toIntOrNull() ?: 1
            if (temp == parsed.temporada && ep == parsed.episodio) return m.groupValues[1]
        }
        return null
    }

    /** Link-índice da temporada pedida ("Nª Temporada – Todos os Episódios"). */
    private fun temporadaNoConteudo(conteudo: String, temporada: Int): String? {
        if (conteudo.isBlank()) return null
        for (m in LINK.findAll(conteudo)) {
            val texto = textoLimpo(m.groupValues[2])
            if (!texto.contains("Todos os Episódios", ignoreCase = true)) continue
            if (EPISODIO.containsMatchIn(texto)) continue
            val temp = TEMPORADA.find(texto)?.groupValues?.get(1)?.toIntOrNull() ?: continue
            if (temp == temporada) return m.groupValues[1]
        }
        return null
    }

    /**
     * Índice sem links de episódio: busca WP pelo slug-base e casa o slug do
     * episódio (`<base>-<temp>a-temporada-episodio-<ep>-…` ou, sem temporada
     * no slug, `<base>-episodio-<ep>-…` com temporada 1).
     */
    private suspend fun episodioPorBusca(parsed: Parsed): String? {
        val base = parsed.slug
            .removeSuffix("-todos-os-episodios")
            .removeSuffix("-todas-as-temporadas")
            .removeSuffix("-episodios")
        val consulta = base.replace('-', ' ') +
            " ${parsed.temporada} Temporada Episodio ${parsed.episodio}"
        val achados = posts("search=${enc(consulta)}&per_page=20") ?: return null
        val comTemp = "$base-${parsed.temporada}a-temporada-episodio-${parsed.episodio}-"
        val semTemp = "$base-episodio-${parsed.episodio}-"
        for (i in 0 until achados.length()) {
            val post = achados.optJSONObject(i) ?: continue
            val slug = post.optString("slug")
            if (slug.startsWith(comTemp) ||
                (parsed.temporada == 1 && slug.startsWith(semTemp))
            ) {
                return post.optInt("id").takeIf { it > 0 }?.toString()
            }
        }
        return null
    }

    /** Gerações do gateway na ordem provada: Blogger → Anivideo → MP4 direto. */
    private suspend fun streamDoGateway(gateway: String): String? {
        val iframes = IFRAME_SRC.findAll(gateway)
            .map { desescapar(it.groupValues[1]) }
            .toList()
        // A — Blogger: embed → MP4 googlevideo (UA de navegador no stream).
        iframes.firstOrNull { it.contains("blogger.com/video.g") }?.let { embed ->
            // Embed corta o corpo/429 com frequência (medido): até 5 tentativas.
            repeat(5) { tentativa ->
                val achado = runCatching {
                    val pagina = http.getText(
                        embed,
                        userAgent = RESOLVER_UA,
                        headers = mapOf("Referer" to "$BASE/"),
                        timeoutMs = HTTP_TIMEOUT_MS,
                    )
                    GOOGLEVIDEO.find(desescapar(pagina))?.value
                }.getOrNull()
                if (achado != null) return achado
                if (tentativa < 4) delay(2_000L * (tentativa + 1))
            }
        }
        // B — Anivideo: iframe direto ou relativo bgsrc (302 pro embed).
        val anivideo = iframes.firstOrNull { it.contains("anivideo.net") }
            ?: iframes.firstOrNull { it.contains("bgsrc=") }
                ?.let { if (it.startsWith("http")) it else "$GATEWAY$it" }
        if (anivideo != null) {
            runCatching {
                val pagina = http.getText(
                    anivideo,
                    userAgent = RESOLVER_UA,
                    headers = mapOf("Referer" to "$GATEWAY/"),
                    timeoutMs = HTTP_TIMEOUT_MS,
                )
                firstMediaUrl(desescapar(pagina))
            }.getOrNull()?.let { return it }
        }
        // C — MP4 direto (host IP ou não), fora player.php e link externo.
        return MP4_DIRETO.findAll(gateway)
            .map { desescapar(it.value) }
            .firstOrNull { !it.contains("player.php") }
    }

    data class Parsed(val slug: String, val temporada: Int, val episodio: Int)

    companion object {
        private const val BASE = "https://www.anitube.biz"
        private const val GATEWAY = "https://allappinc.com"

        /** Site lento medido: índice/busca ~7 s, gateway 15–27 s. */
        private const val HTTP_TIMEOUT_MS = 25_000L
        private const val GATEWAY_TIMEOUT_MS = 40_000L

        private val CODIGO = Regex(
            """(?i)^anitube://([a-z0-9][a-z0-9-]*):(\d+):(\d+)/?(?:\?.*)?$""",
        )
        private val LINK = Regex(
            """href="https://www\.anitube\.biz/(\d+)"[^>]*>(.*?)</a>""",
            RegexOption.DOT_MATCHES_ALL,
        )
        private val IFRAME_SRC = Regex("""<iframe[^>]+src="([^"]+)"""")
        private val TEMPORADA = Regex("""(\d+)\s*[ªa]\s*Temporada""", RegexOption.IGNORE_CASE)
        private val EPISODIO = Regex("""Epis[óo]dio\s*0*(\d+)""", RegexOption.IGNORE_CASE)
        private val GOOGLEVIDEO = Regex(
            """https://[a-z0-9.-]*googlevideo\.com/videoplayback\?[^\s"'<>\\\[\]]+""",
        )
        private val MP4_DIRETO = Regex(
            """https?://[^\s"'<>]+\.mp4(?:\?[^\s"'<>]*)?""",
            RegexOption.IGNORE_CASE,
        )
        private val ADULTO = Regex("""hentai|ecchi""", RegexOption.IGNORE_CASE)

        fun parse(url: String): Parsed? {
            val m = CODIGO.matchEntire(url.trim()) ?: return null
            val temporada = m.groupValues[2].toIntOrNull() ?: return null
            val episodio = m.groupValues[3].toIntOrNull() ?: return null
            if (temporada <= 0 || episodio <= 0) return null
            return Parsed(m.groupValues[1].lowercase(), temporada, episodio)
        }

        private fun enc(valor: String): String = URLEncoder.encode(valor, "UTF-8")

        private fun textoLimpo(html: String): String =
            html.replace(Regex("<[^>]+>"), " ")
                .replace("&#8211;", "–").replace("&#8220;", "\"")
                .replace("&#8221;", "\"").replace("&amp;", "&")
                .replace(Regex("\\s+"), " ").trim()

        private fun desescapar(texto: String): String =
            texto.replace("\\/", "/").replace("&amp;", "&")
                .replace("\\u0026", "&").replace("\\u003d", "=")
                .replace("&quot;", "\"").replace("&#34;", "\"")
                .replace("\\u0022", "\"")
    }
}
