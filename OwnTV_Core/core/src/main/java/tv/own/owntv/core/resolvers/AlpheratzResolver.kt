package tv.own.owntv.core.resolvers

import android.util.Log
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Request
import org.json.JSONObject
import java.io.IOException

/**
 * Resolvedor alpheratz:// (Alpheratz) — roda NO APARELHO, na hora do play.
 *
 * Extrator nativo, separado da Enif (outra plataforma, outra manutenção):
 * a receita declarativa reprovou no aparelho do dono em 2026-12-31 e
 * 2027-01-02 (v1 entregava o manifesto mestre ao player: 403 nos dois
 * motores; v2 buscava o mestre por dentro com HttpURLConnection e
 * também não tocou). O mestre é barrado por fingerprint do cliente
 * (403 E005), não por cabeçalho isolado: medições públicas de 2026
 * mostram UA de navegador sobre HTTP/1.1 passando onde HTTP/2 e
 * cliente sem UA de navegador caem, recusa aleatória de ~1 em 20
 * mesmo quando passa, e cookies/Referer mudando a taxa. As variantes
 * e os segmentos são abertos a qualquer cliente e o token da variante
 * não amarra IP.
 *
 * Então aqui: cliente derivado forçando HTTP/1.1, metadado FRESCO a
 * cada tentativa (o token do mestre amarra quem pediu), combos de
 * cabeçalho alternando entre tentativas, e entrega ao player só a
 * VARIANTE escolhida (até 720p, áudio embutido quando houver; áudio
 * em rendition separada vai por [ResolverAudio], igual à Enif).
 * Quebra da porteira = APK novo, custo aceito pelo dono em 2027-01-02
 * ("bora extrator nativo"). Receita baixada nunca assume este esquema
 * (StreamUrlResolver marca nativo, como a Enif).
 *
 * A lista guarda só o id: `alpheratz://dailymotion/<id>` (o rascunho
 * `fantomas://dailymotion/<id>` também resolve aqui). `?dur=<segundos>`
 * opcional declara a duração esperada: divergência grande barra,
 * mesma régua da Enif. URL resolvida só em memória, nunca lista/log;
 * log só tentativa/status/altura/duração, sem endereço nem id.
 */
class AlpheratzResolver(clientCompartilhado: OkHttpClient) {
    // HTTP/1.1 forçado: é a combinação que as medições viram passar na
    // porteira do mestre; o compartilhado negocia HTTP/2 e cai.
    private val clientHttp11: OkHttpClient = clientCompartilhado.newBuilder()
        .protocols(listOf(Protocol.HTTP_1_1))
        .build()

    fun isAlpheratz(url: String): Boolean = parse(url) != null

    suspend fun resolve(alpheratzUrl: String): String {
        val parsed = parse(alpheratzUrl) ?: throw IOException("alpheratz:// inválido")
        return try {
            withContext(Dispatchers.IO) { extrair(parsed, alpheratzUrl) }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.w("NightResolver", "alpheratz falhou: ${e.message}")
            throw resolverFailure("alpheratz://", e)
        }
    }

    private fun extrair(parsed: Parsed, storedUrl: String): String {
        var ultimoErro: Exception? = null
        for (tentativa in 1..MAX_TENTATIVAS) {
            try {
                val meta = buscarMetadado(parsed.id)
                if (meta.duracao > 0 && parsed.durEsperada != null &&
                    EnifResolver.duracaoDivergente(meta.duracao, parsed.durEsperada)
                ) {
                    throw IOException(
                        "alpheratz duração divergente: ${meta.duracao}s, " +
                            "esperado ~${parsed.durEsperada}s",
                    )
                }
                val mestre = buscarMestre(meta.mestreUrl, tentativa)
                val escolha = escolherVariante(mestre, meta.mestreUrl)
                    ?: throw IOException("alpheratz sem variante no mestre")
                if (escolha.audioUrl != null) {
                    ResolverAudio.put(storedUrl, escolha.audioUrl)
                    ResolverAudio.put(escolha.url, escolha.audioUrl)
                } else {
                    ResolverAudio.clear(storedUrl)
                    ResolverAudio.clear(escolha.url)
                }
                val headers = "User-Agent: $RESOLVER_UA"
                ResolverHeaders.put(storedUrl, headers)
                ResolverHeaders.put(escolha.url, headers)
                Log.d(
                    "NightResolver",
                    "alpheratz ${escolha.altura}p tentativa=$tentativa dur=${meta.duracao}s",
                )
                return escolha.url
            } catch (e: FalhaFinal) {
                throw e
            } catch (e: Exception) {
                ultimoErro = e
                Log.d("NightResolver", "alpheratz tentativa=$tentativa: ${e.message}")
                if (tentativa < MAX_TENTATIVAS) {
                    Thread.sleep(ESPERA_BASE_MS * tentativa)
                }
            }
        }
        throw ultimoErro ?: IOException("alpheratz sem tentativa")
    }

    /** Erro do metadado (privado/removido): repetir não muda, falha já. */
    private class FalhaFinal(mensagem: String) : IOException(mensagem)

    private data class Metadado(val mestreUrl: String, val duracao: Long)

    private fun buscarMetadado(id: String): Metadado {
        val pedido = Request.Builder()
            .url("https://www.dailymotion.com/player/metadata/video/$id")
            .header("User-Agent", RESOLVER_UA)
            .header("Accept", "application/json")
            .header("Referer", "https://www.dailymotion.com/")
            .build()
        clientHttp11.newCall(pedido).execute().use { resposta ->
            if (!resposta.isSuccessful) throw IOException("metadado HTTP ${resposta.code}")
            val json = JSONObject(resposta.body.string())
            json.optJSONObject("error")?.let { erro ->
                throw FalhaFinal(
                    "alpheratz indisponível: ${erro.optString("title").ifBlank { "erro" }}",
                )
            }
            val mestre = json.optJSONObject("qualities")
                ?.optJSONArray("auto")?.optJSONObject(0)?.optString("url").orEmpty()
            if (!mestre.startsWith("https://")) {
                throw FalhaFinal("alpheratz sem manifesto no metadado")
            }
            return Metadado(mestre, json.optLong("duration", 0))
        }
    }

    /**
     * O mestre atrás da porteira: sem cookie nunca (piora a taxa nas
     * medições), UA de navegador sempre, Referer alternando — a taxa
     * muda com o combo e nenhuma combinação é garantida sozinha.
     */
    private fun buscarMestre(mestreUrl: String, tentativa: Int): String {
        val builder = Request.Builder().url(mestreUrl)
            .header("User-Agent", RESOLVER_UA)
            .header("Accept", "*/*")
        if (tentativa % 2 == 1) {
            builder.header("Referer", "https://www.dailymotion.com/")
        }
        clientHttp11.newCall(builder.build()).execute().use { resposta ->
            if (!resposta.isSuccessful) throw IOException("mestre HTTP ${resposta.code}")
            val texto = resposta.body.string()
            if (!texto.contains("#EXTM3U")) throw IOException("mestre sem #EXTM3U")
            return texto
        }
    }

    internal data class Escolha(val url: String, val altura: Int, val audioUrl: String?)

    internal data class Parsed(val id: String, val durEsperada: Long?)

    companion object {
        /** Teto de qualidade: desenho clássico SD; 720p quando existe. */
        const val MAX_HEIGHT = 720

        /** Metadado fresco por tentativa; recusa aleatória pede repetição. */
        const val MAX_TENTATIVAS = 8

        private const val ESPERA_BASE_MS = 400L

        private val PADRAO = Regex(
            """(?i)^(?:alpheratz://(?:dailymotion/)?|fantomas://dailymotion/)""" +
                """([a-z0-9]{4,20})/?(?:\?(.*))?$""",
        )

        internal fun parse(url: String): Parsed? {
            val m = PADRAO.matchEntire(url.trim()) ?: return null
            val dur = m.groupValues.getOrNull(2).orEmpty()
                .split('&')
                .firstNotNullOfOrNull { par ->
                    val (chave, valor) = par.split('=', limit = 2)
                        .let { it[0] to it.getOrNull(1) }
                    valor?.toLongOrNull()?.takeIf {
                        chave.equals("dur", ignoreCase = true) && it > 0
                    }
                }
            return Parsed(m.groupValues[1].lowercase(), dur)
        }

        /**
         * Variante do mestre: maior altura até [MAX_HEIGHT] (sem nenhuma
         * até lá, a menor acima — tocar importa mais que o teto), áudio
         * embutido antes de rendition separada na mesma altura.
         */
        internal fun escolherVariante(mestre: String, mestreUrl: String): Escolha? {
            val audios = HashMap<String, String>()
            data class Variante(
                val url: String,
                val altura: Int,
                val banda: Long,
                val grupoAudio: String?,
            )
            val variantes = ArrayList<Variante>()
            var pendente: Triple<Int, Long, String?>? = null
            for (linhaBruta in mestre.lineSequence()) {
                val linha = linhaBruta.trim()
                when {
                    linha.startsWith("#EXT-X-MEDIA:") -> {
                        val attrs = atributos(linha.substringAfter(':'))
                        if (attrs["TYPE"] == "AUDIO") {
                            val grupo = attrs["GROUP-ID"]
                            val uri = attrs["URI"]
                            if (!grupo.isNullOrBlank() && !uri.isNullOrBlank()) {
                                audios[grupo] = absolutizar(uri, mestreUrl)
                            }
                        }
                    }
                    linha.startsWith("#EXT-X-STREAM-INF:") -> {
                        val attrs = atributos(linha.substringAfter(':'))
                        val altura = attrs["RESOLUTION"]
                            ?.substringAfter('x', "")?.toIntOrNull() ?: 0
                        val banda = attrs["BANDWIDTH"]?.toLongOrNull() ?: 0
                        pendente = Triple(altura, banda, attrs["AUDIO"])
                    }
                    linha.isNotEmpty() && !linha.startsWith("#") -> {
                        pendente?.let { (altura, banda, grupo) ->
                            variantes += Variante(
                                absolutizar(linha, mestreUrl), altura, banda, grupo,
                            )
                        }
                        pendente = null
                    }
                }
            }
            if (variantes.isEmpty()) return null
            val ateTeto = variantes.filter { it.altura in 1..MAX_HEIGHT }
            val escolhida = if (ateTeto.isNotEmpty()) {
                ateTeto.maxWithOrNull(
                    compareBy(
                        { it.altura },
                        { if (it.grupoAudio == null) 1 else 0 },
                        { it.banda },
                    ),
                )
            } else {
                variantes.minWithOrNull(
                    compareBy({ if (it.altura > 0) it.altura else Int.MAX_VALUE }, { it.banda }),
                )
            } ?: return null
            return Escolha(
                escolhida.url,
                escolhida.altura,
                escolhida.grupoAudio?.let { audios[it] },
            )
        }

        /** Atributos HLS `CHAVE=valor,CHAVE="valor com, vírgula"` sem regex. */
        private fun atributos(texto: String): Map<String, String> {
            val mapa = HashMap<String, String>()
            var i = 0
            while (i < texto.length) {
                val igual = texto.indexOf('=', i)
                if (igual < 0) break
                val chave = texto.substring(i, igual).trim().uppercase()
                var fim: Int
                val valor: String
                if (igual + 1 < texto.length && texto[igual + 1] == '"') {
                    val fecha = texto.indexOf('"', igual + 2)
                    if (fecha < 0) break
                    valor = texto.substring(igual + 2, fecha)
                    fim = fecha + 1
                } else {
                    val virgula = texto.indexOf(',', igual + 1)
                    fim = if (virgula < 0) texto.length else virgula
                    valor = texto.substring(igual + 1, fim).trim()
                }
                if (chave.isNotEmpty()) mapa[chave] = valor
                i = fim + 1
            }
            return mapa
        }

        private fun absolutizar(url: String, base: String): String = when {
            url.startsWith("http://") || url.startsWith("https://") -> url
            url.startsWith("//") -> "https:$url"
            url.startsWith("/") -> {
                val esquema = base.substringBefore("://", "https")
                val host = base.substringAfter("://", "").substringBefore('/')
                "$esquema://$host$url"
            }
            else -> base.substringBeforeLast('/', base) + "/" + url
        }
    }
}
