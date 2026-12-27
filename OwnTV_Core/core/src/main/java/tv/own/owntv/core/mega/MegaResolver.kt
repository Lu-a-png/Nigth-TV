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
 *
 * gold:// é o mesmo banco em outro domínio (pobreflixtv.gold, provado
 * 2026-12-19: mesmo espaço de ids, playerData byte a byte equivalente).
 * O esquema escolhe o domínio primário e o outro vira reserva automática:
 * mega:// tenta megafilmeshd.city → pobreflixtv.gold, gold:// o inverso,
 * sem duplicar fonte na lista. A base do embed vem do players[] do JSON
 * (não hardcodada), pra sobreviver a troca de domínio dos hosts.
 */
class MegaResolver(private val http: HttpClient) {

    private data class CacheEntry(val url: String, val expiraEpochSec: Long, val referer: String)

    private val cache = HashMap<String, CacheEntry>()

    /** Extrator de um host de embed: (base do embed, código, domínio que respondeu) → URL direta. */
    private fun interface Extrator {
        suspend fun extrair(base: String, codigo: String, dominio: String): String
    }

    /** Ordem de tentativa. Só MixDrop tem extrator (provado); os demais
     *  entram aqui quando forem testados de verdade. A base padrão só entra
     *  se o players[] do JSON não trouxer o host. */
    private data class Host(val nome: String, val basePadrao: String, val extrator: Extrator?)

    private val hosts: List<Host> = listOf(
        Host("mixdrop", "https://mxdrop.st/e/") { base, codigo, dominio ->
            extrairMixDrop(base, codigo, dominio)
        },
        Host("byse", "https://bysebuho.com/e/", null),
        Host("doodstream", "https://my3cloud.com/e/", null),
        Host("streamtape", "https://streamtape.com/e/", null),
    )

    /** Esquema (mega|gold) + id + áudio de uma URL videobox. */
    data class Parsed(val esquema: String, val id: String, val audio: String)

    fun isMega(url: String): Boolean =
        url.startsWith("mega://", ignoreCase = true) ||
            url.startsWith("gold://", ignoreCase = true)

    /** mega://|gold://<id>?audio=dub|leg → mp4 direto com token fresco. */
    suspend fun resolve(megaUrl: String): String {
        val parsed = parseEsquema(megaUrl)
            ?: throw IOException("mega:// inválido: $megaUrl")
        // mega:// and gold:// are the same bank/id (see class doc): one cache entry for both,
        // so failing over from a mega:// source to its gold:// twin (or a reconnect) reuses
        // the URL already minted instead of resolving the same title again.
        val chave = "${parsed.id}:${parsed.audio}"
        val agora = System.currentTimeMillis() / 1000
        synchronized(cache) {
            cache[chave]?.let {
                if (it.expiraEpochSec - agora > 600) {
                    tv.own.owntv.core.resolvers.ResolverHeaders.put(megaUrl, it.referer)
                    tv.own.owntv.core.resolvers.ResolverHeaders.put(it.url, it.referer)
                    return it.url
                }
            }
        }
        val (destino, referer) = resolverSemCache(parsed)
        tv.own.owntv.core.resolvers.ResolverHeaders.put(megaUrl, referer)
        tv.own.owntv.core.resolvers.ResolverHeaders.put(destino, referer)
        val expira = EXPIRACAO.find(destino)?.groupValues?.get(1)?.toLongOrNull() ?: (agora + 1800)
        synchronized(cache) { cache[chave] = CacheEntry(destino, expira, referer) }
        return destino
    }

    /** Último domínio que respondeu nesta sessão: um domínio em challenge do
     *  Cloudflare (city, 2026-12-19) não deve custar uma tentativa morta por filme. */
    @Volatile private var ultimoDominioBom: String? = null

    /** Primário pelo esquema, reserva no outro domínio (mesmo id, banco provado igual);
     *  o último domínio que respondeu vai primeiro. */
    private suspend fun resolverSemCache(parsed: Parsed): Pair<String, String> {
        val porEsquema = if (parsed.esquema == "gold") {
            listOf(BASE_GOLD, BASE) + RESERVAS
        } else {
            listOf(BASE, BASE_GOLD) + RESERVAS
        }
        val dominios = ultimoDominioBom?.let { bom -> listOf(bom) + porEsquema.filter { it != bom } }
            ?: porEsquema
        var ultimoErro: Exception? = null
        for (dominio in dominios) {
            try {
                val destino = resolverNoDominio(dominio, parsed.id, parsed.audio)
                ultimoDominioBom = dominio
                return destino
            } catch (e: kotlinx.coroutines.CancellationException) {
                throw e
            } catch (e: Exception) {
                ultimoErro = e
            }
        }
        throw IOException(
            "${parsed.esquema}://${parsed.id} (${parsed.audio}) não resolveu em nenhum domínio/host",
            ultimoErro,
        )
    }

    private suspend fun resolverNoDominio(dominio: String, id: String, audio: String): Pair<String, String> {
        val ep = "$dominio/index.php?app=videobox&module=video&controller=view&do=playerData&id=$id"
        val json = JSONObject(
            http.getText(
                ep,
                userAgent = UA,
                timeoutMs = HTTP_TIMEOUT_MS,
                headers = mapOf(
                    "Referer" to "$dominio/",
                    "X-Requested-With" to "XMLHttpRequest",
                    "Accept" to "application/json",
                ),
            ),
        )
        val campo = if (audio == "leg") "servers_leg" else "servers_dub"
        val codigos = parseCodigos(json.optString(campo))
        val bases = basesDosPlayers(json)
        var ultimoErro: Exception? = null
        for (host in hosts) {
            val codigo = codigos[host.nome]?.takeIf { it.isNotBlank() && it != "hide" } ?: continue
            val extrator = host.extrator ?: continue // host conhecido, extrator ainda não provado
            try {
                val base = bases[host.nome] ?: host.basePadrao
                val destino = extrator.extrair(base, codigo, dominio)
                val origem = runCatching { java.net.URI(base) }.getOrNull()
                    ?.let { "${it.scheme}://${it.host}/" } ?: base
                return destino to "Referer: $origem"
            } catch (e: kotlinx.coroutines.CancellationException) {
                throw e
            } catch (e: Exception) {
                ultimoErro = e
            }
        }
        throw IOException("videobox $dominio id $id ($audio) sem host resolvível", ultimoErro)
    }

    private suspend fun extrairMixDrop(base: String, codigo: String, dominio: String): String {
        val html = http.getText(
            "$base$codigo",
            userAgent = UA,
            timeoutMs = HTTP_TIMEOUT_MS,
            headers = mapOf("Referer" to "$dominio/"),
        )
        val js = desempacotar(html)
        val m = WURL.find(js) ?: throw IOException("MDCore.wurl não encontrado no embed MixDrop")
        val url = m.groupValues[1].trim()
        return if (url.startsWith("//")) "https:$url" else url
    }

    companion object {
        /** Whole-call ceiling per hop (playerData / MixDrop embed); see HttpClient.get. */
        private const val HTTP_TIMEOUT_MS = 10_000L
        private const val BASE = "https://www.megafilmeshd.city"
        private const val BASE_GOLD = "https://www.pobreflixtv.gold"

        /** Domínios reserva do mesmo banco (garfos confirmados 2026-12-22). */
        private val RESERVAS = listOf(
            "https://www.seriesflixtv.garden",
            "https://www.redecanaishd.city",
            "https://www.overflix.codes",
            "https://www.netcinetv.garden",
            "https://www.megacinetv.garden",
            "https://megafilmeshd.golf",
            "https://megafilmeshd.diy",
            "https://pobreflixtv.codes",
            "https://pobreflixtv.social",
            "https://pobreflixtv.singles",
            "https://overflix.ltd",
            "https://overflix.cafe",
            "https://overflix.living",
            "https://netcine.boats",
            "https://www.pobreflixtv.support",
            "https://www.vizer.futbol",
            "https://www.seriesflixtv.my",
            "https://www.overflix.futbol",
            "https://www.netcinetv.pro",
            "https://www.megacinetv.online",
            "https://pobreflixtv.sale",
            "https://pobreflixtv.town",
            "https://pobreflixtv.wiki",
            "https://vizer.wiki",
            "https://vizer.host",
            "https://vizer.digital",
            "https://megafilmeshd.host",
            "https://redecanaishd.wiki",
        )
        private const val UA = "Mozilla/5.0 (Linux; Android 13; SM-S918B) AppleWebKit/537.36 " +
            "(KHTML, like Gecko) Chrome/120.0 Mobile Safari/537.36"
        private val WURL = Regex("""MDCore\.wurl="([^"]+)"""")
        private val EXPIRACAO = Regex("""[?&]e=(\d+)""")
        private val MEGA = Regex("""(?i)^(mega|gold)://(\d+)(?:\?(.*))?$""")

        /** mega://|gold://87271?audio=leg → Parsed; áudio ausente = "dub". */
        fun parseEsquema(url: String): Parsed? {
            val m = MEGA.matchEntire(url.trim()) ?: return null
            val params = parseCodigos(m.groupValues[3])
            return Parsed(
                m.groupValues[1].lowercase(),
                m.groupValues[2],
                if (params["audio"] == "leg") "leg" else "dub",
            )
        }

        /** players[] do playerData: label → base do embed (mixdrop → https://mxdrop.st/e/). */
        fun basesDosPlayers(json: JSONObject): Map<String, String> {
            val players = json.optJSONArray("players") ?: return emptyMap()
            return buildMap {
                for (i in 0 until players.length()) {
                    val player = players.optJSONObject(i) ?: continue
                    val label = player.optString("label").lowercase()
                    val base = player.optString("url")
                    if (label.isNotBlank() && base.isNotBlank()) put(label, base)
                }
            }
        }

        /** mega://87271?audio=leg → ("87271", "leg"); áudio ausente = "dub". */
        fun parse(megaUrl: String): Pair<String, String>? =
            parseEsquema(megaUrl)?.let { it.id to it.audio }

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
