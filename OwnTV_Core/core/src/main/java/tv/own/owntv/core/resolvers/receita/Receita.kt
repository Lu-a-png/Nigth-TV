package tv.own.owntv.core.resolvers.receita

import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLDecoder
import java.net.URLEncoder
import java.security.MessageDigest
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicReference

/**
 * Receita declarativa de resolvedor: um JSON que ensina o app a buscar o
 * endereço fresco de uma fonte de esquema próprio, sem código baixado.
 * A receita declara os domínios que pode acessar; o motor confere o host
 * de cada passo contra essa lista antes de qualquer pedido. O endereço
 * resolvido nunca é gravado nem registrado em log — só vive na memória
 * (cache LRU com teto, validade pelo token; ao vivo fora do cache).
 *
 * Dois formatos, mesmo arquivo:
 * - simples (legado): "pedido" + "extracao", um pedido só;
 * - rotas: "rotas" com passos encadeados declarativos (GET/POST com
 *   formulário-modelo, extração regex/JSON/pares/base64/packer, candidatos
 *   em lista com paraCada, repetições, cookies de sessão entre passos do
 *   mesmo host e variáveis derivadas por mapa/modelo). A especificidade
 *   de cada fonte mora na receita; o motor não conhece fonte nenhuma,
 *   não executa código da receita e confere domínio em todo passo.
 * Domínio declarado com ponto inicial (".exemplo.com") aceita subdomínios.
 */
data class Receita(
    val astro: String,
    val esquema: String,
    val versao: Int,
    val idRegex: Regex,
    val dominios: Set<String>,
    val modelo: String?,
    /** Formato simples com bases reserva: modelos tentados na ordem. */
    val modelosSimples: List<String> = emptyList(),
    val cabecalhosPedido: Map<String, String>,
    val timeoutMs: Int,
    val extracaoTipo: String?,
    val extracaoCaminho: String?,
    val extracaoPadrao: String?,
    /** Caminho (relativo ao item da URL escolhida) dos cabeçalhos de play
     *  que a própria fonte entrega junto do item, ex.:
     *  "behaviorHints.proxyHeaders.request". Null = receita sem isso. */
    val cabecalhosDoItem: String? = null,
    val cabecalhosPlay: Map<String, String>,
    val cacheSegundos: Long,
    /** Formato simples: preferir URL fora dos domínios declarados (direta
     *  antes da de proxy), caindo para a primeira se só houver proxy. */
    val preferirForaDosDominios: Boolean = false,
    /** Nomes das variáveis dos grupos de captura do idRegex, em ordem.
     *  Com isso o id chega ao motor cru (caixa e query preservadas). */
    val idVariaveis: List<String> = emptyList(),
    /** Variáveis do id que o motor passa para minúsculas. */
    val idMinusculas: Set<String> = emptySet(),
    val variaveisDerivadas: Map<String, VariavelDerivada> = emptyMap(),
    val rotas: List<RotaReceita> = emptyList(),
    /** Variável que guarda o endereço final no formato de rotas. */
    val resultadoVariavel: String = "resultado",
    /** Teto total da resolução declarado na receita (cadeia inteira,
     *  como o orçamento por esquema do Night TV). Null = piso genérico. */
    val tetoDeclaradoMs: Int? = null,
    /** Canal ao vivo: endereço gira, nunca entra no cache nem no
     *  pré-resolver — cada play resolve fresco. */
    val aoVivo: Boolean = false,
    /** Tipo de manifesto que a receita declara entregar (hls/dash/ts),
     *  quando a extensão do endereço final não diz (ex.: HLS
     *  disfarçado). Manda sobre o manifesto da lista e a extensão. */
    val manifesto: String? = null,
    /** Versão mínima do motor que entende esta receita. Receita
     *  baixada que exige motor mais novo que o do aplicativo não
     *  entra: a anterior fica e a tela avisa para atualizar o
     *  aplicativo — nunca quebra a fonte. Ausente = 1. */
    val motorMinimo: Int = 1,
) {
    /**
     * Teto total da resolução: o declarado na receita, nunca abaixo do
     * piso genérico de 20s (régua do Night TV: fonte lenta declara 30s
     * ou 45s, as demais ficam nos 20s). É base do teto de play/teste e
     * prazo que o motor confere entre passos — timeout de passo é outra
     * coisa (um pedido só) e continua no passo.
     */
    val tetoResolucaoMs: Int
        get() = maxOf(TETO_PADRAO_MS, tetoDeclaradoMs ?: 0)


    fun idValido(id: String): Boolean = idRegex.matches(id)

    fun montarEndereco(id: String, modeloEscolhido: String? = null): String {
        require(idValido(id)) { "id fora do padrão da receita $astro" }
        val modeloSimples = requireNotNull(modeloEscolhido ?: modelo) {
            "receita $astro sem pedido simples"
        }
        val codificado = URLEncoder.encode(id, "UTF-8").replace("+", "%20")
        val endereco = modeloSimples.replace("{id}", codificado)
        val host = URL(endereco).host.lowercase()
        require(hostDeclarado(host, dominios)) { "domínio não declarado na receita $astro" }
        return endereco
    }

    companion object {
        /** Versão do motor de receitas deste aplicativo. Sobe só
         *  quando o motor ganha recurso novo que receita futura
         *  pode declarar em `motorMinimo`. */
        const val VERSAO_MOTOR = 2

        /** Piso do teto de resolução de qualquer receita. */
        const val TETO_PADRAO_MS = 20_000

        fun hostDeclarado(host: String, dominios: Set<String>): Boolean {
            val h = host.lowercase()
            return dominios.any { d ->
                if (d.startsWith(".")) h.endsWith(d) && h.length > d.length else h == d
            }
        }

        fun parse(json: String): Receita {
            val raiz = JSONObject(json)
            val pedido = raiz.optJSONObject("pedido")
            val extracao = raiz.optJSONObject("extracao")
            val dominios = mutableSetOf<String>()
            val arrDominios = raiz.getJSONArray("dominios")
            for (i in 0 until arrDominios.length()) {
                dominios += arrDominios.getString(i).lowercase()
            }
            require(dominios.isNotEmpty()) { "receita sem domínios declarados" }
            val rotas = parseRotas(raiz.optJSONArray("rotas"))
            require(pedido != null || rotas.isNotEmpty()) {
                "receita sem pedido simples nem rotas"
            }
            val idVariaveis = listaTextos(raiz.optJSONArray("idVariaveis"))
            require(idVariaveis.all { NOME_VARIAVEL.matches(it) } &&
                idVariaveis.distinct().size == idVariaveis.size) {
                "idVariaveis inválidas"
            }
            val receita = Receita(
                astro = raiz.getString("astro"),
                esquema = raiz.getString("esquema").lowercase(),
                versao = raiz.optInt("versao", 1),
                idRegex = Regex(raiz.getString("idRegex")),
                dominios = dominios,
                modelo = pedido?.optString("modelo")?.takeIf { it.isNotBlank() }
                    ?: pedido?.optJSONArray("modelos")?.let { listaTextos(it).firstOrNull() },
                modelosSimples = pedido?.optJSONArray("modelos")
                    ?.let { listaTextos(it) } ?: emptyList(),
                cabecalhosPedido = mapa(pedido?.optJSONObject("cabecalhos")),
                timeoutMs = (pedido?.optInt("timeoutMs", 10_000) ?: 10_000)
                    .coerceIn(1_000, 45_000),
                extracaoTipo = extracao?.getString("tipo"),
                extracaoCaminho = extracao?.optString("caminho")?.takeIf { it.isNotBlank() },
                extracaoPadrao = extracao?.optString("padrao")?.takeIf { it.isNotBlank() },
                cabecalhosDoItem = extracao?.optString("cabecalhosDoItem")
                    ?.takeIf { it.isNotBlank() },
                cabecalhosPlay = mapa(raiz.optJSONObject("cabecalhosPlay")),
                cacheSegundos = raiz.optLong("cacheSegundos", 0),
                preferirForaDosDominios = extracao?.optBoolean("preferirForaDosDominios", false)
                    ?: false,
                idVariaveis = idVariaveis,
                idMinusculas = listaTextos(raiz.optJSONArray("idMinusculas")).toSet(),
                variaveisDerivadas = parseDerivadas(raiz.optJSONObject("variaveis")),
                rotas = rotas,
                resultadoVariavel = raiz.optJSONObject("resultado")
                    ?.optString("variavel")?.takeIf { it.isNotBlank() } ?: "resultado",
                tetoDeclaradoMs = if (raiz.has("tetoResolucaoMs")) {
                    raiz.optInt("tetoResolucaoMs").coerceIn(1_000, 120_000)
                } else {
                    null
                },
                aoVivo = raiz.optBoolean("aoVivo", false),
                manifesto = raiz.optString("manifesto")
                    .takeIf { it.isNotBlank() }?.trim()?.lowercase(),
                motorMinimo = raiz.optInt("motorMinimo", 1).coerceAtLeast(1),
            )
            // Modelo simples tem que apontar para domínio declarado já no parse.
            for (modelo in receita.modelosSimples.ifEmpty {
                listOfNotNull(receita.modelo)
            }) {
                val hostModelo = URL(modelo.replace("{id}", "0")).host.lowercase()
                require(hostDeclarado(hostModelo, receita.dominios)) {
                    "modelo fora dos domínios declarados (${receita.astro})"
                }
            }
            // Modelos de passo com host literal também são conferidos no
            // parse; modelo que começa com variável só dá para conferir
            // na hora do passo (e o motor confere).
            for (rota in receita.rotas) {
                for (passo in rota.passos) conferirModelos(passo, receita)
            }
            return receita
        }

        private val NOME_VARIAVEL = Regex("^[a-zA-Z][a-zA-Z0-9_]*$")

        private fun conferirModelos(passo: PassoReceita, receita: Receita) {
            require(passo.metodo == "GET" || passo.metodo == "POST") {
                "método não permitido na receita ${receita.astro}: ${passo.metodo}"
            }
            for (modelo in passo.modelos) {
                // Host literal por varredura manual, sem regex: modelo
                // que começa com {variável} não tem host literal aqui.
                val hostLiteral = modelo
                    .takeIf { it.startsWith("http://") || it.startsWith("https://") }
                    ?.substringAfter("://")
                    ?.takeWhile { it != '/' && it != '{' }
                    ?.takeIf { it.isNotEmpty() }
                    ?.lowercase()
                if (hostLiteral != null) {
                    require(hostDeclarado(hostLiteral, receita.dominios)) {
                        "passo ${passo.nome} fora dos domínios declarados (${receita.astro})"
                    }
                }
            }
            for (sub in passo.subpassos) conferirModelos(sub, receita)
        }

        private fun listaTextos(arr: JSONArray?): List<String> {
            if (arr == null) return emptyList()
            return (0 until arr.length()).map { arr.getString(it) }
        }

        private fun parseDerivadas(obj: JSONObject?): Map<String, VariavelDerivada> {
            if (obj == null) return emptyMap()
            val saida = mutableMapOf<String, VariavelDerivada>()
            val chaves = obj.keys()
            while (chaves.hasNext()) {
                val nome = chaves.next()
                val d = obj.getJSONObject(nome)
                saida[nome] = VariavelDerivada(
                    de = d.optString("de").takeIf { it.isNotBlank() },
                    mapa = mapa(d.optJSONObject("mapa")),
                    padrao = if (d.has("padrao")) d.optString("padrao") else null,
                    modelo = d.optString("modelo").takeIf { it.isNotBlank() },
                    sePresente = d.optString("sePresente").takeIf { it.isNotBlank() },
                    primeiraDe = listaTextos(d.optJSONArray("primeiraDe")),
                    mapaContem = mapa(d.optJSONObject("mapaContem")),
                    mapaComecaCom = mapa(d.optJSONObject("mapaComecaCom")),
                    trocaDe = d.optString("trocaDe").takeIf { it.isNotBlank() },
                    trocaPara = if (d.has("trocaPara")) d.optString("trocaPara") else null,
                )
            }
            return saida
        }

        private fun parseRotas(arr: JSONArray?): List<RotaReceita> {
            if (arr == null) return emptyList()
            require(arr.length() in 1..8) { "rotas fora do limite" }
            return (0 until arr.length()).map { i ->
                val rota = arr.getJSONObject(i)
                val quando = parseQuando(rota.optJSONObject("quando"))
                val passosArr = rota.getJSONArray("passos")
                require(passosArr.length() in 1..12) { "passos fora do limite" }
                RotaReceita(
                    quando = quando,
                    cabecalhosPlay = mapa(rota.optJSONObject("cabecalhosPlay")),
                    passos = (0 until passosArr.length()).map {
                        parsePasso(passosArr.getJSONObject(it), nivel = 0)
                    },
                )
            }
        }

        /** Condições "quando" de rota ou passo: variável -> valores aceitos. */
        private fun parseQuando(obj: JSONObject?): Map<String, List<String>> {
            if (obj == null) return emptyMap()
            val quando = mutableMapOf<String, List<String>>()
            val chaves = obj.keys()
            while (chaves.hasNext()) {
                val k = chaves.next()
                val v = obj.opt(k)
                quando[k] = when (v) {
                    is JSONArray -> listaTextos(v)
                    else -> listOf(v.toString())
                }
            }
            return quando
        }

        private fun parsePasso(obj: JSONObject, nivel: Int): PassoReceita {
            require(nivel <= 1) { "subpasso aninhado demais" }
            val modelos = when {
                obj.has("modelos") -> listaTextos(obj.getJSONArray("modelos"))
                obj.has("modelo") -> listOf(obj.getString("modelo"))
                else -> emptyList()
            }
            val extrair = mutableMapOf<String, ExtracaoVar>()
            obj.optJSONObject("extrair")?.let { ex ->
                val chaves = ex.keys()
                while (chaves.hasNext()) {
                    val nome = chaves.next()
                    extrair[nome] = parseExtracao(ex.getJSONObject(nome))
                }
            }
            val subArr = obj.optJSONArray("subpassos")
            require((subArr?.length() ?: 0) <= 8) { "subpassos fora do limite" }
            return PassoReceita(
                nome = obj.optString("nome", "passo"),
                metodo = obj.optString("metodo", "GET").uppercase(),
                modelos = modelos,
                cabecalhos = mapa(obj.optJSONObject("cabecalhos")),
                corpoFormulario = obj.optJSONObject("corpoFormulario")?.let { mapa(it) },
                corpoModelo = obj.optString("corpoModelo").takeIf { it.isNotBlank() },
                tipoConteudo = obj.optString("tipoConteudo").takeIf { it.isNotBlank() },
                timeoutMs = obj.optInt("timeoutMs", 10_000).coerceIn(1_000, 45_000),
                // Tetos do motor 2: passo instável pode declarar até
                // 6 tentativas com espera de até 8s (crescente: base
                // × número da tentativa — 2/4/6/8s com base 2000,
                // margem do resolvedor fixo). O teto total da receita
                // continua mandando: tentativa não passa do prazo.
                repeticoes = obj.optInt("repeticoes", 1).coerceIn(1, 6),
                esperaMs = obj.optLong("esperaMs", 0).coerceIn(0, 8_000),
                esperaCrescente = obj.optBoolean("esperaCrescente", false),
                naoRepetirStatus = listaNumeros(obj.optJSONArray("naoRepetirStatus")).toSet(),
                opcional = obj.optBoolean("opcional", false),
                pularSePresentes = listaTextos(obj.optJSONArray("pularSePresentes")),
                paraCada = obj.optString("paraCada").takeIf { it.isNotBlank() },
                variavelItem = obj.optString("variavelItem", "item"),
                limiteCandidatos = obj.optInt("limiteCandidatos", 3).coerceIn(1, 32),
                subpassos = if (subArr == null) emptyList() else
                    (0 until subArr.length()).map { parsePasso(subArr.getJSONObject(it), nivel + 1) },
                extrair = extrair,
                fonteVariavel = obj.optString("fonteVariavel").takeIf { it.isNotBlank() },
                guardarOrigemEm = obj.optString("guardarOrigemEm").takeIf { it.isNotBlank() },
                guardarEnderecoEm = obj.optString("guardarEnderecoEm").takeIf { it.isNotBlank() },
                variaveisBrutas = listaTextos(obj.optJSONArray("variaveisBrutas")).toSet(),
                validarVariavel = obj.optString("validarVariavel").takeIf { it.isNotBlank() },
                seguirRedirect = obj.optBoolean("seguirRedirect", true),
                quando = parseQuando(obj.optJSONObject("quando")),
                paralelo = obj.optBoolean("paralelo", false),
                paraCadaValores = listaTextos(obj.optJSONArray("paraCadaValores")),
                validarContem = obj.optString("validarContem")
                    .takeIf { it.isNotBlank() },
                hostExtraido = obj.optBoolean("hostExtraido", false),
                mapaChave = obj.optString("mapaChave").takeIf { it.isNotBlank() },
                mapaVariaveis = listaTextos(obj.optJSONArray("mapaVariaveis")),
                mapaValidadeDias = obj.optLong("mapaValidadeDias", 0)
                    .coerceIn(0, 365),
                validarExtraidoVariavel = obj.optJSONObject("validarExtraido")
                    ?.optString("variavel")?.takeIf { it.isNotBlank() },
                validarExtraidoContem = obj.optJSONObject("validarExtraido")
                    ?.optString("contem")?.takeIf { it.isNotBlank() },
                validarExtraidoCabecalhos = mapa(
                    obj.optJSONObject("validarExtraido")
                        ?.optJSONObject("cabecalhos"),
                ),
            )
        }

        private fun listaNumeros(arr: JSONArray?): List<Int> {
            if (arr == null) return emptyList()
            return (0 until arr.length()).map { arr.getInt(it) }
        }

        private val TIPOS_EXTRACAO = setOf(
            "regex", "json", "json-filtro", "json-lista-filtro", "json-streams",
            "json-itens", "pares", "cabecalho",
        )
        private val TRANSFORMACOES = setOf(
            "desescapar-barras", "desescapar-amp", "base64", "desempacotar-packer",
            "url-absoluta", "minusculas",
        )

        private fun parseExtracao(obj: JSONObject): ExtracaoVar {
            val tipo = obj.getString("tipo")
            require(tipo in TIPOS_EXTRACAO) { "extração desconhecida: $tipo" }
            val pre = listaTextos(obj.optJSONArray("preTransformacoes"))
            val pos = listaTextos(obj.optJSONArray("transformacoes"))
            require((pre + pos).all { it in TRANSFORMACOES }) {
                "transformação desconhecida na receita"
            }
            val padrao = obj.optString("padrao").takeIf { it.isNotBlank() }
            require(padrao == null || padrao.length <= 1_000) { "padrão longo demais" }
            return ExtracaoVar(
                tipo = tipo,
                caminho = obj.optString("caminho").takeIf { it.isNotBlank() },
                caminhoModelo = obj.optString("caminhoModelo").takeIf { it.isNotBlank() },
                caminhos = listaTextos(obj.optJSONArray("caminhos")),
                padrao = padrao,
                grupo = obj.optInt("grupo", 1),
                todos = obj.optBoolean("todos", false),
                distintos = obj.optBoolean("distintos", false),
                limite = if (obj.has("limite")) obj.optInt("limite").coerceIn(1, 10) else null,
                chave = obj.optString("chave").takeIf { it.isNotBlank() },
                campoFiltro = obj.optString("campoFiltro").takeIf { it.isNotBlank() },
                valorFiltro = obj.optString("valorFiltro").takeIf { it.isNotBlank() },
                campoValor = obj.optString("campoValor").takeIf { it.isNotBlank() },
                valoresPreferidos = listaTextos(obj.optJSONArray("valoresPreferidos")),
                secaoPadrao = obj.optString("secaoPadrao").takeIf { it.isNotBlank() },
                secaoValor = obj.optString("secaoValor").takeIf { it.isNotBlank() },
                secaoObrigatoria = obj.optBoolean("secaoObrigatoria", false),
                dotAll = obj.optBoolean("dotAll", false),
                opcional = obj.optBoolean("opcional", false),
                padraoValor = if (obj.has("padraoValor")) obj.optString("padraoValor") else null,
                preTransformacoes = pre,
                transformacoes = pos,
                aceitarSeCaminho = obj.optString("aceitarSeCaminho").takeIf { it.isNotBlank() },
                aceitarSeIgual = obj.optString("aceitarSeIgual").takeIf { it.isNotBlank() },
                ignorarValores = listaTextos(obj.optJSONArray("ignorarValores")),
                filtroMinusculas = obj.optBoolean("filtroMinusculas", false),
                camposRotulo = listaTextos(obj.optJSONArray("camposRotulo")),
                audioVariavel = obj.optString("audioVariavel").takeIf { it.isNotBlank() },
                cabecalhosDoItem = obj.optString("cabecalhosDoItem")
                    .takeIf { it.isNotBlank() },
                campoFiltro2 = obj.optString("campoFiltro2").takeIf { it.isNotBlank() },
                valorFiltro2 = obj.optString("valorFiltro2").takeIf { it.isNotBlank() },
                valorContemAlgum = listaTextos(obj.optJSONArray("valorContemAlgum")),
                valorComecaCom = obj.optString("valorComecaCom").takeIf { it.isNotBlank() },
                campos = listaTextos(obj.optJSONArray("campos")),
                excluirSe = mapa(obj.optJSONObject("excluirSe")),
                preferirContem = listaTextos(obj.optJSONArray("preferirContem")),
            )
        }

        private fun mapa(obj: JSONObject?): Map<String, String> {
            if (obj == null) return emptyMap()
            val saida = mutableMapOf<String, String>()
            val chaves = obj.keys()
            while (chaves.hasNext()) {
                val k = chaves.next()
                saida[k] = obj.optString(k)
            }
            return saida
        }

        /** Hash para conferir receita vinda de fora (manifesto da lista). */
        fun sha256(texto: String): String =
            MessageDigest.getInstance("SHA-256")
                .digest(texto.toByteArray(Charsets.UTF_8))
                .joinToString("") { "%02x".format(it) }

        fun conferirHash(texto: String, esperado: String): Boolean =
            sha256(texto).equals(esperado.trim(), ignoreCase = true)
    }
}

/** Variável calculada de outras: mapa de valores, modelo com {var},
 *  primeira presente de uma lista, ou modelo só se outra variável existir. */
data class VariavelDerivada(
    val de: String? = null,
    val mapa: Map<String, String> = emptyMap(),
    val padrao: String? = null,
    val modelo: String? = null,
    val sePresente: String? = null,
    val primeiraDe: List<String> = emptyList(),
    /** Valor pela primeira chave que o texto de [de] contém (sem caixa). */
    val mapaContem: Map<String, String> = emptyMap(),
    /** Valor pela primeira chave que é prefixo do texto de [de] (sem caixa). */
    val mapaComecaCom: Map<String, String> = emptyMap(),
    /** Troca literal de trecho no texto de [de]; sem o trecho, cai no
     *  padrão (ou ausente) — ex.: variante reserva de host da opção. */
    val trocaDe: String? = null,
    val trocaPara: String? = null,
)

data class ExtracaoVar(
    val tipo: String,
    val caminho: String? = null,
    val caminhoModelo: String? = null,
    val caminhos: List<String> = emptyList(),
    val padrao: String? = null,
    val grupo: Int = 1,
    val todos: Boolean = false,
    val distintos: Boolean = false,
    val limite: Int? = null,
    val chave: String? = null,
    val campoFiltro: String? = null,
    val valorFiltro: String? = null,
    val campoValor: String? = null,
    val valoresPreferidos: List<String> = emptyList(),
    val secaoPadrao: String? = null,
    val secaoValor: String? = null,
    val secaoObrigatoria: Boolean = false,
    val dotAll: Boolean = false,
    val opcional: Boolean = false,
    val padraoValor: String? = null,
    val preTransformacoes: List<String> = emptyList(),
    val transformacoes: List<String> = emptyList(),
    val aceitarSeCaminho: String? = null,
    val aceitarSeIgual: String? = null,
    /** Valores que contam como ausência (ex.: marcador de host oculto). */
    val ignorarValores: List<String> = emptyList(),
    /** Comparar campoFiltro sem caixa (rótulo capitalizado na fonte). */
    val filtroMinusculas: Boolean = false,
    /** json-streams: campos de rótulo p/ pontuar áudio/qualidade. */
    val camposRotulo: List<String> = emptyList(),
    /** json-streams: variável com o áudio declarado (dub/leg), se houver. */
    val audioVariavel: String? = null,
    /** json-streams: caminho dos cabeçalhos de play dentro do item escolhido. */
    val cabecalhosDoItem: String? = null,
    /** json-filtro: segundo campo/valor que o item também tem que bater. */
    val campoFiltro2: String? = null,
    val valorFiltro2: String? = null,
    /** Valor aceito só se contém algum destes trechos (ex.: host da lista). */
    val valorContemAlgum: List<String> = emptyList(),
    /** Valor aceito só se começa com este trecho (ex.: "https://"). */
    val valorComecaCom: String? = null,
    /** json-itens: campos guardados de cada item da lista. */
    val campos: List<String> = emptyList(),
    /** json-itens: item fora se campo == valor (ex.: orçamento de risco). */
    val excluirSe: Map<String, String> = emptyMap(),
    /** json-itens: itens cujo valor contém algum trecho vão primeiro
     *  (ordem original mantida dentro de cada grupo). */
    val preferirContem: List<String> = emptyList(),
)

data class PassoReceita(
    val nome: String,
    val metodo: String = "GET",
    /** Modelos alternativos do mesmo passo (domínios reserva): tenta na
     *  ordem, extração incluída. Vazio = passo local sobre fonteVariavel. */
    val modelos: List<String> = emptyList(),
    val cabecalhos: Map<String, String> = emptyMap(),
    val corpoFormulario: Map<String, String>? = null,
    val corpoModelo: String? = null,
    val tipoConteudo: String? = null,
    val timeoutMs: Int = 10_000,
    val repeticoes: Int = 1,
    val esperaMs: Long = 0,
    /** Espera entre tentativas cresce: base × tentativa (1, 2, 3…).
     *  Sem declarar, espera fixa de sempre. Motor 2. */
    val esperaCrescente: Boolean = false,
    val naoRepetirStatus: Set<Int> = emptySet(),
    /** Falha do passo não mata a rota. */
    val opcional: Boolean = false,
    /** Pula o passo se todas estas variáveis já tiverem valor. */
    val pularSePresentes: List<String> = emptyList(),
    /** Itera subpassos sobre a lista desta variável até um candidato fechar. */
    val paraCada: String? = null,
    val variavelItem: String = "item",
    val limiteCandidatos: Int = 3,
    val subpassos: List<PassoReceita> = emptyList(),
    val extrair: Map<String, ExtracaoVar> = emptyMap(),
    val fonteVariavel: String? = null,
    val guardarOrigemEm: String? = null,
    val guardarEnderecoEm: String? = null,
    /** Variáveis renderizadas sem codificação no modelo (ex.: base de URL). */
    val variaveisBrutas: Set<String> = emptySet(),
    /** Passo que só confere se o endereço desta variável responde. */
    val validarVariavel: String? = null,
    val seguirRedirect: Boolean = true,
    /** Passo só roda se as condições baterem (mesma régua da rota);
     *  fora da condição, pula sem falhar — ramo da cadeia. */
    val quando: Map<String, List<String>> = emptyMap(),
    /** paraCada em corrida: candidatos ao mesmo tempo, o primeiro que
     *  fecha vence e os outros são cancelados. Só onde a receita
     *  declarar (pedir em dobro não é neutro para toda fonte). */
    val paralelo: Boolean = false,
    /** Candidatos fixos do paraCada declarados na receita (ex.: a fila
     *  de domínios reserva, par dados+embed por domínio). Dispensa a
     *  lista extraída; [variavelItem] recebe cada valor. */
    val paraCadaValores: List<String> = emptyList(),
    /** Validação exige este trecho no corpo (ex.: "#EXTM3U"), não só
     *  status — manifesto morto não vence a corrida nem entrega. */
    val validarContem: String? = null,
    /** Modelo é endereço inteiro extraído de página de domínio
     *  declarado e o host gira (não dá para declarar): aceita host
     *  público qualquer, barrando literal privado/local. Opt-in por
     *  passo, nunca o padrão. */
    val hostExtraido: Boolean = false,
    /** Cache de mapeamento: chave-modelo + variáveis guardadas. Acerto
     *  fresco pula o passo; só mapeamento estável, nunca endereço
     *  resolvido/token. Validade 0 = sem prazo. */
    val mapaChave: String? = null,
    val mapaVariaveis: List<String> = emptyList(),
    val mapaValidadeDias: Long = 0,
    /** Valida a variável extraída dentro da tentativa do modelo:
     *  manifesto morto faz o passo cair para o próximo modelo
     *  (variante reserva), em vez de só falhar o candidato depois. */
    val validarExtraidoVariavel: String? = null,
    val validarExtraidoContem: String? = null,
    val validarExtraidoCabecalhos: Map<String, String> = emptyMap(),
)

data class RotaReceita(
    /** Condições sobre variáveis (valor na lista; "*" = presente). */
    val quando: Map<String, List<String>> = emptyMap(),
    /** Cabeçalhos de play próprios desta rota (reserva com Referer
     *  diferente da rota principal). Vazio = os da receita. */
    val cabecalhosPlay: Map<String, String> = emptyMap(),
    val passos: List<PassoReceita>,
)

data class Resolucao(
    val endereco: String,
    val cabecalhosPlay: Map<String, String>,
)

/** Pedido de um passo, entregue ao transporte (injetável para teste). */
data class PedidoReceita(
    val metodo: String,
    val endereco: String,
    val cabecalhos: Map<String, String>,
    val corpoFormulario: Map<String, String>? = null,
    val corpoTexto: String? = null,
    val tipoConteudo: String? = null,
    val timeoutMs: Int = 10_000,
    val seguirRedirect: Boolean = true,
    /** Cancelamento da resolução (pré-resolver/corrida). */
    val cancelamento: CancelamentoReceita? = null,
    /** Teto do corpo lido (validação lê só o começo). */
    val limiteCorpoBytes: Int = 8 * 1024 * 1024,
)

data class RespostaReceita(
    val status: Int,
    val corpo: String,
    val cabecalhos: Map<String, List<String>> = emptyMap(),
)

/** Status HTTP de um passo, para a receita poder não repetir certos códigos. */
class HttpStatusReceita(val status: Int) : IOException("HTTP $status")

/**
 * Falha de um passo nomeado da receita, com a causa original. É o que
 * permite ao Testar fontes dizer em qual passo a fonte caiu (embed,
 * gateway, página…) sem expor endereço nem host na tela: o nome do
 * passo é genérico, declarado na receita, nunca o site.
 */
class FalhaPassoReceita(val passo: String, causa: Throwable) :
    IOException("passo $passo falhou", causa)

/**
 * Motor de receita. [buscar] é injetável para teste; no app é o GET real.
 * Tipos de extração do formato simples: "primeiro-http" (caminho JSON),
 * "regex" (grupo 1 do padrão no corpo) e "redirecionamento" (Location).
 * O formato de rotas usa [transportar] (GET/POST, status e cabeçalhos).
 */
class MotorReceita(
    /** Relógio do teto de resolução e dos caches (injetável p/ teste). */
    private val relogioMs: () -> Long = { System.currentTimeMillis() },
    /** Pasta do cache de mapeamento persistente (null = só memória). */
    private val pastaMapas: File? = null,
    private val buscar: (endereco: String, cabecalhos: Map<String, String>, timeoutMs: Int) -> String =
        { endereco, cabecalhos, timeout -> Http.getText(endereco, cabecalhos, timeout) },
    private val buscarRedirect: (endereco: String, cabecalhos: Map<String, String>, timeoutMs: Int) -> String? =
        { endereco, cabecalhos, timeout -> redirectDe(endereco, cabecalhos, timeout) },
    private val transportar: (PedidoReceita) -> RespostaReceita = { pedido ->
        val r = Http.pedido(
            endereco = pedido.endereco,
            metodo = pedido.metodo,
            cabecalhos = pedido.cabecalhos,
            corpoFormulario = pedido.corpoFormulario,
            corpoTexto = pedido.corpoTexto,
            tipoConteudo = pedido.tipoConteudo,
            timeoutMs = pedido.timeoutMs,
            seguirRedirect = pedido.seguirRedirect,
            cancelamento = pedido.cancelamento,
            limiteCorpoBytes = pedido.limiteCorpoBytes,
        )
        RespostaReceita(r.status, r.corpo, r.cabecalhos)
    },
) {
    private data class Entrada(val resolucao: Resolucao, val expiraEmMs: Long)

    /**
     * Cache de resolução compartilhado (detalhe → teste → play usam a
     * mesma instância): LRU por acesso com teto pensado para o
     * projetor de 1 GB — 128 entradas de URL+cabeçalhos, sem
     * crescimento sem fim em sessão longa. Validade até o token do
     * endereço expirar (margem de 2 min), teto de 30 min sem
     * expiração declarada, e cacheSegundos da receita como teto
     * máximo quando declarado. Ao vivo nunca entra.
     */
    private val cache = object : LinkedHashMap<String, Entrada>(64, 0.75f, true) {
        override fun removeEldestEntry(
            eldest: MutableMap.MutableEntry<String, Entrada>,
        ): Boolean = size > MAX_CACHE_RESOLUCAO
    }

    /** Último candidato/modelo que respondeu, por passo (sessão):
     *  domínio em challenge não custa uma tentativa morta por título. */
    private val ultimoBom = ConcurrentHashMap<String, String>()

    /** Cache de mapeamento por receita (arquivo próprio, teto 1.000). */
    private val mapas = ConcurrentHashMap<String, MapaCache>()

    /** Travas listradas: duas resoluções iguais ao mesmo tempo
     *  (pré-resolver + play + teste) resolvem uma vez só; a segunda
     *  espera e acerta o cache. 32 listras, sem mapa sem teto. */
    private val listras = Array(32) { Any() }

    /** A fonte pode entrar no cache/pré-resolver? Ao vivo e canal de
     *  receita mista (id tv/…) ficam fora: endereço gira. */
    fun podeCachear(receita: Receita, id: String): Boolean =
        !receita.aoVivo && !id.trim().lowercase().startsWith("tv/")

    fun resolver(
        receita: Receita,
        id: String,
        entrada: Map<String, String> = emptyMap(),
        cancelamento: CancelamentoReceita? = null,
    ): Resolucao {
        cancelamento?.conferir()
        if (!podeCachear(receita, id)) {
            return resolverSemCache(receita, id, entrada, cancelamento)
        }
        val chaveCache = receita.esquema + "://" + id + "|" +
            entrada.entries.sortedBy { it.key }.joinToString("&") { "${it.key}=${it.value}" }
        val listra = listras[(chaveCache.hashCode() and Int.MAX_VALUE) % listras.size]
        synchronized(listra) {
            synchronized(cache) {
                val entradaCache = cache[chaveCache]
                if (entradaCache != null) {
                    if (entradaCache.expiraEmMs > relogioMs()) {
                        return entradaCache.resolucao
                    }
                    cache.remove(chaveCache)
                }
            }
            cancelamento?.conferir()
            val resolucao = resolverSemCache(receita, id, entrada, cancelamento)
            val expira = validadeCacheMs(receita, resolucao.endereco)
            if (expira > relogioMs()) {
                synchronized(cache) {
                    cache[chaveCache] = Entrada(resolucao, expira)
                }
            }
            return resolucao
        }
    }

    /** Validade do endereço resolvido: token (expires/e/exp, ou s+e)
     *  menos margem; sem token parseável, teto curto. */
    internal fun validadeCacheMs(receita: Receita, endereco: String): Long {
        val agora = relogioMs()
        val token = expiracaoTokenMs(endereco)
        var expira = if (token != null && token > agora) {
            token - MARGEM_TOKEN_MS
        } else {
            agora + TETO_SEM_TOKEN_MS
        }
        if (receita.cacheSegundos > 0) {
            expira = minOf(expira, agora + receita.cacheSegundos * 1000)
        }
        return expira
    }

    /** Expiração declarada na query do endereço, em ms de época.
     *  Varredura manual da query, sem regex. */
    private fun expiracaoTokenMs(endereco: String): Long? {
        val query = endereco.substringAfter('?', "").substringBefore('#')
        if (query.isEmpty()) return null
        val params = mutableMapOf<String, Long>()
        for (par in query.split('&')) {
            val eq = par.indexOf('=')
            if (eq <= 0) continue
            val valor = par.substring(eq + 1).toLongOrNull() ?: continue
            params[par.substring(0, eq).lowercase()] = valor
        }
        fun epochMs(v: Long): Long = if (v > 100_000_000_000L) v else v * 1000
        for (nome in listOf("expires", "exp", "e")) {
            val v = params[nome] ?: continue
            // s (emissão) + e (duração): e pequeno demais para época.
            val emissao = params["s"]
            if (nome == "e" && emissao != null && v < 1_000_000_000L) {
                return epochMs(emissao) + v * 1000
            }
            return epochMs(v)
        }
        return null
    }

    private fun resolverSemCache(
        receita: Receita,
        id: String,
        entrada: Map<String, String>,
        cancelamento: CancelamentoReceita?,
    ): Resolucao = if (receita.rotas.isEmpty()) {
        resolverSimples(receita, id, cancelamento)
    } else {
        resolverRotas(receita, id, entrada, cancelamento)
    }

    private fun resolverSimples(
        receita: Receita,
        id: String,
        cancelamento: CancelamentoReceita?,
    ): Resolucao {
        // Bases reserva na ordem: erro ou extração vazia cai para a
        // próxima base, como nos resolvedores de duas casas.
        val modelos = receita.modelosSimples.ifEmpty { listOfNotNull(receita.modelo) }
        val prazoMs = relogioMs() + receita.tetoResolucaoMs
        var ultimoErro: Throwable? = null
        for (modelo in modelos) {
            try {
                return resolverSimplesModelo(receita, id, modelo, prazoMs, cancelamento)
            } catch (e: Throwable) {
                cancelamento?.conferir()
                ultimoErro = e
            }
        }
        throw IOException("receita ${receita.astro} não resolveu", ultimoErro)
    }

    private fun resolverSimplesModelo(
        receita: Receita,
        id: String,
        modelo: String,
        prazoMs: Long,
        cancelamento: CancelamentoReceita?,
    ): Resolucao {
        val enderecoPedido = receita.montarEndereco(id, modelo)
        val timeoutEfetivo = timeoutEfetivoMs(receita.timeoutMs, prazoMs)
        var cabecalhosItem: Map<String, String> = emptyMap()
        fun buscarComLimite(): String = LimitePedidosRede.executar(
            cancelamento, prazoMs, relogioMs,
        ) {
            buscar(enderecoPedido, receita.cabecalhosPedido, timeoutEfetivo)
        }
        val resolvido = when (receita.extracaoTipo) {
            "primeiro-http" -> {
                val corpo = buscarComLimite()
                val achado = extrairPrimeiroHttpComItem(
                    corpo,
                    receita.extracaoCaminho ?: "$.streams[*].url",
                    if (receita.preferirForaDosDominios) receita.dominios else emptySet(),
                )
                if (achado != null && receita.cabecalhosDoItem != null) {
                    cabecalhosItem = cabecalhosDoItem(achado.second, receita.cabecalhosDoItem)
                }
                achado?.first
            }
            "regex" -> {
                val corpo = buscarComLimite()
                val padrao = receita.extracaoPadrao
                    ?: throw IOException("receita ${receita.astro} sem padrão")
                runCatching { Regex(padrao) }.getOrNull()
                    ?.find(corpo)?.groupValues?.getOrNull(1)
                    ?.takeIf { it.startsWith("http") }
            }
            "redirecionamento" -> LimitePedidosRede.executar(
                cancelamento, prazoMs, relogioMs,
            ) {
                buscarRedirect(enderecoPedido, receita.cabecalhosPedido, timeoutEfetivo)
            }?.takeIf { it.startsWith("http") }
            else -> throw IOException("extração desconhecida: ${receita.extracaoTipo}")
        } ?: throw IOException("receita ${receita.astro} não achou endereço")
        // Cabeçalhos do item escolhido vencem os fixos da receita.
        return Resolucao(resolvido, receita.cabecalhosPlay + cabecalhosItem)
    }

    /** Timeout do salto limitado pelo que resta do teto total. */
    private fun timeoutEfetivoMs(timeoutPassoMs: Int, prazoMs: Long): Int {
        val restante = prazoMs - relogioMs()
        if (restante <= 0) {
            throw IOException("prazo da resolução estourado antes do pedido")
        }
        return minOf(timeoutPassoMs.toLong(), restante).toInt().coerceAtLeast(1)
    }

    // --- formato de rotas -------------------------------------------------

    /** Estado de uma resolução por rotas: variáveis, listas e cookies. */
    private class EstadoRota(
        val receita: Receita,
        val vars: MutableMap<String, String>,
        val listas: MutableMap<String, List<String>> = mutableMapOf(),
        /** Cookies por host, só durante esta resolução. */
        val cookies: MutableMap<String, MutableMap<String, String>> = mutableMapOf(),
        /** Contador compartilhado entre ramos da corrida: o teto de
         *  pedidos é da resolução inteira, não de cada candidato. */
        val pedidos: AtomicInteger = AtomicInteger(0),
        /** Cabeçalhos de play do item escolhido (json-streams). */
        var cabecalhosItem: Map<String, String> = emptyMap(),
        /** Prazo do teto total da resolução (relógio do motor). */
        val prazoMs: Long = Long.MAX_VALUE,
        val cancelamento: CancelamentoReceita? = null,
        /** Chaves de mapeamento usadas (para invalidar se tudo falhar:
         *  mapeamento velho não pode travar a fonte para sempre). */
        val mapasUsados: MutableSet<String> =
            ConcurrentHashMap.newKeySet(),
    ) {
        fun copiar(
            cancelamentoNovo: CancelamentoReceita? = cancelamento,
        ): EstadoRota = EstadoRota(
            receita,
            vars.toMutableMap(),
            listas.toMutableMap(),
            cookies.mapValues { it.value.toMutableMap() }.toMutableMap(),
            pedidos,
            cabecalhosItem,
            prazoMs,
            cancelamentoNovo,
            mapasUsados,
        )

        fun absorver(outro: EstadoRota) {
            vars.clear(); vars.putAll(outro.vars)
            listas.clear(); listas.putAll(outro.listas)
            cookies.clear(); cookies.putAll(outro.cookies)
            cabecalhosItem = outro.cabecalhosItem
        }
    }

    private fun resolverRotas(
        receita: Receita,
        id: String,
        entrada: Map<String, String>,
        cancelamento: CancelamentoReceita?,
    ): Resolucao {
        val vars = mutableMapOf<String, String>()
        vars.putAll(entrada)
        vars["id"] = id
        val match = receita.idRegex.matchEntire(id.trim())
            ?: throw IOException("id fora do padrão da receita ${receita.astro}")
        receita.idVariaveis.forEachIndexed { i, nome ->
            val valor = match.groupValues.getOrNull(i + 1)?.takeIf { it.isNotEmpty() }
            if (valor != null) {
                vars[nome] = if (nome in receita.idMinusculas) valor.lowercase() else valor
            }
        }
        val prazoMs = relogioMs() + receita.tetoResolucaoMs
        var ultimoErro: Throwable? = null
        val mapasUsados = ConcurrentHashMap.newKeySet<String>()
        for (rota in receita.rotas) {
            cancelamento?.conferir()
            val estado = EstadoRota(
                receita, vars.toMutableMap(),
                prazoMs = prazoMs, cancelamento = cancelamento,
                mapasUsados = mapasUsados,
            )
            if (!quandoBate(rota, estado)) continue
            try {
                for (passo in rota.passos) executarPasso(passo, estado)
                conferirPrazo(estado)
                val endereco = resolverVariavel(receita.resultadoVariavel, estado)
                    ?.takeIf { it.startsWith("http://") || it.startsWith("https://") }
                    ?: throw IOException("receita ${receita.astro} sem endereço final")
                val cabecalhos = mutableMapOf<String, String>()
                val modelosCabecalho = rota.cabecalhosPlay
                    .ifEmpty { receita.cabecalhosPlay }
                for ((k, modelo) in modelosCabecalho) {
                    runCatching { renderizar(modelo, estado, codificar = false, brutas = emptySet()) }
                        .getOrNull()?.let { cabecalhos[k] = it }
                }
                // Cabeçalhos do item escolhido vencem os fixos da receita.
                return Resolucao(endereco, cabecalhos + estado.cabecalhosItem)
            } catch (e: Throwable) {
                ultimoErro = e
            }
        }
        // Tudo falhou usando mapeamento guardado: invalida para a
        // próxima tentativa buscar fresco em vez de repetir o velho.
        if (mapasUsados.isNotEmpty() && cancelamento?.cancelado != true) {
            val mapa = mapaDa(receita)
            for (chave in mapasUsados) mapa.remover(chave)
        }
        throw IOException("receita ${receita.astro} não resolveu", ultimoErro)
    }

    private fun mapaDa(receita: Receita): MapaCache =
        mapas.computeIfAbsent(receita.esquema) {
            MapaCache(pastaMapas?.let { File(it, "${receita.esquema}.mapa") })
        }

    private fun quandoBate(rota: RotaReceita, estado: EstadoRota): Boolean =
        quandoBate(rota.quando, estado)

    private fun quandoBate(
        quando: Map<String, List<String>>,
        estado: EstadoRota,
    ): Boolean = quando.all { (nome, valores) ->
        val atual = resolverVariavel(nome, estado)
        valores.any { it == "*" && atual != null || it == atual }
    }

    /** Teto total da resolução estourado: falha honesta, próxima fonte. */
    private fun conferirPrazo(estado: EstadoRota) {
        estado.cancelamento?.conferir()
        if (relogioMs() > estado.prazoMs) {
            throw IOException(
                "receita ${estado.receita.astro} estourou o teto de " +
                    "${estado.receita.tetoResolucaoMs / 1000}s de resolução",
            )
        }
    }

    /** Valor da variável, calculando derivada se preciso (sem guardar:
     *  derivada de variável extraída depois tem que refletir o valor novo). */
    private fun resolverVariavel(
        nome: String,
        estado: EstadoRota,
        visitadas: Set<String> = emptySet(),
    ): String? {
        estado.vars[nome]?.takeIf { it.isNotEmpty() }?.let { return it }
        if (nome in visitadas) return null
        val derivada = estado.receita.variaveisDerivadas[nome] ?: return null
        val vistas = visitadas + nome
        if (derivada.primeiraDe.isNotEmpty()) {
            for (outra in derivada.primeiraDe) {
                resolverVariavel(outra, estado, vistas)?.let { return it }
            }
            return derivada.padrao
        }
        if (derivada.sePresente != null) {
            return if (resolverVariavel(derivada.sePresente, estado, vistas) != null) {
                derivada.modelo?.let {
                    runCatching { renderizar(it, estado, codificar = false, brutas = emptySet(), vistas) }
                        .getOrNull()
                }
            } else {
                derivada.padrao
            }
        }
        if (derivada.modelo != null) {
            return runCatching {
                renderizar(derivada.modelo, estado, codificar = false, brutas = emptySet(), vistas)
            }.getOrNull() ?: derivada.padrao
        }
        val base = derivada.de?.let { resolverVariavel(it, estado, vistas) }
        if (base == null) return derivada.padrao
        if (derivada.trocaDe != null) {
            return if (base.contains(derivada.trocaDe)) {
                base.replace(derivada.trocaDe, derivada.trocaPara.orEmpty())
            } else {
                derivada.padrao
            }
        }
        if (derivada.mapaComecaCom.isNotEmpty()) {
            return derivada.mapaComecaCom.entries
                .firstOrNull { base.startsWith(it.key, ignoreCase = true) }?.value
                ?: derivada.padrao
        }
        if (derivada.mapaContem.isNotEmpty()) {
            return derivada.mapaContem.entries
                .firstOrNull { base.contains(it.key, ignoreCase = true) }?.value
                ?: derivada.padrao
        }
        return if (derivada.mapa.isEmpty()) base else derivada.mapa[base] ?: derivada.padrao
    }

    /**
     * Substitui {nome} no modelo por varredura manual de texto, sem
     * regex. Motivo provado no aparelho (v0.2.5, print do Williams):
     * a regex antiga de placeholder tinha a chave de fechamento solta,
     * que o motor JVM dos testes aceita, mas o ICU do Android rejeita
     * com PatternSyntaxException — derrubava play e Testar fontes em
     * todos os títulos e, com a retomada automática, a abertura.
     * Nome válido: letra seguida de letras/dígitos/_. Chave que não
     * forma placeholder válido fica como texto comum.
     */
    private fun renderizar(
        modelo: String,
        estado: EstadoRota,
        codificar: Boolean,
        brutas: Set<String>,
        visitadas: Set<String> = emptySet(),
    ): String {
        val saida = StringBuilder(modelo.length)
        var i = 0
        while (i < modelo.length) {
            val abre = modelo.indexOf('{', i)
            if (abre < 0) {
                saida.append(modelo, i, modelo.length)
                break
            }
            val nome = nomePlaceholderEm(modelo, abre)
            if (nome == null) {
                saida.append(modelo, i, abre + 1)
                i = abre + 1
                continue
            }
            saida.append(modelo, i, abre)
            val valor = resolverVariavel(nome, estado, visitadas)
                ?: throw IOException("variável ausente na receita: $nome")
            saida.append(
                if (codificar && nome !in brutas) {
                    URLEncoder.encode(valor, "UTF-8").replace("+", "%20")
                } else {
                    valor
                },
            )
            i = abre + nome.length + 2
        }
        return saida.toString()
    }


    private fun executarPasso(passo: PassoReceita, estado: EstadoRota) {
        if (passo.quando.isNotEmpty() && !quandoBate(passo.quando, estado)) return
        conferirPrazo(estado)
        if (passo.pularSePresentes.isNotEmpty() &&
            passo.pularSePresentes.all { resolverVariavel(it, estado) != null }
        ) {
            return
        }
        // Cache de mapeamento: acerto fresco restaura as variáveis e
        // pula o passo (busca/página do título não se repete).
        val chaveMapa = passo.mapaChave?.let { modelo ->
            runCatching {
                renderizar(modelo, estado, codificar = false, brutas = emptySet())
            }.getOrNull()
        }
        if (chaveMapa != null && passo.mapaVariaveis.isNotEmpty()) {
            val guardado = mapaDa(estado.receita)
                .ler(chaveMapa, passo.mapaValidadeDias, relogioMs())
            if (guardado != null) {
                estado.vars.putAll(guardado)
                estado.mapasUsados += chaveMapa
                return
            }
        }
        try {
            when {
                passo.paraCada != null || passo.paraCadaValores.isNotEmpty() ->
                    executarParaCada(passo, estado)
                passo.validarVariavel != null -> executarValidacao(passo, estado)
                else -> executarPedido(passo, estado)
            }
        } catch (e: Throwable) {
            if (passo.opcional) return
            // Nomeia o passo que caiu (o mais interno vence: subpasso
            // já nomeado não é renomeado pelo paraCada que o contém).
            // Cancelamento sobe como está, sem virar falha de passo.
            if (e is FalhaPassoReceita || estado.cancelamento?.cancelado == true) {
                throw e
            }
            throw FalhaPassoReceita(passo.nome, e)
        }
        if (chaveMapa != null && passo.mapaVariaveis.isNotEmpty()) {
            val valores = passo.mapaVariaveis.mapNotNull { nome ->
                estado.vars[nome]?.takeIf { it.isNotEmpty() }?.let { nome to it }
            }.toMap()
            if (valores.isNotEmpty()) {
                mapaDa(estado.receita).guardar(chaveMapa, valores, relogioMs())
                // Se o resto da resolução falhar, invalida também o
                // recém-guardado: a próxima tentativa busca fresco.
                estado.mapasUsados += chaveMapa
            }
        }
    }

    /** Espera entre repetições que respeita cancelamento. */
    private fun esperar(esperaMs: Long, estado: EstadoRota) {
        var restante = esperaMs
        while (restante > 0) {
            estado.cancelamento?.conferir()
            val fatia = minOf(restante, 50L)
            Thread.sleep(fatia)
            restante -= fatia
        }
    }

    /** Espera antes da próxima tentativa: fixa, ou crescente
     *  (base × tentativa que acabou de falhar) se a receita declarar. */
    private fun esperaEntreTentativas(passo: PassoReceita, tentativa: Int): Long =
        if (passo.esperaCrescente) passo.esperaMs * tentativa else passo.esperaMs

    /** Último que respondeu vai primeiro (sessão), resto na ordem. */
    private fun ordenarUltimoBom(
        passo: PassoReceita,
        candidatos: List<String>,
    ): List<String> {
        if (candidatos.size < 2) return candidatos
        val chave = passo.nome + "|" + candidatos.toSet().hashCode()
        val bom = ultimoBom[chave] ?: return candidatos
        if (bom !in candidatos) return candidatos
        return listOf(bom) + candidatos.filter { it != bom }
    }

    private fun lembrarBom(passo: PassoReceita, candidatos: List<String>, bom: String) {
        if (candidatos.size < 2) return
        ultimoBom[passo.nome + "|" + candidatos.toSet().hashCode()] = bom
    }

    private fun executarParaCada(passo: PassoReceita, estado: EstadoRota) {
        val candidatosBrutos = if (passo.paraCadaValores.isNotEmpty()) {
            passo.paraCadaValores
        } else {
            val nomeLista = passo.paraCada
                ?: throw IOException("passo ${passo.nome} sem lista de candidatos")
            estado.listas[nomeLista] ?: listOfNotNull(estado.vars[nomeLista])
        }
        val candidatos = ordenarUltimoBom(
            passo, candidatosBrutos.take(passo.limiteCandidatos),
        )
        if (candidatos.isEmpty()) {
            throw IOException("passo ${passo.nome} sem candidatos")
        }
        if (passo.paralelo && candidatos.size > 1) {
            executarParaCadaParalelo(passo, estado, candidatos)
            return
        }
        var ultimoErro: Throwable? = null
        for (candidato in candidatos) {
            estado.cancelamento?.conferir()
            val tentativa = estado.copiar()
            tentativa.vars[passo.variavelItem] = candidato
            try {
                for (sub in passo.subpassos) executarPasso(sub, tentativa)
                estado.absorver(tentativa)
                lembrarBom(passo, candidatos, candidato)
                return
            } catch (e: Throwable) {
                estado.cancelamento?.conferir()
                ultimoErro = e
            }
        }
        throw IOException("passo ${passo.nome} esgotou os candidatos", ultimoErro)
    }

    /**
     * Corrida de candidatos (só onde a receita declara): todos ao
     * mesmo tempo em threads próprias, o primeiro que fecha vence e
     * os outros são cancelados (sinal + desconecta pedido em voo).
     * Todos falhando, sobe o último erro. O teto global de pedidos
     * simultâneos e o contador compartilhado seguram o aparelho fraco.
     */
    private fun executarParaCadaParalelo(
        passo: PassoReceita,
        estado: EstadoRota,
        candidatos: List<String>,
    ) {
        val vencedor = AtomicReference<Pair<String, EstadoRota>?>(null)
        val ultimoErro = AtomicReference<Throwable?>(null)
        val restantes = AtomicInteger(candidatos.size)
        val fim = CountDownLatch(1)
        val cancelamentos = candidatos.map {
            estado.cancelamento?.filho() ?: CancelamentoReceita()
        }
        val threads = candidatos.mapIndexed { indice, candidato ->
            Thread {
                val tentativa = estado.copiar(cancelamentos[indice])
                tentativa.vars[passo.variavelItem] = candidato
                try {
                    for (sub in passo.subpassos) executarPasso(sub, tentativa)
                    if (vencedor.compareAndSet(null, candidato to tentativa)) {
                        fim.countDown()
                    }
                } catch (e: Throwable) {
                    ultimoErro.set(e)
                } finally {
                    if (restantes.decrementAndGet() == 0) fim.countDown()
                }
            }.apply {
                isDaemon = true
                name = "receita-candidato"
            }
        }
        threads.forEach { it.start() }
        val esperaMs = (estado.prazoMs - relogioMs()).coerceAtLeast(1)
        fim.await(esperaMs, TimeUnit.MILLISECONDS)
        val ganho = vencedor.get()
        // Perdedores cancelados de verdade; quem já fechou não é tocado.
        cancelamentos.forEachIndexed { indice, cancelamento ->
            if (ganho == null || candidatos[indice] != ganho.first) {
                cancelamento.cancelar()
            }
        }
        threads.forEach { it.interrupt() }
        estado.cancelamento?.conferir()
        if (ganho != null) {
            estado.absorver(ganho.second)
            lembrarBom(passo, candidatos, ganho.first)
            return
        }
        throw IOException(
            "passo ${passo.nome} esgotou os candidatos", ultimoErro.get(),
        )
    }

    /** Confere se o endereço final responde (e, se a receita declarar,
     *  se o corpo é manifesto de verdade). Host livre aqui porque é o
     *  endereço que o player tocaria de qualquer jeito; literal
     *  privado/local continua barrado. Só opt-in por receita: token
     *  de uso único não pode ser queimado por validação genérica. */
    private fun executarValidacao(passo: PassoReceita, estado: EstadoRota) {
        val endereco = resolverVariavel(passo.validarVariavel!!, estado)
            ?: throw IOException("passo ${passo.nome} sem endereço para validar")
        val url = URL(endereco)
        require(url.protocol == "http" || url.protocol == "https") { "endereço inválido" }
        require(!hostPrivado(url.host)) { "endereço local não validável" }
        val cabecalhos = passo.cabecalhos.mapValues { (_, modelo) ->
            renderizar(modelo, estado, codificar = false, brutas = emptySet())
        }
        var ultimoErro: Exception? = null
        repeat(passo.repeticoes) { tentativa ->
            conferirPrazo(estado)
            try {
                if (estado.pedidos.incrementAndGet() > MAX_PEDIDOS) {
                    throw IOException(
                        "receita ${estado.receita.astro} passou do teto de pedidos",
                    )
                }
                val resposta = LimitePedidosRede.executar(
                    estado.cancelamento, estado.prazoMs, relogioMs,
                ) {
                    transportar(
                        PedidoReceita(
                            metodo = "GET",
                            endereco = endereco,
                            cabecalhos = cabecalhos + ("Range" to "bytes=0-1023"),
                            timeoutMs = timeoutEfetivoMs(
                                passo.timeoutMs, estado.prazoMs,
                            ),
                            cancelamento = estado.cancelamento,
                            limiteCorpoBytes = 64 * 1024,
                        ),
                    )
                }
                if (resposta.status !in 200..399) {
                    throw HttpStatusReceita(resposta.status)
                }
                if (passo.validarContem != null &&
                    !resposta.corpo.contains(passo.validarContem)
                ) {
                    throw IOException(
                        "passo ${passo.nome}: manifesto sem ${passo.validarContem}",
                    )
                }
                return
            } catch (e: Exception) {
                estado.cancelamento?.conferir()
                ultimoErro = e
                if (e is HttpStatusReceita && e.status in passo.naoRepetirStatus) throw e
                if (tentativa < passo.repeticoes - 1 && passo.esperaMs > 0) {
                    esperar(esperaEntreTentativas(passo, tentativa + 1), estado)
                }
            }
        }
        throw ultimoErro ?: IOException("passo ${passo.nome} não validou")
    }

    private fun hostPrivado(host: String): Boolean {
        val h = host.lowercase()
        if (h == "localhost" || h.endsWith(".local")) return true
        val partes = h.split('.').map { it.toIntOrNull() }
        if (partes.size != 4 || partes.any { it == null }) return false
        val a = partes[0]!!; val b = partes[1]!!
        return a == 10 || a == 127 || (a == 172 && b in 16..31) ||
            (a == 192 && b == 168) || (a == 169 && b == 254) || a == 0
    }

    private fun executarPedido(passo: PassoReceita, estado: EstadoRota) {
        // Passo local: extrai de uma variável já obtida, sem rede.
        if (passo.modelos.isEmpty()) {
            val fonte = passo.fonteVariavel?.let { resolverVariavel(it, estado) }
                ?: throw IOException("passo ${passo.nome} sem modelo nem fonte")
            aplicarExtracoes(passo, fonte, emptyMap(), estado)
            return
        }
        val modelos = ordenarUltimoBom(passo, passo.modelos)
        var ultimoErro: Exception? = null
        for (modelo in modelos) {
            var tentativa = 0
            while (tentativa < passo.repeticoes) {
                tentativa++
                try {
                    executarPedidoModelo(passo, modelo, estado)
                    lembrarBom(passo, passo.modelos, modelo)
                    return
                } catch (e: Exception) {
                    estado.cancelamento?.conferir()
                    ultimoErro = e
                    if (e is HttpStatusReceita && e.status in passo.naoRepetirStatus) break
                    if (tentativa < passo.repeticoes && passo.esperaMs > 0) {
                        esperar(esperaEntreTentativas(passo, tentativa), estado)
                    }
                }
            }
        }
        throw ultimoErro ?: IOException("passo ${passo.nome} falhou")
    }

    private fun executarPedidoModelo(passo: PassoReceita, modelo: String, estado: EstadoRota) {
        conferirPrazo(estado)
        if (estado.pedidos.incrementAndGet() > MAX_PEDIDOS) {
            throw IOException("receita ${estado.receita.astro} passou do teto de pedidos")
        }
        // Modelo que é só {variável} é endereço inteiro extraído: cru.
        val endereco = if (ehPlaceholderUnico(modelo.trim())) {
            renderizar(modelo.trim(), estado, codificar = false, brutas = emptySet())
        } else {
            renderizar(modelo, estado, codificar = true, brutas = passo.variaveisBrutas)
        }
        val url = URL(endereco)
        require(url.protocol == "http" || url.protocol == "https") { "endereço inválido" }
        if (passo.hostExtraido && ehPlaceholderUnico(modelo.trim())) {
            // Endereço extraído de página de domínio declarado, host
            // que gira: exceção mínima e declarada no passo; literal
            // privado/local continua barrado, falha é honesta.
            require(!hostPrivado(url.host)) { "endereço local não permitido" }
        } else {
            require(Receita.hostDeclarado(url.host, estado.receita.dominios)) {
                "passo ${passo.nome} fora dos domínios declarados (${estado.receita.astro})"
            }
        }
        // Origem do modelo tentado, para Referer acompanhar a base
        // reserva que está sendo tentada (não a primeira da lista).
        estado.vars["origemModelo"] = "${url.protocol}://${url.host}"
        val cabecalhos = passo.cabecalhos.mapValues { (_, valorModelo) ->
            renderizar(valorModelo, estado, codificar = false, brutas = emptySet())
        }.toMutableMap()
        estado.cookies[url.host.lowercase()]?.takeIf { it.isNotEmpty() }?.let { jar ->
            if (cabecalhos.keys.none { it.equals("Cookie", ignoreCase = true) }) {
                cabecalhos["Cookie"] = jar.entries.joinToString("; ") { "${it.key}=${it.value}" }
            }
        }
        val resposta = LimitePedidosRede.executar(
            estado.cancelamento, estado.prazoMs, relogioMs,
        ) {
            transportar(
                PedidoReceita(
                    metodo = passo.metodo,
                    endereco = endereco,
                    cabecalhos = cabecalhos,
                    corpoFormulario = passo.corpoFormulario?.mapValues { (_, valorModelo) ->
                        renderizar(valorModelo, estado, codificar = false, brutas = emptySet())
                    },
                    corpoTexto = passo.corpoModelo?.let {
                        renderizar(it, estado, codificar = false, brutas = emptySet())
                    },
                    tipoConteudo = passo.tipoConteudo,
                    timeoutMs = timeoutEfetivoMs(passo.timeoutMs, estado.prazoMs),
                    seguirRedirect = passo.seguirRedirect,
                    cancelamento = estado.cancelamento,
                ),
            )
        }
        guardarCookies(url.host.lowercase(), resposta.cabecalhos, estado)
        val statusOk = resposta.status in 200..299 ||
            (!passo.seguirRedirect && resposta.status in 300..399)
        if (!statusOk) throw HttpStatusReceita(resposta.status)
        passo.guardarOrigemEm?.let {
            estado.vars[it] = "${url.protocol}://${url.host}"
        }
        passo.guardarEnderecoEm?.let { estado.vars[it] = endereco }
        aplicarExtracoes(passo, resposta.corpo, resposta.cabecalhos, estado)
        if (passo.validarExtraidoVariavel != null) {
            executarValidacao(
                PassoReceita(
                    nome = passo.nome + "-validar",
                    cabecalhos = passo.validarExtraidoCabecalhos,
                    timeoutMs = passo.timeoutMs,
                    validarVariavel = passo.validarExtraidoVariavel,
                    validarContem = passo.validarExtraidoContem,
                ),
                estado,
            )
        }
    }

    private fun guardarCookies(
        host: String,
        cabecalhos: Map<String, List<String>>,
        estado: EstadoRota,
    ) {
        val setCookies = cabecalhos.entries
            .filter { it.key.equals("Set-Cookie", ignoreCase = true) }
            .flatMap { it.value }
        if (setCookies.isEmpty()) return
        val jar = estado.cookies.getOrPut(host) { mutableMapOf() }
        for (bruto in setCookies) {
            val par = bruto.substringBefore(';').trim()
            val eq = par.indexOf('=')
            if (eq > 0) jar[par.substring(0, eq).trim()] = par.substring(eq + 1).trim()
        }
    }

    private fun aplicarExtracoes(
        passo: PassoReceita,
        corpo: String,
        cabecalhosResposta: Map<String, List<String>>,
        estado: EstadoRota,
    ) {
        for ((nome, extracao) in passo.extrair) {
            val valor = extrairValor(extracao, corpo, cabecalhosResposta, estado)
            when {
                valor is List<*> -> {
                    @Suppress("UNCHECKED_CAST")
                    estado.listas[nome] = valor as List<String>
                }
                valor is String -> estado.vars[nome] = valor
                extracao.padraoValor != null -> estado.vars[nome] = extracao.padraoValor
                extracao.opcional -> Unit
                else -> throw IOException(
                    "passo ${passo.nome} não extraiu $nome (${estado.receita.astro})",
                )
            }
        }
    }

    /** Extrai uma variável do corpo: String, List<String> ou null. */
    private fun extrairValor(
        extracao: ExtracaoVar,
        corpo: String,
        cabecalhosResposta: Map<String, List<String>>,
        estado: EstadoRota,
    ): Any? {
        var fonte = corpo
        for (t in extracao.preTransformacoes) {
            fonte = aplicarTransformacao(t, fonte) ?: return null
        }
        if (extracao.aceitarSeCaminho != null) {
            val conferido = valoresJson(fonte, extracao.aceitarSeCaminho)
                .firstNotNullOfOrNull { textoDe(it) }
            if (conferido != extracao.aceitarSeIgual) return null
        }
        val bruto: Any? = when (extracao.tipo) {
            "regex" -> extrairRegex(extracao, fonte, estado)
            "json" -> {
                val caminhos = extracao.caminhos.ifEmpty {
                    listOfNotNull(
                        extracao.caminhoModelo?.let {
                            renderizar(it, estado, codificar = false, brutas = emptySet())
                        } ?: extracao.caminho,
                    )
                }
                caminhos.firstNotNullOfOrNull { caminho ->
                    valoresJson(fonte, caminho).firstNotNullOfOrNull { textoDe(it) }
                }
            }
            "json-filtro", "json-lista-filtro" -> extrairJsonFiltro(extracao, fonte, estado)
            "json-itens" -> extrairJsonItens(extracao, fonte)
            "json-streams" -> extrairJsonStreams(extracao, fonte, estado)
            "pares" -> {
                val caminhoPares = extracao.caminhoModelo?.let {
                    renderizar(it, estado, codificar = false, brutas = emptySet())
                } ?: extracao.caminho
                val texto = caminhoPares?.let { caminho ->
                    valoresJson(fonte, caminho).firstNotNullOfOrNull { textoDe(it) }
                } ?: fonte
                val chave = extracao.chave ?: return null
                texto.replace("&amp;", "&").split('&').firstNotNullOfOrNull { par ->
                    val eq = par.indexOf('=')
                    if (eq > 0 && par.substring(0, eq).trim() == chave) {
                        runCatching {
                            URLDecoder.decode(par.substring(eq + 1).trim(), "UTF-8")
                        }.getOrNull()
                    } else {
                        null
                    }
                }?.takeIf { it.isNotBlank() && it !in extracao.ignorarValores }
            }
            "cabecalho" -> {
                val nome = extracao.chave ?: return null
                cabecalhosResposta.entries
                    .firstOrNull { it.key.equals(nome, ignoreCase = true) }
                    ?.value?.firstOrNull()?.takeIf { it.isNotBlank() }
            }
            else -> null
        }
        if (bruto == null) return null
        if (bruto is List<*>) {
            val transformados = bruto.filterIsInstance<String>().mapNotNull { item ->
                var atual: String? = item
                for (t in extracao.transformacoes) {
                    atual = atual?.let { aplicarTransformacao(t, it) }
                }
                atual?.takeIf { it.isNotBlank() }
            }
            return transformados.takeIf { it.isNotEmpty() }
        }
        var atual: String? = bruto as String
        for (t in extracao.transformacoes) {
            atual = atual?.let { aplicarTransformacao(t, it) }
        }
        return atual?.trim()?.takeIf { it.isNotEmpty() }
    }

    private fun extrairRegex(
        extracao: ExtracaoVar,
        fonte: String,
        estado: EstadoRota,
    ): Any? {
        val padrao = extracao.padrao ?: return null
        val opcoes = if (extracao.dotAll) setOf(RegexOption.DOT_MATCHES_ALL) else emptySet()
        // Padrão que o motor do aparelho rejeita (sintaxe ICU) vira
        // extração vazia: a rota falha com motivo, o app não fecha.
        val regex = runCatching { Regex(padrao, opcoes) }.getOrNull() ?: return null
        // Textos candidatos: seção preferida primeiro, outras depois;
        // seção obrigatória não cai para outra (não trocar de aba/áudio).
        val textos: List<String> = if (extracao.secaoPadrao != null) {
            val regexSecao = runCatching {
                Regex(extracao.secaoPadrao, setOf(RegexOption.DOT_MATCHES_ALL))
            }.getOrNull() ?: return null
            val secoes = regexSecao.findAll(fonte)
                .map { it.groupValues.getOrNull(1).orEmpty() to it.groupValues.getOrNull(2).orEmpty() }
                .toList()
            val preferida = extracao.secaoValor?.let {
                runCatching { renderizar(it, estado, codificar = false, brutas = emptySet()) }
                    .getOrNull()
            }
            val ordenadas = secoes.sortedByDescending { it.first == preferida }
            val escolhidas = if (extracao.secaoObrigatoria) {
                ordenadas.filter { it.first == preferida }
            } else {
                ordenadas
            }
            if (escolhidas.isEmpty() && !extracao.secaoObrigatoria) {
                listOf(fonte)
            } else {
                escolhidas.map { it.second }
            }
        } else {
            listOf(fonte)
        }
        if (extracao.todos) {
            for (texto in textos) {
                var achados = regex.findAll(texto)
                    .mapNotNull { it.groupValues.getOrNull(extracao.grupo)?.takeIf { v -> v.isNotBlank() } }
                    .toList()
                if (extracao.distintos) achados = achados.distinct()
                extracao.limite?.let { achados = achados.take(it) }
                if (achados.isNotEmpty()) return achados
            }
            return null
        }
        for (texto in textos) {
            regex.find(texto)?.groupValues?.getOrNull(extracao.grupo)
                ?.takeIf { it.isNotBlank() }?.let { return it }
        }
        return null
    }

    private fun extrairJsonFiltro(
        extracao: ExtracaoVar,
        fonte: String,
        estado: EstadoRota,
    ): Any? {
        val caminho = extracao.caminho ?: return null
        val campoFiltro = extracao.campoFiltro ?: return null
        val campoValor = extracao.campoValor ?: return null
        val alvo2 = extracao.valorFiltro2?.let {
            renderizar(it, estado, codificar = false, brutas = emptySet())
        }
        val itens = valoresJson(fonte, caminho).filterIsInstance<JSONObject>()
            .filter { item ->
                // Segundo filtro (ex.: mesmo código, tipo certo): item que
                // não bate nos dois não é candidato, mesmo vindo primeiro.
                extracao.campoFiltro2 == null || alvo2 == null ||
                    textoDe(item.opt(extracao.campoFiltro2)) == alvo2
            }
        fun filtroDe(item: JSONObject): String? =
            textoDe(item.opt(campoFiltro))?.let {
                if (extracao.filtroMinusculas) it.lowercase() else it
            }
        fun alvoDe(valor: String?): String? =
            valor?.let { if (extracao.filtroMinusculas) it.lowercase() else it }
        fun valorDo(item: JSONObject): String? =
            textoDe(item.opt(campoValor))?.takeIf { valor ->
                valor.isNotBlank() &&
                    (extracao.valorComecaCom == null ||
                        valor.startsWith(extracao.valorComecaCom)) &&
                    (extracao.valorContemAlgum.isEmpty() ||
                        extracao.valorContemAlgum.any {
                            valor.contains(it, ignoreCase = true)
                        })
            }
        if (extracao.tipo == "json-lista-filtro") {
            val alvo = extracao.valorFiltro?.let {
                renderizar(it, estado, codificar = false, brutas = emptySet())
            }
            var achados = itens
                .filter { alvo == null || filtroDe(it) == alvoDe(alvo) }
                .mapNotNull { valorDo(it) }
            extracao.limite?.let { achados = achados.take(it) }
            return achados.takeIf { it.isNotEmpty() }
        }
        if (extracao.valoresPreferidos.isNotEmpty()) {
            for (preferido in extracao.valoresPreferidos) {
                itens.firstOrNull { filtroDe(it) == alvoDe(preferido) }
                    ?.let { item -> valorDo(item)?.let { return it } }
            }
            // Sem nenhuma preferência presente: primeiro valor que houver.
            return itens.firstNotNullOfOrNull { valorDo(it) }
        }
        val alvo = extracao.valorFiltro?.let {
            renderizar(it, estado, codificar = false, brutas = emptySet())
        } ?: return null
        return itens.firstOrNull { filtroDe(it) == alvoDe(alvo) }
            ?.let { valorDo(it) }
    }

    /**
     * Lista de itens JSON para o paraCada tentar um a um (ex.: opções de
     * player, cada uma com endereço + código). Item excluído por
     * campo/valor e valor fora da lista de trechos aceitos caem fora;
     * preferidos vão primeiro, ordem original no resto. Cada item vira
     * um JSON só com os campos declarados — o subpasso lê campo a campo
     * com extração json comum, sem código de fonte no motor.
     */
    private fun extrairJsonItens(extracao: ExtracaoVar, fonte: String): List<String>? {
        val caminho = extracao.caminho ?: return null
        if (extracao.campos.isEmpty()) return null
        val campoValor = extracao.campoValor ?: extracao.campos.first()
        var itens = valoresJson(fonte, caminho).filterIsInstance<JSONObject>()
            .filter { item ->
                extracao.excluirSe.none { (campo, valor) ->
                    textoDe(item.opt(campo)) == valor
                }
            }
            .filter { item ->
                val valor = textoDe(item.opt(campoValor)).orEmpty()
                valor.isNotBlank() &&
                    (extracao.valorComecaCom == null ||
                        valor.startsWith(extracao.valorComecaCom)) &&
                    (extracao.valorContemAlgum.isEmpty() ||
                        extracao.valorContemAlgum.any {
                            valor.contains(it, ignoreCase = true)
                        })
            }
        if (extracao.preferirContem.isNotEmpty()) {
            itens = itens.sortedByDescending { item ->
                val valor = textoDe(item.opt(campoValor)).orEmpty()
                extracao.preferirContem.any { valor.contains(it, ignoreCase = true) }
            }
        }
        extracao.limite?.let { itens = itens.take(it) }
        return itens.map { item ->
            val limpo = JSONObject()
            for (campo in extracao.campos) {
                limpo.put(campo, textoDe(item.opt(campo)).orEmpty())
            }
            limpo.toString()
        }.takeIf { it.isNotEmpty() }
    }

    /**
     * Lista de streams estilo Stremio (Castor/Pólux): promo sem URL cai
     * fora; pontua pelo áudio declarado (dual serve pros dois) e pela
     * qualidade do rótulo (1080 > 720 > 4K > resto), ordem original no
     * empate — mesma régua do Night TV. Os cabeçalhos de play do item
     * escolhido ficam no estado e vencem os fixos da receita.
     */
    private fun extrairJsonStreams(
        extracao: ExtracaoVar,
        fonte: String,
        estado: EstadoRota,
    ): String? {
        val caminho = extracao.caminho ?: return null
        val campoValor = extracao.campoValor ?: "url"
        val camposRotulo = extracao.camposRotulo.ifEmpty { listOf("name", "title") }
        val audio = extracao.audioVariavel
            ?.let { resolverVariavel(it, estado) }
            ?.takeIf { it == "dub" || it == "leg" }
        data class Cand(val url: String, val item: JSONObject, val score: Int, val idx: Int)
        val cands = mutableListOf<Cand>()
        val itens = valoresJson(fonte, caminho).filterIsInstance<JSONObject>()
        for ((idx, item) in itens.withIndex()) {
            val url = textoDe(item.opt(campoValor))?.trim().orEmpty()
            if (!url.startsWith("http://") && !url.startsWith("https://")) continue
            val rotulo = camposRotulo.joinToString(" ") { textoDe(item.opt(it)).orEmpty() }
                .lowercase()
            var score = 0
            if (audio != null) {
                val dual = "dual" in rotulo
                val bate = when (audio) {
                    "dub" -> dual || "dublado" in rotulo || "🇧🇷" in rotulo
                    else -> dual || "legendado" in rotulo || "legenda" in rotulo
                }
                if (bate) score += 100
            }
            score += when {
                "1080" in rotulo -> 30
                "720" in rotulo -> 20
                "4k" in rotulo || "2160" in rotulo -> 10
                "480" in rotulo || "360" in rotulo || "240" in rotulo -> 0
                else -> 5
            }
            cands += Cand(url, item, score, idx)
        }
        val melhor = cands.maxWithOrNull(compareBy<Cand> { it.score }.thenBy { -it.idx })
            ?: return null
        extracao.cabecalhosDoItem?.let {
            estado.cabecalhosItem = cabecalhosDoItem(melhor.item, it)
        }
        return melhor.url
    }

    private fun textoDe(valor: Any?): String? = when (valor) {
        is String -> valor.takeIf { it.isNotBlank() }
        is Number, is Boolean -> valor.toString()
        else -> null
    }

    /** Valores de um caminho JSON mínimo: $.campo.outro[*].url e [n]. */
    private fun valoresJson(json: String, caminho: String): List<Any?> {
        val raiz: Any = runCatching { JSONObject(json) }.getOrNull()
            ?: runCatching { JSONArray(json) }.getOrNull()
            ?: return emptyList()
        val tokens = tokensCaminhoJson(caminho)
        var atuais: List<Any?> = listOf(raiz)
        for ((campo, indice) in tokens) {
            val proximos = mutableListOf<Any?>()
            for (atual in atuais) {
                when {
                    campo.isNotEmpty() -> {
                        val obj = atual as? JSONObject ?: continue
                        if (obj.has(campo)) proximos += obj.opt(campo)
                    }
                    indice == "*" -> {
                        val arr = atual as? JSONArray ?: continue
                        for (i in 0 until arr.length()) proximos += arr.opt(i)
                    }
                    else -> {
                        val arr = atual as? JSONArray ?: continue
                        val i = indice.toInt()
                        if (i < arr.length()) proximos += arr.opt(i)
                    }
                }
            }
            atuais = proximos
            if (atuais.isEmpty()) return emptyList()
        }
        return atuais
    }

    private fun aplicarTransformacao(nome: String, valor: String): String? = when (nome) {
        "desescapar-barras" -> valor.replace("\\/", "/")
        "desescapar-amp" -> valor.replace("&amp;", "&")
        "minusculas" -> valor.lowercase()
        "url-absoluta" -> if (valor.startsWith("//")) "https:$valor" else valor
        "base64" -> if (valor.startsWith("http")) {
            valor
        } else {
            decodificarBase64(valor)?.takeIf { it.startsWith("http") }
        }
        "desempacotar-packer" -> desempacotarPacker(valor)
        else -> null
    }

    companion object {
        /** Nome do placeholder {nome} que começa em [abre], ou null. */
        internal fun nomePlaceholderEm(modelo: String, abre: Int): String? {
            if (abre < 0 || abre >= modelo.length || modelo[abre] != '{') return null
            var fim = abre + 1
            if (fim >= modelo.length || !modelo[fim].isLetter()) return null
            fim++
            while (fim < modelo.length &&
                (modelo[fim].isLetterOrDigit() || modelo[fim] == '_')
            ) {
                fim++
            }
            if (fim >= modelo.length || modelo[fim] != '}') return null
            return modelo.substring(abre + 1, fim)
        }

        /** O modelo inteiro é um placeholder só, ex.: "{resultado}". */
        internal fun ehPlaceholderUnico(modelo: String): Boolean {
            val nome = nomePlaceholderEm(modelo, 0) ?: return false
            return nome.length + 2 == modelo.length
        }

        /** Teto de pedidos de rede por resolução (cadeia tem limite). */
        private const val MAX_PEDIDOS = 40

        /** Teto de entradas do cache de resolução (projetor 1 GB). */
        const val MAX_CACHE_RESOLUCAO = 128

        /** Margem antes do token expirar para não entregar vencendo. */
        private const val MARGEM_TOKEN_MS = 120_000L

        /** Validade quando o endereço não declara expiração. */
        private const val TETO_SEM_TOKEN_MS = 30 * 60_000L

        /** Base64 (mime, com quebras) em Kotlin puro: java.util.Base64 só
         *  existe do Android 8 em diante e o piso do protótipo é o 7. */
        fun decodificarBase64(texto: String): String? {
            val limpo = texto.filter { !it.isWhitespace() }
                .replace('-', '+').replace('_', '/')
            if (limpo.isEmpty()) return null
            val alfabeto = "ABCDEFGHIJKLMNOPQRSTUVWXYZabcdefghijklmnopqrstuvwxyz0123456789+/"
            val bytes = mutableListOf<Byte>()
            var acumulador = 0
            var bits = 0
            for (c in limpo) {
                if (c == '=') break
                val v = alfabeto.indexOf(c)
                if (v < 0) return null
                acumulador = (acumulador shl 6) or v
                bits += 6
                if (bits >= 8) {
                    bits -= 8
                    bytes += ((acumulador shr bits) and 0xFF).toByte()
                }
            }
            if (bytes.isEmpty()) return null
            return String(bytes.toByteArray(), Charsets.UTF_8)
        }

        /**
         * Desempacota JS estilo packer (eval(function(p,a,c,k,e,d){…})),
         * formato público comum em páginas de embed. Sem eval: só troca
         * de palavras pela tabela do próprio pacote.
         */
        fun desempacotarPacker(packed: String): String {
            // Teto de entrada: packer gigante vira troca de palavras
            // quadrática e derruba o aparelho fraco.
            if (packed.length > 1_000_000) return ""
            val m = PACKER.find(packed) ?: return ""
            var p = m.groupValues[1]
            val a = m.groupValues[2].toIntOrNull() ?: return ""
            val c = m.groupValues[3].toIntOrNull() ?: return ""
            if (a !in 2..62 || c > 5_000) return ""
            val keys = m.groupValues[4].split('|')
            fun base(n: Int, b: Int): String {
                val d = "0123456789abcdefghijklmnopqrstuvwxyzABCDEFGHIJKLMNOPQRSTUVWXYZ"
                return if (n < b) d[n].toString() else base(n / b, b) + d[n % b]
            }
            for (i in c - 1 downTo 0) {
                val key = keys.getOrNull(i)
                if (!key.isNullOrEmpty()) {
                    p = p.replace(Regex("\\b" + Regex.escape(base(i, a)) + "\\b")) { key }
                }
            }
            return p
        }

        private val PACKER = Regex(
            """eval\(function\(p,a,c,k,e,d\).*?\}\('(.*?)',(\d+),(\d+),'(.*?)'\.split\('\|'\)""",
            RegexOption.DOT_MATCHES_ALL,
        )

        /**
         * Tokens de um caminho JSON mínimo ($.campo.outro[*].url, [n])
         * por varredura manual, sem regex — a regex antiga terminava
         * com colchete solto, mesma família do defeito do placeholder.
         * Cada token é (campo, "") ou ("", índice/"*").
         */
        internal fun tokensCaminhoJson(caminho: String): List<Pair<String, String>> {
            val tokens = mutableListOf<Pair<String, String>>()
            var i = 0
            while (i < caminho.length) {
                when (caminho[i]) {
                    '.' -> {
                        var fim = i + 1
                        while (fim < caminho.length &&
                            (caminho[fim].isLetterOrDigit() ||
                                caminho[fim] == '_' || caminho[fim] == '-')
                        ) {
                            fim++
                        }
                        if (fim > i + 1) {
                            tokens += caminho.substring(i + 1, fim) to ""
                        }
                        i = maxOf(fim, i + 1)
                    }
                    '[' -> {
                        val fecha = caminho.indexOf(']', i + 1)
                        if (fecha < 0) break
                        val dentro = caminho.substring(i + 1, fecha)
                        if (dentro == "*" || dentro.all { it.isDigit() }) {
                            tokens += "" to dentro
                        }
                        i = fecha + 1
                    }
                    else -> i++
                }
            }
            return tokens
        }

        /**
         * Caminho JSON mínimo: $.campo.outro[*].url e índices [n].
         * Devolve a primeira string http(s) encontrada na ordem.
         */
        fun extrairPrimeiroHttp(json: String, caminho: String): String? =
            extrairPrimeiroHttpComItem(json, caminho)?.first

        /**
         * Como [extrairPrimeiroHttp], mas devolve também o objeto pai da
         * URL escolhida (o item), para ler os cabeçalhos dele — vínculo
         * item↔URL: nunca cabeçalho de outro item da lista. Com
         * [evitarDominios], URL fora desses domínios (direta) vence a de
         * proxy; se só houver proxy, ele é o escolhido.
         */
        fun extrairPrimeiroHttpComItem(
            json: String,
            caminho: String,
            evitarDominios: Set<String> = emptySet(),
        ): Pair<String, JSONObject?>? {
            val tokens = tokensCaminhoJson(caminho)
            var atuais: List<Pair<Any?, JSONObject?>> = listOf(JSONObject(json) to null)
            for ((campo, indice) in tokens) {
                val proximos = mutableListOf<Pair<Any?, JSONObject?>>()
                for ((atual, _) in atuais) {
                    when {
                        campo.isNotEmpty() -> {
                            val obj = atual as? JSONObject ?: continue
                            if (obj.has(campo)) proximos += obj.opt(campo) to obj
                        }
                        indice == "*" -> {
                            val arr = atual as? JSONArray ?: continue
                            for (i in 0 until arr.length()) proximos += arr.opt(i) to null
                        }
                        else -> {
                            val arr = atual as? JSONArray ?: continue
                            val i = indice.toInt()
                            if (i < arr.length()) proximos += arr.opt(i) to null
                        }
                    }
                }
                atuais = proximos
                if (atuais.isEmpty()) return null
            }
            val candidatos = atuais.filter { (v, _) ->
                v is String && (v.startsWith("http://") || v.startsWith("https://"))
            }
            val escolhido = if (evitarDominios.isEmpty()) {
                candidatos.firstOrNull()
            } else {
                candidatos.firstOrNull { (v, _) ->
                    val host = runCatching { URL(v as String).host }.getOrNull().orEmpty()
                    !Receita.hostDeclarado(host, evitarDominios)
                } ?: candidatos.firstOrNull()
            }
            return escolhido?.let { (v, pai) -> (v as String) to pai }
        }

        private val CABECALHOS_PERMITIDOS = mapOf(
            "user-agent" to "User-Agent",
            "referer" to "Referer",
            "referrer" to "Referer",
            "origin" to "Origin",
            "accept" to "Accept",
            "accept-language" to "Accept-Language",
        )

        /**
         * Cabeçalhos de play entregues pela fonte dentro do item, em
         * [caminho] relativo ao item (campos separados por ponto).
         * Só allowlist; descarta vazio, CR/LF e valor com mais de 512.
         */
        fun cabecalhosDoItem(item: JSONObject?, caminho: String): Map<String, String> {
            var atual: Any? = item ?: return emptyMap()
            for (campo in caminho.split('.').filter { it.isNotBlank() }) {
                atual = (atual as? JSONObject)?.opt(campo) ?: return emptyMap()
            }
            val obj = atual as? JSONObject ?: return emptyMap()
            val saida = mutableMapOf<String, String>()
            val chaves = obj.keys()
            while (chaves.hasNext()) {
                val bruta = chaves.next()
                val canonica = CABECALHOS_PERMITIDOS[bruta.lowercase()] ?: continue
                val valor = obj.optString(bruta).trim()
                if (valor.isEmpty() || valor.length > 512 ||
                    valor.contains('\r') || valor.contains('\n')
                ) continue
                saida[canonica] = valor
            }
            return saida
        }

        private fun redirectDe(
            endereco: String,
            cabecalhos: Map<String, String>,
            timeoutMs: Int,
        ): String? {
            val conn = URL(endereco).openConnection() as HttpURLConnection
            try {
                conn.connectTimeout = timeoutMs
                conn.readTimeout = timeoutMs
                conn.instanceFollowRedirects = false
                for ((k, v) in cabecalhos) conn.setRequestProperty(k, v)
                val codigo = conn.responseCode
                if (codigo in 300..399) return conn.getHeaderField("Location")
                throw IOException("HTTP $codigo sem redirecionamento")
            } finally {
                conn.disconnect()
            }
        }
    }
}

/**
 * Id de fonte de esquema próprio, normalizado antes do motor de receita:
 * parte depois de "://", minúsculas, sem query/fragmento e sem barra
 * final. (A lista às vezes traz o mesmo id com caixa/barra diferentes.)
 * Receita com idVariaveis não passa por aqui: o id dela é cru, porque
 * caixa e query carregam informação (código, áudio, opção).
 */
fun normalizarIdFonte(endereco: String): String =
    endereco.substringAfter("://", endereco)
        .trim()
        .substringBefore('?')
        .substringBefore('#')
        .trimEnd('/')
        .lowercase()


/**
 * Cache de mapeamento estável (chave → variáveis), persistente em
 * arquivo append-only quando há pasta, teto de 1.000 entradas (sai a
 * mais antiga) e compactação quando as linhas passam do dobro.
 * Nunca guarda endereço resolvido nem token — só mapeamento que não
 * gira (título → página, slug → ids, slug → caminho). Falha de disco
 * nunca derruba a resolução: vira cache só de memória.
 */
internal class MapaCache(private val arquivo: File?) {
    private data class Registro(val valores: Map<String, String>, val gravadoEmMs: Long)

    private val registros = object : LinkedHashMap<String, Registro>(64, 0.75f, true) {
        override fun removeEldestEntry(
            eldest: MutableMap.MutableEntry<String, Registro>,
        ): Boolean = size > MAX_ENTRADAS
    }
    private var carregado = false
    private var linhasArquivo = 0

    @Synchronized
    fun ler(chave: String, validadeDias: Long, agoraMs: Long): Map<String, String>? {
        carregar()
        val registro = registros[chave] ?: return null
        if (validadeDias > 0 &&
            agoraMs - registro.gravadoEmMs > validadeDias * 24 * 60 * 60_000L
        ) {
            registros.remove(chave)
            return null
        }
        return registro.valores
    }

    @Synchronized
    fun guardar(chave: String, valores: Map<String, String>, agoraMs: Long) {
        carregar()
        registros[chave] = Registro(valores, agoraMs)
        val arq = arquivo ?: return
        runCatching {
            arq.parentFile?.mkdirs()
            arq.appendText(linha(chave, valores, agoraMs) + "\n")
            linhasArquivo++
            if (linhasArquivo > registros.size * 2 + 1_000) compactar()
        }
    }

    @Synchronized
    fun remover(chave: String) {
        carregar()
        if (registros.remove(chave) != null) {
            runCatching { compactar() }
        }
    }

    private fun linha(chave: String, valores: Map<String, String>, gravadoEmMs: Long): String {
        val json = JSONObject()
        for ((k, v) in valores) json.put(k, v)
        val chaveLimpa = chave.replace('\t', ' ').replace('\n', ' ')
        return "$chaveLimpa\t$gravadoEmMs\t$json"
    }

    private fun compactar() {
        val arq = arquivo ?: return
        arq.parentFile?.mkdirs()
        val texto = registros.entries.joinToString("\n") { (chave, registro) ->
            linha(chave, registro.valores, registro.gravadoEmMs)
        }
        arq.writeText(if (texto.isEmpty()) "" else texto + "\n")
        linhasArquivo = registros.size
    }

    private fun carregar() {
        if (carregado) return
        carregado = true
        val arq = arquivo ?: return
        runCatching {
            if (!arq.isFile) return
            for (linha in arq.readLines()) {
                linhasArquivo++
                val partes = linha.split('\t')
                if (partes.size != 3) continue
                val gravadoEm = partes[1].toLongOrNull() ?: continue
                val json = runCatching { JSONObject(partes[2]) }.getOrNull() ?: continue
                val valores = mutableMapOf<String, String>()
                val chaves = json.keys()
                while (chaves.hasNext()) {
                    val k = chaves.next()
                    valores[k] = json.optString(k)
                }
                if (valores.isNotEmpty()) {
                    registros[partes[0]] = Registro(valores, gravadoEm)
                }
            }
        }
    }

    companion object {
        const val MAX_ENTRADAS = 1_000
    }
}
