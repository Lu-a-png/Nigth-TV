package tv.own.owntv.core.resolvers.receita

import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.Semaphore
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Cancelamento de uma resolução em andamento (pré-resolver ao sair do
 * detalhe, candidato perdedor da corrida): marca o sinal e desconecta
 * os pedidos em voo registrados, em vez de deixar a thread bloqueada
 * até o timeout de socket. Filho herda o pai: cancelar o pai cancela
 * os filhos; cancelar um filho não toca o pai nem os irmãos.
 */
class CancelamentoReceita(private val pai: CancelamentoReceita? = null) {
    private val sinal = AtomicBoolean(false)
    private val conexoes: MutableSet<HttpURLConnection> =
        ConcurrentHashMap.newKeySet()
    private val filhos: MutableSet<CancelamentoReceita> =
        ConcurrentHashMap.newKeySet()

    val cancelado: Boolean
        get() = sinal.get() || (pai?.cancelado ?: false)

    fun filho(): CancelamentoReceita {
        val novo = CancelamentoReceita(this)
        filhos += novo
        if (cancelado) novo.cancelar()
        return novo
    }

    fun cancelar() {
        if (sinal.compareAndSet(false, true)) {
            for (conn in conexoes) runCatching { conn.disconnect() }
            for (filho in filhos) filho.cancelar()
        }
    }

    internal fun registrar(conn: HttpURLConnection) {
        conexoes += conn
        if (cancelado) runCatching { conn.disconnect() }
    }

    internal fun desregistrar(conn: HttpURLConnection) {
        conexoes -= conn
    }

    /** Falha honesta de cancelamento, nunca resultado pela metade. */
    fun conferir() {
        if (cancelado) throw IOException("resolução cancelada")
    }
}

/**
 * Teto global de pedidos de rede simultâneos da resolução/teste/
 * pré-resolver: no projetor de 1 GB, corrida de candidatos + Testar
 * fontes + pré-resolver não podem multiplicar threads, sockets e
 * corpos em memória sem limite. Quem espera não segura vaga; espera
 * respeita cancelamento e prazo.
 */
object LimitePedidosRede {
    const val MAX_SIMULTANEOS = 6
    private val vagas = Semaphore(MAX_SIMULTANEOS, true)

    fun <T> executar(
        cancelamento: CancelamentoReceita? = null,
        prazoMs: Long = Long.MAX_VALUE,
        relogioMs: () -> Long = { System.currentTimeMillis() },
        bloco: () -> T,
    ): T {
        while (true) {
            cancelamento?.conferir()
            if (relogioMs() > prazoMs) {
                throw IOException("prazo da resolução estourado esperando vaga de rede")
            }
            if (vagas.tryAcquire(50, TimeUnit.MILLISECONDS)) break
        }
        try {
            cancelamento?.conferir()
            return bloco()
        } finally {
            vagas.release()
        }
    }
}

/**
 * GET simples com HttpURLConnection: respeita o network_security_config
 * (raiz ISRG embutida pro Android 7), segue redirecionamento e não traz
 * dependência nova pro APK. Nada de endereço resolvido em log.
 */
object Http {

    const val UA_NAVEGADOR =
        "Mozilla/5.0 (Linux; Android 13; SM-S918B) AppleWebKit/537.36 " +
            "(KHTML, like Gecko) Chrome/120.0 Mobile Safari/537.36"

    fun getText(
        endereco: String,
        cabecalhos: Map<String, String> = emptyMap(),
        timeoutMs: Int = 15_000,
        cancelamento: CancelamentoReceita? = null,
    ): String = String(
        getBytes(endereco, cabecalhos, timeoutMs, cancelamento),
        Charsets.UTF_8,
    )

    /** Bytes crus com o mesmo teto/timeout do getText: receita
     *  baixada confere sha256 do arquivo como veio, sem passar
     *  por texto (BOM/encoding mudaria o hash). */
    fun getBytes(
        endereco: String,
        cabecalhos: Map<String, String> = emptyMap(),
        timeoutMs: Int = 15_000,
        cancelamento: CancelamentoReceita? = null,
    ): ByteArray {
        val inicio = System.currentTimeMillis()
        val conn = abrir(endereco, cabecalhos, timeoutMs)
        cancelamento?.registrar(conn)
        try {
            cancelamento?.conferir()
            val codigo = conn.responseCode
            ajustarReadTimeout(conn, inicio, timeoutMs)
            if (codigo !in 200..299) throw IOException("HTTP $codigo")
            // Corpo com teto: resposta gigante (ou stream no lugar da
            // página) não estoura a memória — era caminho de crash ao
            // testar fontes com as receitas novas.
            val bytes = conn.inputStream.use { entrada ->
                val buffer = ByteArray(16 * 1024)
                val acumulado = java.io.ByteArrayOutputStream()
                while (acumulado.size() <= MAX_TEXTO_BYTES) {
                    conferirPrazoPedido(inicio, timeoutMs, cancelamento)
                    val lidos = entrada.read(buffer)
                    if (lidos < 0) break
                    acumulado.write(buffer, 0, lidos)
                }
                acumulado.toByteArray()
            }
            if (bytes.size > MAX_TEXTO_BYTES) {
                throw IOException("resposta grande demais para receita")
            }
            return bytes
        } finally {
            cancelamento?.desregistrar(conn)
            conn.disconnect()
        }
    }

    /** Abre a conexão já com status conferido; quem chama fecha o stream. */
    fun abrirStream(
        endereco: String,
        cabecalhos: Map<String, String> = emptyMap(),
        timeoutMs: Int = 20_000,
    ): HttpURLConnection {
        val conn = abrir(endereco, cabecalhos, timeoutMs)
        val codigo = conn.responseCode
        if (codigo !in 200..299) {
            conn.disconnect()
            throw IOException("HTTP $codigo")
        }
        return conn
    }

    /** Resposta completa de um passo de receita: status, corpo e cabeçalhos
     *  (Set-Cookie incluso, para a sessão entre passos do mesmo host). */
    data class Resposta(
        val status: Int,
        val corpo: String,
        val cabecalhos: Map<String, List<String>>,
    )

    /**
     * Pedido de passo de receita: GET ou POST (formulário ou corpo-modelo),
     * sem lançar por status — quem decide é o motor. Corpo com teto para
     * página gigante não estourar a memória do aparelho fraco. Redirect de
     * POST o HttpURLConnection não segue sozinho; passo que precisa disso
     * declara seguirRedirect=false e lê o Location.
     */
    fun pedido(
        endereco: String,
        metodo: String = "GET",
        cabecalhos: Map<String, String> = emptyMap(),
        corpoFormulario: Map<String, String>? = null,
        corpoTexto: String? = null,
        tipoConteudo: String? = null,
        timeoutMs: Int = 10_000,
        seguirRedirect: Boolean = true,
        cancelamento: CancelamentoReceita? = null,
        limiteCorpoBytes: Int = MAX_CORPO_BYTES,
    ): Resposta {
        val inicio = System.currentTimeMillis()
        val conn = URL(endereco).openConnection() as HttpURLConnection
        cancelamento?.registrar(conn)
        try {
            cancelamento?.conferir()
            conn.connectTimeout = timeoutMs
            conn.readTimeout = timeoutMs
            conn.instanceFollowRedirects = seguirRedirect
            conn.requestMethod = metodo
            for ((k, v) in cabecalhos) conn.setRequestProperty(k, v)
            val corpo: ByteArray? = when {
                corpoFormulario != null -> {
                    if (cabecalhos.keys.none { it.equals("Content-Type", ignoreCase = true) }) {
                        conn.setRequestProperty(
                            "Content-Type",
                            "application/x-www-form-urlencoded; charset=UTF-8",
                        )
                    }
                    corpoFormulario.entries.joinToString("&") { (k, v) ->
                        URLEncoder.encode(k, "UTF-8") + "=" + URLEncoder.encode(v, "UTF-8")
                    }.toByteArray(Charsets.UTF_8)
                }
                corpoTexto != null -> {
                    tipoConteudo?.let { conn.setRequestProperty("Content-Type", it) }
                    corpoTexto.toByteArray(Charsets.UTF_8)
                }
                else -> null
            }
            if (corpo != null) {
                conn.doOutput = true
                conn.setFixedLengthStreamingMode(corpo.size)
                conn.outputStream.use { it.write(corpo) }
            }
            val status = conn.responseCode
            ajustarReadTimeout(conn, inicio, timeoutMs)
            val stream = if (status in 200..399) {
                runCatching { conn.inputStream }.getOrNull()
            } else {
                conn.errorStream
            }
            val texto = stream?.use { entrada ->
                val buffer = ByteArray(16 * 1024)
                val acumulado = java.io.ByteArrayOutputStream()
                while (acumulado.size() < limiteCorpoBytes) {
                    conferirPrazoPedido(inicio, timeoutMs, cancelamento)
                    val lidos = entrada.read(buffer)
                    if (lidos < 0) break
                    acumulado.write(buffer, 0, lidos)
                }
                String(acumulado.toByteArray(), Charsets.UTF_8)
            } ?: ""
            val cabecalhosResposta = conn.headerFields
                .filterKeys { it != null }
                .mapKeys { it.key!! }
            return Resposta(status, texto, cabecalhosResposta)
        } finally {
            cancelamento?.desregistrar(conn)
            conn.disconnect()
        }
    }

    /**
     * Timeout do passo é prazo da chamada inteira (como o callTimeout
     * do Night TV), não connect+read somando o dobro: depois que o
     * status chega, o read fica só com o tempo que resta, e o corpo
     * pingando devagar é cortado no prazo em vez de renovar a espera.
     */
    private fun ajustarReadTimeout(
        conn: HttpURLConnection,
        inicioMs: Long,
        timeoutMs: Int,
    ) {
        val restante = timeoutMs - (System.currentTimeMillis() - inicioMs)
        if (restante <= 0) throw IOException("pedido estourou o timeout do passo")
        conn.readTimeout = restante.toInt().coerceAtLeast(1)
    }

    private fun conferirPrazoPedido(
        inicioMs: Long,
        timeoutMs: Int,
        cancelamento: CancelamentoReceita?,
    ) {
        cancelamento?.conferir()
        if (System.currentTimeMillis() - inicioMs > timeoutMs) {
            throw IOException("pedido estourou o timeout do passo")
        }
    }

    private const val MAX_CORPO_BYTES = 8 * 1024 * 1024
    private const val MAX_TEXTO_BYTES = 2 * 1024 * 1024

    private fun abrir(
        endereco: String,
        cabecalhos: Map<String, String>,
        timeoutMs: Int,
    ): HttpURLConnection {
        val conn = URL(endereco).openConnection() as HttpURLConnection
        conn.connectTimeout = timeoutMs
        conn.readTimeout = timeoutMs
        conn.instanceFollowRedirects = true
        // Sem Accept-Encoding manual: o padrão do Android pede gzip e
        // descompacta sozinho.
        for ((k, v) in cabecalhos) conn.setRequestProperty(k, v)
        return conn
    }
}
