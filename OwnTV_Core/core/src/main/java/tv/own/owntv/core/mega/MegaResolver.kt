package tv.own.owntv.core.mega

import org.json.JSONObject
import tv.own.owntv.core.network.HttpClient
import java.io.IOException
import java.net.URLDecoder

/**
 * Resolvedor mega:// — roda NO APARELHO, na hora do play.
 *
 * A lista guarda só `mega://<video_id>?audio=dub|leg` (estável). Ao tocar,
 * cada aparelho pede o token com o próprio IP (decisão do dono do app:
 * nada de servidor/Worker no meio, e token possivelmente amarrado ao IP
 * de quem resolve continua válido).
 *
 * Mecanismo provado em 2026-12-19 contra megafilmeshd.city:
 *   1. GET index.php?app=videobox&module=video&controller=view&do=playerData&id=<id>
 *      (sem login) → JSON com códigos de embed por áudio
 *      (servers_dub/servers_leg: mixdrop/byse/doodstream/streamtape).
 *   2. Embed MixDrop (mxdrop.st/e/<código>) traz JS empacotado (packer)
 *      com MDCore.wurl = mp4 direto com token de ~6h.
 * Cache em memória por id+áudio até 10 min antes de expirar.
 *
 * Só MixDrop está provado. Os outros hosts ficam como estrutura pronta
 * ([hosts]) sem extrator inventado: código presente mas sem extrator é
 * ignorado, e se nenhum host resolver, o erro sobe para a tela.
 */
class MegaResolver(private val http: HttpClient) {

    private data class CacheEntry(val url: String, val expiraEpochSec: Long)

    private val cache = HashMap<String, CacheEntry>()

    /** Extrator de um host de embed: código → URL direta do vídeo. */
    private fun interface Extrator {
        suspend fun extrair(codigo: String): String
    }

    /** Ordem de tentativa. Só MixDrop tem extrator (provado); os demais
     *  entram aqui quando forem testados de verdade. */
    private val hosts: List<Pair<String, Extrator?>> = listOf(
        "mixdrop" to Extrator { codigo -> extrairMixDrop(codigo) },
        "byse" to null,
        "doodstream" to null,
        "streamtape" to null,
    )

    fun isMega(url: String): Boolean = url.startsWith("mega://", ignoreCase = true)

    /** mega://<id>?audio=dub|leg → mp4 direto com token fresco. */
    suspend fun resolve(megaUrl: String): String {
        val (id, audio) = parse(megaUrl) ?: throw IOException("mega:// inválido: $megaUrl")
        val chave = "$id:$audio"
        val agora = System.currentTimeMillis() / 1000
        synchronized(cache) {
            cache[chave]?.let { if (it.expiraEpochSec - agora > 600) return it.url }
        }
        val destino = resolverSemCache(id, audio)
        val expira = EXPIRACAO.find(destino)?.groupValues?.get(1)?.toLongOrNull() ?: (agora + 3600)
        synchronized(cache) { cache[chave] = CacheEntry(destino, expira) }
        return destino
    }

    private suspend fun resolverSemCache(id: String, audio: String): String {
        val ep = "$BASE/index.php?app=videobox&module=video&controller=view&do=playerData&id=$id"
        val json = JSONObject(
            http.getText(
                ep,
                userAgent = UA,
                headers = mapOf(
                    "Referer" to "$BASE/",
                    "X-Requested-With" to "XMLHttpRequest",
                    "Accept" to "application/json",
                ),
            ),
        )
        val campo = if (audio == "leg") "servers_leg" else "servers_dub"
        val codigos = parseCodigos(json.optString(campo))
        var ultimoErro: Exception? = null
        for ((host, extrator) in hosts) {
            val codigo = codigos[host]?.takeIf { it.isNotBlank() && it != "hide" } ?: continue
            if (extrator == null) continue // host conhecido, extrator ainda não provado
            try {
                return extrator.extrair(codigo)
            } catch (e: Exception) {
                ultimoErro = e
            }
        }
        throw IOException("mega://$id ($audio) não resolveu em nenhum host", ultimoErro)
    }

    private suspend fun extrairMixDrop(codigo: String): String {
        val html = http.getText(
            "https://mxdrop.st/e/$codigo",
            userAgent = UA,
            headers = mapOf("Referer" to "$BASE/"),
        )
        val js = desempacotar(html)
        val m = WURL.find(js) ?: throw IOException("MDCore.wurl não encontrado no embed MixDrop")
        val url = m.groupValues[1].trim()
        return if (url.startsWith("//")) "https:$url" else url
    }

    companion object {
        private const val BASE = "https://www.megafilmeshd.city"
        private const val UA = "Mozilla/5.0 (Linux; Android 13; SM-S918B) AppleWebKit/537.36 " +
            "(KHTML, like Gecko) Chrome/120.0 Mobile Safari/537.36"
        private val WURL = Regex("""MDCore\.wurl="([^"]+)"""")
        private val EXPIRACAO = Regex("""[?&]e=(\d+)""")
        private val MEGA = Regex("""(?i)^mega://(\d+)(?:\?(.*))?$""")

        /** mega://87271?audio=leg → ("87271", "leg"); áudio ausente = "dub". */
        fun parse(megaUrl: String): Pair<String, String>? {
            val m = MEGA.matchEntire(megaUrl.trim()) ?: return null
            val params = parseCodigos(m.groupValues[2])
            return m.groupValues[1] to if (params["audio"] == "leg") "leg" else "dub"
        }

        /** "mixdrop=abc&byse=def" (com &amp; escapado) → mapa. */
        fun parseCodigos(texto: String): Map<String, String> =
            texto.replace("&amp;", "&").split('&')
                .mapNotNull { par ->
                    val eq = par.indexOf('=')
                    if (eq <= 0) null
                    else par.substring(0, eq).trim() to
                        URLDecoder.decode(par.substring(eq + 1).trim(), "UTF-8")
                }
                .toMap()

        /**
         * Desempacota o JS estilo packer (eval(function(p,a,c,k,e,d){…}))
         * que o embed MixDrop serve. Kotlin puro, testável com fixture.
         */
        fun desempacotar(packed: String): String {
            val m = PACKER.find(packed) ?: return ""
            var p = m.groupValues[1]
            val a = m.groupValues[2].toInt()
            val c = m.groupValues[3].toInt()
            val keys = m.groupValues[4].split('|')
            fun base(n: Int, b: Int): String {
                val d = "0123456789abcdefghijklmnopqrstuvwxyz"
                return if (n < b) d[n].toString() else base(n / b, b) + d[n % b]
            }
            for (i in c - 1 downTo 0) {
                val key = keys.getOrNull(i)
                if (!key.isNullOrEmpty()) {
                    p = p.replace(Regex("\\b" + Regex.escape(base(i, a)) + "\\b"), key)
                }
            }
            return p
        }

        private val PACKER = Regex(
            """eval\(function\(p,a,c,k,e,d\).*?\}\('(.*?)',(\d+),(\d+),'(.*?)'\.split\('\|'\)""",
            RegexOption.DOT_MATCHES_ALL,
        )
    }
}
