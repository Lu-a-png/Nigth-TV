package tv.own.owntv.core.resolvers

import android.util.Log
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.MediaType.Companion.toMediaTypeOrNull
import okhttp3.OkHttpClient
import okhttp3.RequestBody.Companion.toRequestBody
import org.schabi.newpipe.extractor.NewPipe
import org.schabi.newpipe.extractor.downloader.Downloader
import org.schabi.newpipe.extractor.downloader.Request
import org.schabi.newpipe.extractor.downloader.Response
import org.schabi.newpipe.extractor.localization.ContentCountry
import org.schabi.newpipe.extractor.localization.Localization
import org.schabi.newpipe.extractor.stream.DeliveryMethod
import org.schabi.newpipe.extractor.stream.StreamInfo
import java.io.IOException

/**
 * Resolvedor enif:// (Enif) — roda NO APARELHO, na hora do play.
 *
 * Fonte separada da Alpheratz (outro extrator nativo): aqui ele é
 * (NewPipeExtractor, GPL-3.0; este app é AGPL-3.0), porque a plataforma
 * exige desafio JS/token por vídeo e nenhuma receita declarativa faz isso.
 * Quebra do extrator = APK novo, custo aceito pelo dono em 2026-12-31.
 *
 * A lista guarda só o id: `enif://<id>` (o rascunho antigo
 * `fantomas://youtube/<id>` também resolve aqui, para a coleta não
 * precisar reescrever linha já montada; `fantomas://dailymotion/...`
 * NÃO é daqui — é da receita). `?dur=<segundos>` opcional declara a
 * duração esperada do episódio: divergência grande barra (compilação
 * disfarçada de episódio já apareceu na amostra, 78 min no lugar de 22).
 *
 * Não há formato progressivo (vídeo+áudio juntos): só adaptativo
 * separado. Devolve a URL do vídeo e deixa a do áudio em
 * [ResolverAudio] para o player fundir (Media3 MergingMediaSource /
 * mpv audio-file). Qualidade típica 480p; teto de escolha 720p para
 * não pesar no projetor de 1 GB, preferindo MP4 (avc) + M4A (aac),
 * que os dois motores decodificam sem esforço.
 *
 * URL resolvida é assinada e amarra sessão/IP: só memória (cache de
 * sessão do StreamUrlResolver até expirar), nunca lista/log. Log só
 * duração/qualidade/motivo, sem endereço nem id.
 */
class EnifResolver(clientCompartilhado: OkHttpClient) {
    // Cliente derivado paciente: o compartilhado le 20 s e um salto do
    // extrator (desafio/token) pode passar disso numa rede lenta; o teto
    // da cadeia inteira continua 90 s no StreamUrlResolver.
    private val client: OkHttpClient = clientCompartilhado.newBuilder()
        .readTimeout(45, java.util.concurrent.TimeUnit.SECONDS)
        .build()

    fun isEnif(url: String): Boolean = parse(url) != null

    suspend fun resolve(enifUrl: String): String {
        val parsed = parse(enifUrl) ?: throw IOException("enif:// inválido")
        return try {
            withContext(Dispatchers.IO) { extrair(parsed, enifUrl) }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.w("NightResolver", "enif falhou: ${e.message}")
            throw resolverFailure("enif://", e)
        }
    }

    private fun extrair(parsed: Parsed, storedUrl: String): String {
        garantirInit()
        val info = StreamInfo.getInfo("https://www.youtube.com/watch?v=${parsed.id}")
        val duracao = info.duration
        if (duracao > 0 && parsed.durEsperada != null &&
            duracaoDivergente(duracao, parsed.durEsperada)
        ) {
            throw IOException(
                "enif duração divergente: ${duracao}s, esperado ~${parsed.durEsperada}s",
            )
        }
        // Progressivo com áudio, se um dia existir, dispensa fusão.
        val progressivo = info.videoStreams
            .filter { it.isUrl && it.deliveryMethod == DeliveryMethod.PROGRESSIVE_HTTP }
            .maxByOrNull { it.height }
        if (progressivo != null && progressivo.height in 1..MAX_HEIGHT) {
            ResolverAudio.clear(storedUrl)
            ResolverAudio.clear(progressivo.content)
            Log.d("NightResolver", "enif progressivo ${progressivo.height}p dur=${duracao}s")
            return progressivo.content
        }
        val video = info.videoOnlyStreams
            .filter { it.isUrl && it.deliveryMethod == DeliveryMethod.PROGRESSIVE_HTTP }
            .filter { it.height in 1..MAX_HEIGHT }
            .maxWithOrNull(
                compareBy(
                    { it.height },
                    // MP4/avc antes de WebM/vp9 no mesmo tamanho: decodifica
                    // em qualquer caixa; vp9 720p em TV fraca engasga.
                    { if (it.format?.name == "MPEG_4") 1 else 0 },
                    { it.bitrate },
                ),
            ) ?: throw IOException("enif sem vídeo até ${MAX_HEIGHT}p")
        val audio = info.audioStreams
            .filter { it.isUrl && it.deliveryMethod == DeliveryMethod.PROGRESSIVE_HTTP }
            .maxWithOrNull(
                compareBy(
                    { if (it.format?.name == "M4A") 1 else 0 },
                    { it.averageBitrate },
                ),
            ) ?: throw IOException("enif sem áudio")
        ResolverAudio.put(storedUrl, audio.content)
        ResolverAudio.put(video.content, audio.content)
        val headers = "User-Agent: $RESOLVER_UA"
        ResolverHeaders.put(storedUrl, headers)
        ResolverHeaders.put(video.content, headers)
        Log.d(
            "NightResolver",
            "enif ${video.height}p + áudio ${audio.averageBitrate}kbps dur=${duracao}s",
        )
        return video.content
    }

    private fun garantirInit() {
        if (iniciado) return
        synchronized(EnifResolver::class.java) {
            if (!iniciado) {
                NewPipe.init(
                    OkHttpDownloader(client),
                    Localization("pt", "BR"),
                    ContentCountry("BR"),
                )
                iniciado = true
            }
        }
    }

    /** Downloader do extrator sobre o OkHttp compartilhado (proxy/DNS do app valem). */
    private class OkHttpDownloader(private val client: OkHttpClient) : Downloader() {
        override fun execute(request: Request): Response {
            val builder = okhttp3.Request.Builder().url(request.url())
            request.headers()?.forEach { (nome, valores) ->
                valores.forEach { builder.addHeader(nome, it) }
            }
            if (builder.build().header("User-Agent").isNullOrBlank()) {
                builder.header("User-Agent", RESOLVER_UA)
            }
            val metodo = request.httpMethod().uppercase()
            val dados = request.dataToSend()
            if (metodo != "GET" && metodo != "HEAD") {
                val tipo = request.headers()?.entries
                    ?.firstOrNull { it.key.equals("Content-Type", ignoreCase = true) }
                    ?.value?.firstOrNull()?.toMediaTypeOrNull()
                builder.method(metodo, (dados ?: ByteArray(0)).toRequestBody(tipo))
            } else if (metodo == "HEAD") {
                builder.head()
            }
            client.newCall(builder.build()).execute().use { resposta ->
                val cabecalhos = resposta.headers.toMultimap()
                return Response(
                    resposta.code,
                    resposta.message,
                    cabecalhos,
                    resposta.body.string(),
                    resposta.request.url.toString(),
                )
            }
        }
    }

    internal data class Parsed(val id: String, val durEsperada: Long?)

    companion object {
        /** Teto de qualidade: desenho clássico é 480p típico; 720p quando existe. */
        const val MAX_HEIGHT = 720

        @Volatile
        private var iniciado = false

        private val PADRAO = Regex(
            """(?i)^(?:enif://|fantomas://youtube/)([A-Za-z0-9_-]{6,20})/?(?:\?(.*))?$""",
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
            return Parsed(m.groupValues[1], dur)
        }

        /**
         * Divergente = fora de ±25% e de ±2 min ao mesmo tempo (as duas
         * margens juntas: episódio curto com abertura cortada não barra,
         * compilação de 3x barra).
         */
        internal fun duracaoDivergente(duracao: Long, esperada: Long): Boolean {
            val diferenca = kotlin.math.abs(duracao - esperada)
            return diferenca > 120 && diferenca * 4 > esperada
        }
    }
}
