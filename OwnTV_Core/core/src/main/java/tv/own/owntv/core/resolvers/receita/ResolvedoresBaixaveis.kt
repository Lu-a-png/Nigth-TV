package tv.own.owntv.core.resolvers.receita

import android.content.Context
import android.util.Log
import java.io.File
import java.io.IOException
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import tv.own.owntv.core.resolvers.ResolverHeaders

/**
 * Resolvedores baixáveis no Night TV (fase 3 do desenho de 2026-12-27,
 * aprovada pelo dono em 2026-12-31): o mesmo motor e o mesmo formato de
 * receita do Night Air, com as receitas atuais embutidas como piso
 * (`assets/receitas/`). Receita baixada só substitui a embutida com
 * versão maior; anterior guardada em reserva pelo [ArmazemResolvedores];
 * "Restaurar os do aplicativo" volta ao piso. As classes Kotlin dos
 * resolvedores continuam atrás das receitas nesta versão (paridade):
 * receita que falha cai para a classe, como antes.
 *
 * Endereço padrão vazio na cópia pública: sem endereço configurado em
 * Ajustes > Resolvedores e sem linha `resolvedores:` no indice.txt da
 * lista, nada baixa e o piso toca igual. Importar receita manual por
 * link/ZIP não existe (decisão do dono).
 */
class ResolvedoresBaixaveis(
    private val armazem: ArmazemResolvedores,
    private val embutidas: Map<String, Receita>,
    private val motor: MotorReceita = MotorReceita(),
) {
    @Volatile
    private var emVigor: Map<String, Receita> = embutidas

    init {
        // Piso + baixadas guardadas de sessões anteriores, sem rede.
        emVigor = runCatching { armazem.mesclar(embutidas) }.getOrDefault(embutidas)
    }

    /** Esquemas que têm receita em vigor (embutida ou baixada). */
    fun esquemas(): Set<String> = emVigor.keys

    /** Receita em vigor do esquema, ou null (aí vale a classe Kotlin). */
    fun receita(esquema: String): Receita? = emVigor[esquema.lowercase()]

    /** Teto total declarado da receita do esquema; null sem receita. */
    fun tetoMs(esquema: String): Long? =
        receita(esquema)?.tetoResolucaoMs?.toLong()

    /** Linhas da tela Ajustes > Resolvedores. */
    fun estadoFontes(): List<EstadoFonteResolvedor> = armazem.estadoFontes(embutidas)

    fun ultimoResultado(): String? = armazem.ultimoResultado()

    fun marcarVistos() = armazem.marcarVistos()

    /** Há endereço conhecido para baixar receita na hora do play? */
    fun podeBaixarNaHora(): Boolean =
        runCatching { armazem.enderecosConhecidos().isNotEmpty() }.getOrDefault(false)

    /** Registra o endereço padrão configurado (sem baixar nada). */
    fun registrarEnderecoPadrao(endereco: String) {
        if (endereco.isNotBlank()) {
            armazem.registrarEndereco(
                "padrao",
                normalizarEnderecoIndiceResolvedores(endereco),
            )
        }
    }

    /** "Restaurar os do aplicativo": apaga baixadas, volta ao piso. */
    suspend fun restaurar() = withContext(Dispatchers.IO) {
        emVigor = armazem.restaurar(embutidas)
    }

    /**
     * Confere o índice de [enderecoIndice] e baixa só o que mudou.
     * Endereço vazio não toca na rede nem quebra.
     */
    suspend fun atualizar(
        origem: String,
        enderecoIndice: String?,
    ): ResultadoAtualizacaoResolvedores = withContext(Dispatchers.IO) {
        val resultado = armazem.atualizar(
            origem,
            enderecoIndice?.let { normalizarEnderecoIndiceResolvedores(it) },
        )
        emVigor = armazem.mesclar(embutidas)
        if (resultado.atualizadas.isNotEmpty()) {
            Log.i(TAG, "receitas atualizadas: ${resultado.atualizadas.joinToString(", ")}")
        }
        resultado
    }

    /**
     * Resolve [storedUrl] pela receita do esquema. Sem receita em vigor,
     * tenta baixar na hora dos endereços conhecidos (padrão configurado
     * e listas que declararam o seu); se não vier, lança [IOException]
     * para quem chama cair para a classe Kotlin / próxima fonte — nunca
     * trava o play além do teto da receita.
     *
     * Cabeçalhos de play da receita são gravados nas duas chaves
     * (esquema e endereço final), como os resolvedores Kotlin fazem.
     */
    suspend fun resolver(storedUrl: String): String {
        val esquema = storedUrl.substringBefore("://", "").lowercase()
        var receita = emVigor[esquema]
        if (receita == null) {
            receita = withContext(Dispatchers.IO) {
                emVigor = armazem.garantirReceita(esquema, embutidas)
                emVigor[esquema]
            }
        }
        val ativa = receita
            ?: throw IOException("sem receita para o esquema $esquema")
        val resolucao = try {
            withContext(Dispatchers.IO) {
                if (ativa.idVariaveis.isEmpty() && ativa.rotas.isEmpty()) {
                    motor.resolver(ativa, normalizarIdFonte(storedUrl))
                } else {
                    val idCru = storedUrl.substringAfter("://", storedUrl).trim()
                    motor.resolver(ativa, idCru, entradaAudio(storedUrl))
                }
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            // Motivo sem endereço/host: passo genérico da receita + causa.
            Log.w(TAG, "receita ${ativa.astro} falhou: ${e.message}")
            throw if (e is IOException) e else IOException(e.message, e)
        }
        if (resolucao.cabecalhosPlay.isNotEmpty()) {
            val bloco = resolucao.cabecalhosPlay.entries
                .joinToString("\n") { "${it.key}: ${it.value}" }
            ResolverHeaders.put(storedUrl, bloco)
            ResolverHeaders.put(resolucao.endereco, bloco)
        }
        return resolucao.endereco
    }

    /** Áudio declarado na própria URL (`?audio=dub|leg`) como entrada. */
    private fun entradaAudio(storedUrl: String): Map<String, String> {
        val query = storedUrl.substringAfter('?', "")
        val audio = query.split('&').firstNotNullOfOrNull { par ->
            val chave = par.substringBefore('=')
            val valor = par.substringAfter('=', "")
            valor.lowercase().takeIf {
                chave.equals("audio", ignoreCase = true) && (it == "dub" || it == "leg")
            }
        }
        return audio?.let { mapOf("audio" to it) } ?: emptyMap()
    }

    companion object {
        private const val TAG = "NightResolver"

        /** Receitas embutidas (piso) dos assets; quebrada é pulada. */
        fun embutidas(context: Context): Map<String, Receita> {
            val nomes = runCatching {
                context.assets.list("receitas")?.toList().orEmpty()
            }.getOrDefault(emptyList())
            val saida = linkedMapOf<String, Receita>()
            for (nome in nomes.filter { it.endsWith(".json") }.sorted()) {
                val receita = runCatching {
                    context.assets.open("receitas/$nome").bufferedReader(Charsets.UTF_8)
                        .use { Receita.parse(it.readText()) }
                }.getOrNull() ?: continue
                if (receita.motorMinimo > Receita.VERSAO_MOTOR) continue
                saida[receita.esquema] = receita
            }
            return saida
        }

        fun criar(context: Context): ResolvedoresBaixaveis {
            val pasta = File(context.filesDir, "resolvedores")
            val mapas = File(context.filesDir, "resolvedores-mapas")
            return ResolvedoresBaixaveis(
                armazem = ArmazemResolvedores(pasta),
                embutidas = embutidas(context),
                motor = MotorReceita(pastaMapas = mapas),
            )
        }
    }
}
