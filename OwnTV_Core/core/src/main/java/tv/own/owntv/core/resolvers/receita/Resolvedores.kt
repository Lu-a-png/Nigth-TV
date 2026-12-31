package tv.own.owntv.core.resolvers.receita

import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.net.URL
import java.security.MessageDigest
import java.util.concurrent.ConcurrentHashMap

/**
 * Resolvedores baixáveis (Fase 1, desenho de 2026-12-27 com Pages
 * separado aprovado no mesmo dia): as receitas das fontes moram num
 * endereço próprio, independente da lista, para corrigir domínio
 * trocado sem compilar APK e sem mexer na lista. O aplicativo baixa
 * o índice, confere versão+hash de cada receita e baixa só o que
 * mudou. Troca atômica: receita nova só entra depois de baixar
 * inteira, conferir o sha256 e parsear sem erro; falhou qualquer
 * etapa, a atual fica e o motivo fica registrado em português.
 *
 * Embutido é o piso: receita baixada só substitui a do aplicativo
 * se a versão for maior; sem rede ou na primeira instalação toca
 * igual a antes. Ao trocar, a anterior fica guardada em reserva
 * (arquivo .anterior) e "Restaurar os do aplicativo" volta ao piso.
 * Receita é dado declarativo interpretado pelo motor — nenhum
 * código é baixado nem executado.
 */

/** Uma linha `fonte:` do índice de resolvedores. */
data class FonteIndiceResolvedores(
    val astro: String,
    val esquema: String,
    val versao: Int,
    val arquivo: String,
    val sha256: String,
)

/** Índice de resolvedores (`formato: resolvedores1`). */
data class IndiceResolvedores(
    val versao: String?,
    val fontes: List<FonteIndiceResolvedores>,
)

/**
 * Lê o índice de resolvedores no mesmo espírito do Night1: texto
 * chave: valor, chave desconhecida ignorada (app velho não quebra),
 * comentários #. Linha `fonte:` malformada derruba o índice inteiro
 * com motivo — melhor não atualizar nada do que atualizar metade
 * sem saber. Esquema repetido: vale a maior versão (empate, a
 * última linha).
 */
fun parseIndiceResolvedores(texto: String): IndiceResolvedores {
    var formato: String? = null
    var versao: String? = null
    val porEsquema = linkedMapOf<String, FonteIndiceResolvedores>()
    for (raw in texto.lines()) {
        val linha = raw.trim().trimStart('\uFEFF')
        if (linha.isEmpty() || linha.startsWith("#")) continue
        val chave = linha.substringBefore(':').trim().lowercase()
        val valor = linha.substringAfter(':', "").trim()
        when (chave) {
            "formato" -> formato = valor.lowercase()
            "versao", "versão" -> versao = valor.takeIf { it.isNotBlank() }
            "fonte" -> {
                val fonte = parseFonteIndiceResolvedores(valor)
                    ?: throw IllegalArgumentException(
                        "linha de fonte inválida no índice de resolvedores",
                    )
                val atual = porEsquema[fonte.esquema]
                if (atual == null || fonte.versao >= atual.versao) {
                    porEsquema[fonte.esquema] = fonte
                }
            }
            // chave futura: ignorada sem quebrar o índice
        }
    }
    require(formato == "resolvedores1") {
        "índice de resolvedores sem formato resolvedores1"
    }
    return IndiceResolvedores(versao, porEsquema.values.toList())
}

/** `fonte: Capela | esquema=pobreflix | versao=2 | arquivo=capela.json | sha256=…` */
private fun parseFonteIndiceResolvedores(valor: String): FonteIndiceResolvedores? {
    val partes = valor.split('|').map { it.trim() }
    val astro = partes.firstOrNull()?.takeIf { it.isNotBlank() } ?: return null
    val campos = mutableMapOf<String, String>()
    for (extra in partes.drop(1)) {
        val eq = extra.indexOf('=')
        if (eq < 0) continue
        campos[extra.substring(0, eq).trim().lowercase()] =
            extra.substring(eq + 1).trim()
    }
    val esquema = campos["esquema"]?.lowercase()?.takeIf {
        it.isNotEmpty() && it.all { c -> c.isLetterOrDigit() || c == '_' || c == '-' }
    } ?: return null
    val versao = campos["versao"]?.toIntOrNull()?.takeIf { it >= 1 } ?: return null
    val arquivo = campos["arquivo"]?.takeIf {
        it.isNotBlank() && it.none { c -> c.isWhitespace() }
    } ?: return null
    val sha = campos["sha256"]?.lowercase()?.takeIf {
        it.length == 64 && it.all { c -> c in '0'..'9' || c in 'a'..'f' }
    } ?: return null
    return FonteIndiceResolvedores(astro, esquema, versao, arquivo, sha)
}

/** sha256 hex dos bytes baixados (hash é do arquivo, não do texto). */
fun sha256Hex(bytes: ByteArray): String =
    MessageDigest.getInstance("SHA-256").digest(bytes)
        .joinToString("") { "%02x".format(it) }

/**
 * Endereço do índice a partir do que foi digitado/declarado: aceita
 * a base (`https://exemplo.invalid`), a pasta com barra ou o
 * `indice.txt` direto. Vazio continua vazio (sem endereço, nada
 * baixa e nada quebra).
 */
fun normalizarEnderecoIndiceResolvedores(endereco: String): String {
    val limpo = endereco.trim()
    if (limpo.isEmpty()) return ""
    if (limpo.endsWith(".txt", ignoreCase = true)) return limpo
    return limpo.trimEnd('/') + "/indice.txt"
}

/**
 * Qual endereço vale numa sincronização de lista: a linha
 * `resolvedores:` do indice.txt da lista sobrescreve o padrão
 * configurado em Ajustes para aquela lista; caminho relativo
 * resolve contra a base da lista, URL absoluta vale como está.
 * Sem linha e sem padrão, null (nada a conferir).
 */
fun resolverEnderecoResolvedores(
    declaradoNaLista: String?,
    baseLista: String,
    padraoConfigurado: String,
): String? {
    val declarado = declaradoNaLista?.trim().orEmpty()
    if (declarado.isNotEmpty()) {
        val absoluto = if (
            declarado.startsWith("http://", true) ||
            declarado.startsWith("https://", true)
        ) {
            declarado
        } else {
            runCatching {
                URL(URL(normalizarBaseLista(baseLista)), declarado).toString()
            }.getOrNull() ?: return null
        }
        return normalizarEnderecoIndiceResolvedores(absoluto)
    }
    return padraoConfigurado.trim().takeIf { it.isNotEmpty() }
        ?.let { normalizarEnderecoIndiceResolvedores(it) }
}

/** Base da lista como pasta (mesma tolerância do Night1Parser.baseOf). */
private fun normalizarBaseLista(link: String): String {
    var base = link.trim().substringBefore('#').substringBefore('?')
    if (base.endsWith("/indice.txt", ignoreCase = true)) {
        base = base.dropLast("indice.txt".length)
    }
    if (!base.endsWith("/")) base += "/"
    return base
}

/** Minúsculas sem acento, para ordenar astro (varredura manual, sem regex). */
private fun normalizarTexto(texto: String): String {
    val decomposto = java.text.Normalizer.normalize(
        texto.lowercase(java.util.Locale.ROOT),
        java.text.Normalizer.Form.NFD,
    )
    return decomposto.filter {
        Character.getType(it) != Character.NON_SPACING_MARK.toInt()
    }.trim()
}

/**
 * Apelidos de astro das receitas em vigor (embutidas + baixadas).
 * Esquema novo que chega por download mostra o astro da receita no
 * seletor/player em vez de "Fonte" genérico; esquema sem receita
 * continua sem entregar nome nenhum.
 */
object AstrosReceitas {
    private val porEsquema = ConcurrentHashMap<String, String>()

    fun registrar(receitas: Map<String, Receita>) {
        porEsquema.clear()
        for ((esquema, receita) in receitas) porEsquema[esquema] = receita.astro
    }

    fun astro(esquema: String): String? = porEsquema[esquema]
}

/** Como uma fonte está na tela de Resolvedores. */
data class EstadoFonteResolvedor(
    val astro: String,
    val esquema: String,
    val versaoAtual: Int,
    /** true = receita baixada em vigor; false = a do aplicativo. */
    val baixada: Boolean,
    val aviso: String? = null,
    /** Baixada depois da última vez que a tela foi aberta:
     *  selo NOVO + borda amarela no cartão do astro. */
    val novo: Boolean = false,
)

/** Resultado de uma conferência de resolvedores, para a tela e o registro. */
data class ResultadoAtualizacaoResolvedores(
    val atualizadas: List<String> = emptyList(),
    val jaAtualizadas: Int = 0,
    val avisos: List<String> = emptyList(),
    val erro: String? = null,
    val semEndereco: Boolean = false,
) {
    /** Frase curta em português para a tela de Resolvedores. */
    fun resumo(): String = when {
        semEndereco ->
            "Nenhum endereço de resolvedores configurado. " +
                "As fontes do aplicativo continuam valendo."
        erro != null -> erro
        atualizadas.isNotEmpty() ->
            "Resolvedores atualizados: ${atualizadas.joinToString(", ")}."
        avisos.isNotEmpty() -> avisos.joinToString(" ")
        else -> "Resolvedores já estão atualizados."
    }
}

/**
 * Guarda das receitas baixadas no armazenamento privado do
 * aplicativo, separada por origem (endereço padrão ou lista que
 * declarou o seu): esquema igual vindo de origens diferentes, vale
 * a maior versão; empate fica a sincronizada por último.
 *
 * [baixar] é injetável para teste; no aparelho baixa com teto de
 * tamanho e timeout pelo Http do app. Nenhum endereço vai para log
 * ou tela — só astro, versão e motivo em português.
 */
class ArmazemResolvedores(
    private val pasta: File,
    private val baixar: (String) -> ByteArray = { endereco ->
        Http.getBytes(endereco, timeoutMs = 15_000)
    },
    private val relogioMs: () -> Long = { System.currentTimeMillis() },
) {
    private data class Guardada(
        val origem: String,
        val esquema: String,
        val astro: String,
        val versao: Int,
        val sha256: String,
        val sincronizadoEm: Long,
    )

    private val arquivoMeta = File(pasta, "meta.json")

    /** Serializa atualização contra atualização sem segurar a trava do
     *  meta durante a rede: baixar o índice e as receitas leva segundos
     *  e quem só quer ler (play, tela) não pode ficar esperando atrás
     *  do download — na thread principal isso é ANR e o aplicativo
     *  fecha para a tela inicial. */
    private val travaAtualizar = Any()

    /** Endereços conhecidos em memória: `podeBaixarNaHora` é chamado do
     *  caminho de play/detalhe (thread principal) e não pode ler arquivo
     *  nem esperar trava. Carrega uma vez do meta e acompanha registros. */
    @Volatile
    private var enderecosCache: Map<String, String>? = null

    // ---------- endereços conhecidos ----------

    @Synchronized
    fun registrarEndereco(origem: String, enderecoIndice: String) {
        if (enderecoIndice.isBlank()) return
        val meta = lerMeta()
        val enderecos = meta.optJSONObject("enderecos") ?: JSONObject()
        enderecos.put(origemSegura(origem), enderecoIndice)
        meta.put("enderecos", enderecos)
        gravarMeta(meta)
        enderecosCache = lerEnderecos(meta)
    }

    /** Sem trava e sem arquivo depois da primeira leitura: seguro na
     *  thread principal. A primeira leitura pode vir de qualquer thread;
     *  quem registra atualiza o cache junto do meta. */
    fun enderecosConhecidos(): Map<String, String> {
        enderecosCache?.let { return it }
        val lidos = synchronized(this) {
            enderecosCache ?: lerEnderecos(lerMeta()).also { enderecosCache = it }
        }
        return lidos
    }

    private fun lerEnderecos(meta: JSONObject): Map<String, String> {
        val enderecos = meta.optJSONObject("enderecos") ?: return emptyMap()
        val saida = linkedMapOf<String, String>()
        val chaves = enderecos.keys()
        while (chaves.hasNext()) {
            val k = chaves.next()
            enderecos.optString(k).takeIf { it.isNotBlank() }?.let { saida[k] = it }
        }
        return saida
    }

    // ---------- atualização ----------

    /**
     * Confere o índice de [origem] e baixa só o que mudou (versão
     * ou hash diferentes do guardado). Endereço vazio não quebra:
     * volta [ResultadoAtualizacaoResolvedores.semEndereco] sem
     * tocar na rede. Falha de índice não muda nada; falha de uma
     * fonte mantém a atual dela e registra o motivo, sem barrar
     * as outras. [somenteEsquema] limita ao esquema pedido (play
     * sob demanda).
     */
    fun atualizar(
        origem: String,
        enderecoIndice: String?,
        somenteEsquema: String? = null,
    ): ResultadoAtualizacaoResolvedores = synchronized(travaAtualizar) {
        atualizarInterno(origem, enderecoIndice, somenteEsquema)
    }

    private fun atualizarInterno(
        origem: String,
        enderecoIndice: String?,
        somenteEsquema: String?,
    ): ResultadoAtualizacaoResolvedores {
        val endereco = enderecoIndice?.trim().orEmpty()
        if (endereco.isEmpty()) {
            return ResultadoAtualizacaoResolvedores(semEndereco = true)
        }
        val origemId = origemSegura(origem)
        registrarEndereco(origemId, endereco)
        val indice = try {
            parseIndiceResolvedores(
                String(baixar(endereco), Charsets.UTF_8),
            )
        } catch (e: Throwable) {
            val erro = "Não consegui conferir os resolvedores agora. " +
                "As fontes atuais continuam valendo."
            registrarUltimoResultado(erro)
            return ResultadoAtualizacaoResolvedores(erro = erro)
        }
        val atualizadas = mutableListOf<String>()
        val avisos = mutableListOf<String>()
        var jaAtualizadas = 0
        for (fonte in indice.fontes) {
            if (somenteEsquema != null && fonte.esquema != somenteEsquema) continue
            val guardadaAtual = guardada(origemId, fonte.esquema)
            if (guardadaAtual != null && guardadaAtual.versao == fonte.versao &&
                guardadaAtual.sha256 == fonte.sha256 &&
                arquivoReceita(origemId, fonte.esquema).isFile
            ) {
                jaAtualizadas++
                continue
            }
            val aviso = tentarInstalar(origemId, endereco, fonte)
            if (aviso == null) {
                atualizadas += fonte.astro
            } else {
                avisos += aviso
                registrarAviso(fonte.esquema, aviso)
            }
        }
        val resultado = ResultadoAtualizacaoResolvedores(
            atualizadas = atualizadas,
            jaAtualizadas = jaAtualizadas,
            avisos = avisos,
        )
        registrarUltimoResultado(resultado.resumo())
        return resultado
    }

    /**
     * Baixa, confere e só então troca uma receita. Volta null se
     * entrou; senão o motivo em português, com a atual intacta.
     */
    private fun tentarInstalar(
        origemId: String,
        enderecoIndice: String,
        fonte: FonteIndiceResolvedores,
    ): String? {
        val enderecoArquivo = runCatching {
            URL(URL(enderecoIndice), fonte.arquivo).toString()
        }.getOrNull() ?: return "${fonte.astro}: endereço da receita inválido no índice. Mantida a versão atual."
        val bytes = try {
            baixar(enderecoArquivo)
        } catch (e: Throwable) {
            return "${fonte.astro}: não consegui baixar a receita nova. Mantida a versão atual."
        }
        if (!sha256Hex(bytes).equals(fonte.sha256, ignoreCase = true)) {
            return "${fonte.astro}: a receita baixada não confere com o índice. Mantida a versão atual."
        }
        val receita = try {
            Receita.parse(String(bytes, Charsets.UTF_8))
        } catch (e: Throwable) {
            return "${fonte.astro}: a receita nova veio com erro e não entrou. Mantida a versão atual."
        }
        if (receita.esquema != fonte.esquema || receita.versao != fonte.versao) {
            return "${fonte.astro}: a receita nova não bate com o índice. Mantida a versão atual."
        }
        if (receita.motorMinimo > Receita.VERSAO_MOTOR) {
            return "${fonte.astro}: a receita nova precisa de uma versão " +
                "mais nova do aplicativo — atualize o aplicativo. " +
                "Mantida a versão atual."
        }
        // Troca atômica: grava ao lado, guarda a anterior em reserva
        // e só então renomeia por cima. Queda no meio não deixa
        // receita pela metade em vigor.
        val pastaOrigem = File(pasta, origemId).apply { mkdirs() }
        val destino = arquivoReceita(origemId, fonte.esquema)
        val temporario = File(pastaOrigem, "${fonte.esquema}.tmp.json")
        return try {
            temporario.writeBytes(bytes)
            if (destino.isFile) {
                val anterior = File(pastaOrigem, "${fonte.esquema}.anterior.json")
                destino.copyTo(anterior, overwrite = true)
            }
            if (!temporario.renameTo(destino)) {
                temporario.copyTo(destino, overwrite = true)
                temporario.delete()
            }
            gravarGuardada(
                Guardada(
                    origem = origemId,
                    esquema = fonte.esquema,
                    astro = receita.astro,
                    versao = fonte.versao,
                    sha256 = fonte.sha256,
                    sincronizadoEm = relogioMs(),
                ),
            )
            limparAviso(fonte.esquema)
            null
        } catch (e: Throwable) {
            temporario.delete()
            "${fonte.astro}: não consegui guardar a receita nova. Mantida a versão atual."
        }
    }

    // ---------- leitura / mescla com as embutidas ----------

    /**
     * Receitas baixadas em vigor por esquema: maior versão vence,
     * empate fica a sincronizada por último. Arquivo quebrado no
     * disco é pulado (o piso embutido assume), nunca derruba.
     */
    @Synchronized
    fun receitasBaixadas(): Map<String, Receita> =
        vencedoras().mapValues { it.value.second }

    /** Receita baixada vencedora por esquema, com a guarda dela. */
    private fun vencedoras(): Map<String, Pair<Guardada, Receita>> {
        val vencedoras = mutableMapOf<String, Pair<Guardada, Receita>>()
        for (guardada in todasGuardadas()) {
            val arquivo = arquivoReceita(guardada.origem, guardada.esquema)
            if (!arquivo.isFile) continue
            val receita = runCatching {
                Receita.parse(arquivo.readText(Charsets.UTF_8))
            }.getOrNull() ?: continue
            if (receita.esquema != guardada.esquema) continue
            if (receita.motorMinimo > Receita.VERSAO_MOTOR) continue
            val atual = vencedoras[guardada.esquema]
            val vence = atual == null ||
                guardada.versao > atual.first.versao ||
                (guardada.versao == atual.first.versao &&
                    guardada.sincronizadoEm >= atual.first.sincronizadoEm)
            if (vence) vencedoras[guardada.esquema] = guardada to receita
        }
        return vencedoras
    }

    /**
     * Mapa em vigor: embutidas são o piso e baixada só substitui
     * com versão maior. Esquema que só existe baixado entra.
     * Registra os astros para o seletor/player nomearem a fonte.
     */
    @Synchronized
    fun mesclar(embutidas: Map<String, Receita>): Map<String, Receita> {
        val saida = embutidas.toMutableMap()
        for ((esquema, baixada) in receitasBaixadas()) {
            val embutida = saida[esquema]
            if (embutida == null || baixada.versao > embutida.versao) {
                saida[esquema] = baixada
            }
        }
        AstrosReceitas.registrar(saida)
        return saida
    }

    /** Linhas da tela de Resolvedores, por astro. */
    @Synchronized
    fun estadoFontes(embutidas: Map<String, Receita>): List<EstadoFonteResolvedor> {
        val vencedorasPorEsquema = vencedoras()
        val baixadas = vencedorasPorEsquema.mapValues { it.value.second }
        val avisosPorEsquema = avisos()
        val vistoEm = lerMeta().optLong("vistoEm")
        val esquemas = (embutidas.keys + baixadas.keys).toSet()
        return esquemas.map { esquema ->
            val embutida = embutidas[esquema]
            val baixada = baixadas[esquema]
            val emVigorBaixada = baixada != null &&
                (embutida == null || baixada.versao > embutida.versao)
            val atual = if (emVigorBaixada) baixada else embutida
            EstadoFonteResolvedor(
                astro = atual?.astro ?: esquema,
                esquema = esquema,
                versaoAtual = atual?.versao ?: 0,
                baixada = emVigorBaixada,
                aviso = avisosPorEsquema[esquema],
                novo = emVigorBaixada &&
                    (vencedorasPorEsquema[esquema]?.first?.sincronizadoEm ?: 0) > vistoEm,
            )
        }.sortedBy { normalizarTexto(it.astro) }
    }

    /**
     * Sob demanda no play: esquema sem receita em vigor busca nos
     * endereços conhecidos (padrão e listas que declararam o seu),
     * baixa, instala e devolve o mapa mesclado novo. Falhar em
     * todos devolve o mapa como estava — quem chama cai para a
     * próxima fonte, como hoje.
     */
    fun garantirReceita(
        esquema: String,
        embutidas: Map<String, Receita>,
    ): Map<String, Receita> {
        val atual = mesclar(embutidas)
        if (atual[esquema] != null) return atual
        for ((origem, endereco) in enderecosConhecidos()) {
            atualizar(origem, endereco, somenteEsquema = esquema)
            val novo = mesclar(embutidas)
            if (novo[esquema] != null) return novo
        }
        return atual
    }

    /**
     * "Restaurar os do aplicativo": apaga as baixadas (e as
     * reservas) e volta ao piso embutido. Endereços conhecidos
     * ficam, para "Atualizar agora" baixar de novo se quiser.
     */
    @Synchronized
    fun restaurar(embutidas: Map<String, Receita>): Map<String, Receita> {
        pasta.listFiles()?.forEach { filho ->
            if (filho.isDirectory) filho.deleteRecursively()
        }
        val meta = lerMeta()
        meta.remove("fontes")
        meta.remove("avisos")
        gravarMeta(meta)
        registrarUltimoResultado("Resolvedores restaurados para os do aplicativo.")
        return mesclar(embutidas)
    }

    /**
     * Marca que a tela de Resolvedores foi aberta: o selo NOVO
     * das baixadas até aqui some na próxima abertura (a lista já
     * carregada mantém o selo nesta visita).
     */
    @Synchronized
    fun marcarVistos() {
        val meta = lerMeta()
        meta.put("vistoEm", relogioMs())
        gravarMeta(meta)
    }

    /** Último resultado registrado (sync/abertura/manual), para a tela. */
    @Synchronized
    fun ultimoResultado(): String? =
        lerMeta().optString("ultimoResultado").takeIf { it.isNotBlank() }

    // ---------- meta em disco ----------

    private fun origemSegura(origem: String): String =
        origem.map { c ->
            if (c.isLetterOrDigit() || c == '-' || c == '_' || c == '.') c else '_'
        }.joinToString("").ifBlank { "padrao" }

    private fun arquivoReceita(origemId: String, esquema: String) =
        File(File(pasta, origemId), "$esquema.json")

    private fun lerMeta(): JSONObject {
        if (!arquivoMeta.isFile) return JSONObject()
        return runCatching { JSONObject(arquivoMeta.readText(Charsets.UTF_8)) }
            .getOrDefault(JSONObject())
    }

    private fun gravarMeta(meta: JSONObject) {
        pasta.mkdirs()
        val temporario = File(pasta, "meta.json.tmp")
        temporario.writeText(meta.toString(), Charsets.UTF_8)
        if (!temporario.renameTo(arquivoMeta)) {
            temporario.copyTo(arquivoMeta, overwrite = true)
            temporario.delete()
        }
    }

    @Synchronized
    private fun guardada(origemId: String, esquema: String): Guardada? =
        todasGuardadas().firstOrNull { it.origem == origemId && it.esquema == esquema }

    @Synchronized
    private fun todasGuardadas(): List<Guardada> {
        val arr = lerMeta().optJSONArray("fontes") ?: return emptyList()
        val saida = mutableListOf<Guardada>()
        for (i in 0 until arr.length()) {
            val o = arr.optJSONObject(i) ?: continue
            val esquema = o.optString("esquema")
            if (esquema.isBlank()) continue
            saida += Guardada(
                origem = o.optString("origem", "padrao"),
                esquema = esquema,
                astro = o.optString("astro", esquema),
                versao = o.optInt("versao", 1),
                sha256 = o.optString("sha256"),
                sincronizadoEm = o.optLong("sincronizadoEm"),
            )
        }
        return saida
    }

    @Synchronized
    private fun gravarGuardada(nova: Guardada) {
        val meta = lerMeta()
        val arr = meta.optJSONArray("fontes") ?: JSONArray()
        val filtrado = JSONArray()
        for (i in 0 until arr.length()) {
            val o = arr.optJSONObject(i) ?: continue
            if (o.optString("origem") == nova.origem &&
                o.optString("esquema") == nova.esquema
            ) {
                continue
            }
            filtrado.put(o)
        }
        filtrado.put(
            JSONObject().apply {
                put("origem", nova.origem)
                put("esquema", nova.esquema)
                put("astro", nova.astro)
                put("versao", nova.versao)
                put("sha256", nova.sha256)
                put("sincronizadoEm", nova.sincronizadoEm)
            },
        )
        meta.put("fontes", filtrado)
        gravarMeta(meta)
    }

    @Synchronized
    private fun avisos(): Map<String, String> {
        val obj = lerMeta().optJSONObject("avisos") ?: return emptyMap()
        val saida = mutableMapOf<String, String>()
        val chaves = obj.keys()
        while (chaves.hasNext()) {
            val k = chaves.next()
            obj.optString(k).takeIf { it.isNotBlank() }?.let { saida[k] = it }
        }
        return saida
    }

    @Synchronized
    private fun registrarAviso(esquema: String, aviso: String) {
        val meta = lerMeta()
        val obj = meta.optJSONObject("avisos") ?: JSONObject()
        obj.put(esquema, aviso)
        meta.put("avisos", obj)
        gravarMeta(meta)
    }

    @Synchronized
    private fun limparAviso(esquema: String) {
        val meta = lerMeta()
        val obj = meta.optJSONObject("avisos") ?: return
        obj.remove(esquema)
        meta.put("avisos", obj)
        gravarMeta(meta)
    }

    @Synchronized
    private fun registrarUltimoResultado(texto: String) {
        val meta = lerMeta()
        meta.put("ultimoResultado", texto)
        meta.put("ultimoResultadoEm", relogioMs())
        gravarMeta(meta)
    }
}
