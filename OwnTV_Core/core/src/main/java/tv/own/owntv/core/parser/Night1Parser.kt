package tv.own.owntv.core.parser

import java.io.BufferedReader
import java.io.InputStream

/**
 * Night1 — formato de lista próprio do Night TV (proposta v1, 2026-12-19).
 *
 * Uma pasta de arquivos .txt num endereço base:
 *   indice.txt, canais.txt, radios.txt,
 *   filmes-{letra}.txt, series-{letra}.txt   (letra A–Z, "#" vira "23")
 *
 * Filmes e séries ficam em arquivos separados. Cada item é um bloco
 * `@canal` / `@filme` / `@serie` … `@fim` com linhas `chave: valor`.
 * Várias linhas `fonte:` no mesmo bloco são fontes reserva do mesmo item;
 * depois da URL, separados por `|`, vêm qualidade/áudio e extras opcionais
 * (`referer=`, `agente=`, `chave=` ClearKey). Episódios de série são linhas
 * `ep: 1x1 | URL | dub` (repetir o episódio = fonte reserva dele).
 * Linhas com `#` são comentário. Sem logo/EPG confiável a linha não entra —
 * nada é inventado aqui: campo ausente vira null.
 *
 * Este parser é Kotlin puro (sem Android) e emite [M3uEntry], o mesmo modelo
 * que o [M3uParser] produz, para o Night1 reaproveitar todo o pipeline de
 * sincronização/agrupamento existente em vez de criar um sistema paralelo:
 * cada fonte vira uma entrada com o mesmo nome/grupo/logo/epg (o agrupamento
 * de canais de mesmo nome do app as junta e troca de fonte sozinho), filme
 * entra como `type=movie` com grupo = gênero, e episódio como
 * `type=series` nomeado "Título S01E01".
 *
 * O gênero de filme/série é UMA categoria: geradores reais emitem a lista
 * inteira (`genero: História, Guerra, Thriller`) e usar a string toda como
 * grupo criava uma categoria por combinação — quase sempre com 1 título só.
 * Quem escolhe o gênero que vira categoria é [Night1Genero] (prioridade do
 * dono da lista, Adulto no topo); sem gênero declarado o título cai na pasta
 * única "Sem categoria". A `categoria:` de canal é nome de pasta e vai
 * inteira, vírgula incluída; canal sem categoria fica sem grupo (só em
 * "Todos"), igual a um M3U sem `group-title`.
 */
object Night1Parser {

    /**
     * Cabeçalho do indice.txt. [epg] é a URL do guia, se declarada.
     * [resolvedores] é o endereço do índice de resolvedores baixáveis
     * declarado pela lista (relativo à base ou absoluto), se houver —
     * sobrescreve o padrão de Ajustes só para esta lista.
     */
    data class Indice(
        val formato: String?,
        val versao: String?,
        val canais: Int?,
        val filmes: Int?,
        val series: Int?,
        val epg: String?,
        val resolvedores: String? = null,
    )

    /** Letras dos arquivos por letra, na ordem de leitura ("#" = "23"). */
    val LETRAS: List<String> = listOf("23") + ('A'..'Z').map { it.toString() }

    /**
     * O endereço da pasta, tolerante a como foi colado: `indice.txt` no fim
     * (o arquivo que a pessoa copia do navegador), query ou fragmento saem,
     * para os arquivos de seção resolverem dentro da pasta, não dentro do arquivo.
     */
    fun baseOf(url: String): String {
        var base = url.trim().substringBefore('#').substringBefore('?').trimEnd('/')
        if (base.endsWith("/indice.txt", ignoreCase = true)) {
            base = base.dropLast("/indice.txt".length)
        }
        return base + "/"
    }

    fun parseIndice(texto: String): Indice {
        val campos = HashMap<String, String>()
        texto.lineSequence().forEach { raw ->
            val line = raw.trim()
            if (line.isEmpty() || line.startsWith("#") || line.startsWith("@")) return@forEach
            val sep = line.indexOf(':')
            if (sep <= 0) return@forEach
            campos[line.substring(0, sep).trim().lowercase()] = line.substring(sep + 1).trim()
        }
        return Indice(
            formato = campos["formato"],
            versao = campos["versao"],
            canais = campos["canais"]?.toIntOrNull(),
            filmes = campos["filmes"]?.toIntOrNull(),
            series = campos["series"]?.toIntOrNull(),
            epg = campos["epg"]?.takeIf { it.isNotBlank() },
            resolvedores = campos["resolvedores"]?.takeIf { it.isNotBlank() },
        )
    }

    /**
     * Lê um arquivo de blocos (canais/radios/filmes/series) em streaming e
     * emite uma [M3uEntry] por fonte. Bloco sem nome/título ou sem fonte é
     * ignorado; chave desconhecida é ignorada (formato pode crescer).
     */
    suspend fun parse(input: InputStream, onEntry: suspend (M3uEntry) -> Unit) {
        val reader = BufferedReader(input.reader(Charsets.UTF_8))
        var bloco: Bloco? = null
        var firstLine = true
        while (true) {
            val raw = reader.readLine() ?: break
            val line = (if (firstLine) { firstLine = false; raw.removePrefix("\uFEFF") } else raw).trim()
            when {
                line.isEmpty() || line.startsWith("#") -> Unit
                line == "@canal" || line == "@radio" -> { bloco?.let { emitir(it, onEntry) }; bloco = Bloco(Tipo.CANAL) }
                line == "@filme" -> { bloco?.let { emitir(it, onEntry) }; bloco = Bloco(Tipo.FILME) }
                line == "@serie" -> { bloco?.let { emitir(it, onEntry) }; bloco = Bloco(Tipo.SERIE) }
                line == "@fim" -> {
                    bloco?.let { emitir(it, onEntry) }
                    bloco = null
                }
                else -> {
                    val b = bloco ?: continue
                    val sep = line.indexOf(':')
                    if (sep <= 0) continue
                    val chave = line.substring(0, sep).trim().lowercase()
                    val valor = line.substring(sep + 1).trim()
                    when (chave) {
                        "nome", "titulo" -> b.nome = valor
                        "categoria", "genero" -> b.grupo = valor
                        "logo", "capa" -> b.logo = valor.takeIf { it.isNotBlank() }
                        "epg" -> b.epg = valor.takeIf { it.isNotBlank() }
                        "ano" -> b.ano = valor.toIntOrNull()
                        "sinopse", "descricao", "descrição" -> b.sinopse = valor.takeIf { it.isNotBlank() }
                        // Repeatable: a title can sit in a franchise and a universe at once.
                        "colecao", "coleção" -> valor.takeIf { it.isNotBlank() }?.let {
                            if (it !in b.colecoes) b.colecoes.add(it)
                        }
                        "fonte" -> parseFonte(valor)?.let { b.fontes.add(it) }
                        "ep" -> parseEpisodio(valor)?.let { b.episodios.add(it) }
                        // 1 linha por série: app monta temporada/episódio no play.
                        "fonte-serie" -> parseFonte(valor)?.let { b.fontesSerie.add(it) }
                        // Grade da série: 1:12, 2:10 — descoberta de episódios.
                        "temporadas" -> b.grade.addAll(parseGrade(valor))
                        else -> Unit // chave futura/desconhecida: ignora
                    }
                }
            }
        }
        // Bloco sem @fim no fim do arquivo ainda vale (gerador descuidado).
        bloco?.let { emitir(it, onEntry) }
    }

    private enum class Tipo { CANAL, FILME, SERIE }

    private class Bloco(val tipo: Tipo) {
        var nome: String = ""
        var grupo: String? = null
        var logo: String? = null
        var epg: String? = null
        var ano: Int? = null
        var sinopse: String? = null
        val colecoes = ArrayList<String>()
        val fontes = ArrayList<Fonte>()
        val episodios = ArrayList<Episodio>()
        val fontesSerie = ArrayList<Fonte>()
        val grade = ArrayList<Pair<Int, Int>>()
    }

    private data class Fonte(
        val url: String,
        val headers: Map<String, String>,
        val chave: String?,
        val manifest: tv.own.owntv.core.player.ManifestType? = null,
        val label: String? = null,
    )
    private data class Episodio(val temporada: Int, val numero: Int, val fonte: Fonte)

    /**
     * `URL | HD | referer=https://… | agente=… | chave=…` — extras são opcionais.
     * Extra sem `=` é o rótulo que a própria fonte declara (qualidade/áudio: `720p`,
     * `dub`, `HD`…): preservado como declarado, vários unidos com " · ". Sem rótulo,
     * um `mega://…?audio=dub|leg` ainda declara o áudio na própria URL — é a mesma
     * declaração, só que no parâmetro; sem parâmetro, nada é inventado.
     */
    private fun parseFonte(valor: String): Fonte? {
        val partes = valor.split('|').map { it.trim() }
        val url = partes.firstOrNull()?.takeIf { it.isNotBlank() } ?: return null
        val headers = LinkedHashMap<String, String>()
        val rotulos = ArrayList<String>()
        var chave: String? = null
        var manifest: tv.own.owntv.core.player.ManifestType? = null
        partes.drop(1).forEach { extra ->
            if (extra.isBlank()) return@forEach
            val eq = extra.indexOf('=')
            if (eq < 0) {
                rotulos.add(extra)
                return@forEach
            }
            if (eq == 0) return@forEach
            val k = extra.substring(0, eq).trim().lowercase()
            val v = extra.substring(eq + 1).trim()
            if (v.isBlank()) return@forEach
            when (k) {
                "referer" -> headers["Referer"] = v
                "agente" -> headers["User-Agent"] = v
                "chave" -> chave = v
                "manifest", "manifesto" -> manifest = tv.own.owntv.core.player.ManifestType.decode(v)
                else -> Unit
            }
        }
        val label = rotulos.joinToString(" · ").takeIf { it.isNotEmpty() } ?: megaAudioLabel(url)
        return Fonte(
            url, headers, chave,
            manifest ?: tv.own.owntv.core.player.ManifestType.inferFromUrl(url),
            label,
        )
    }

    /** `mega://123?audio=leg` → "leg"; qualquer outro áudio/URL → null (nada inventado).
     *  gold:// e pobreflix://|seriesflix:// declaram o áudio no mesmo parâmetro. */
    private fun megaAudioLabel(url: String): String? {
        val esquemaComAudio = listOf("mega://", "gold://", "pobreflix://", "seriesflix://")
        if (esquemaComAudio.none { url.startsWith(it, ignoreCase = true) }) return null
        val query = url.substringAfter('?', "")
        if (query.isEmpty()) return null
        val audio = query.replace("&amp;", "&").split('&')
            .firstNotNullOfOrNull { par ->
                val eq = par.indexOf('=')
                if (eq <= 0) null
                else par.substring(eq + 1).trim().lowercase()
                    .takeIf { par.substring(0, eq).trim().equals("audio", ignoreCase = true) }
            }
        return audio?.takeIf { it == "dub" || it == "leg" }
    }

    /** `1x1 | URL | dub` — temporada x episódio, depois igual a uma fonte. */
    private fun parseEpisodio(valor: String): Episodio? {
        val sep = valor.indexOf('|')
        if (sep <= 0) return null
        val m = EPISODIO.matchEntire(valor.substring(0, sep).trim()) ?: return null
        val fonte = parseFonte(valor.substring(sep + 1).trim()) ?: return null
        return Episodio(m.groupValues[1].toInt(), m.groupValues[2].toInt(), fonte)
    }

    private val EPISODIO = Regex("""(\d+)\s*[xX]\s*(\d+)""")

    /** `1:12, 2:10` → pares (temporada, episódio) de 1 até a contagem. */
    private fun parseGrade(valor: String): List<Pair<Int, Int>> =
        valor.split(',').flatMap { parte ->
            val seg = parte.trim().split(':')
            val t = seg.getOrNull(0)?.trim()?.toIntOrNull()
            val qtd = seg.getOrNull(1)?.trim()?.toIntOrNull()
            if (t == null || qtd == null || t <= 0 || qtd <= 0 || qtd > 2000) emptyList()
            else (1..qtd).map { t to it }
        }

    /** `kingcine://tt123 | dub` + 2x5 → `kingcine://tt123:2:5?audio=dub`. */
    private fun montarFonteSerie(fs: Fonte, temporada: Int, numero: Int): String {
        val base = fs.url.substringBefore('?').trimEnd('/')
        val audio = fs.label?.lowercase()?.takeIf { it == "dub" || it == "leg" }
        return if (audio != null) "$base:$temporada:$numero?audio=$audio"
        else "$base:$temporada:$numero"
    }

    private suspend fun emitir(b: Bloco, onEntry: suspend (M3uEntry) -> Unit) {
        val nome = b.nome.trim()
        if (nome.isBlank()) return
        when (b.tipo) {
            // "live" explicit: without a tag, a channel whose source ends in .mp4/.mkv
            // is classified VOD by extension and lands in Movies (or vanishes when the
            // Movies section is off). The block type is the declaration; it wins.
            Tipo.CANAL -> b.fontes.forEach { f ->
                onEntry(entry(nome, f, b, type = "live", tvgId = b.epg))
            }
            Tipo.FILME -> b.fontes.forEach { f ->
                onEntry(entry(nome, f, b, type = "movie", tvgId = null))
            }
            Tipo.SERIE -> {
                b.episodios.forEach { ep ->
                    val rotulo = "%s S%02dE%02d".format(nome, ep.temporada, ep.numero)
                    onEntry(entry(rotulo, ep.fonte, b, type = "series", tvgId = null))
                }
                // fonte-serie: 1 linha na lista vira fonte de cada episódio
                // conhecido do bloco, com o código montado SxE + áudio.
                val conhecidos = b.episodios.map { it.temporada to it.numero }.toSet()
                val eps = if (b.fontesSerie.isEmpty()) emptyList() else (conhecidos + b.grade).distinct().map { (t, n) -> Episodio(t, n, b.fontesSerie.first()) }
                b.fontesSerie.forEach { fs ->
                    eps.forEach { ep ->
                        val rotulo = "%s S%02dE%02d".format(nome, ep.temporada, ep.numero)
                        val montada = fs.copy(url = montarFonteSerie(fs, ep.temporada, ep.numero))
                        onEntry(entry(rotulo, montada, b, type = "series", tvgId = null))
                    }
                }
            }
        }
    }

    /** Grupo do bloco: canal mantém a categoria inteira; filme/série, a de [Night1Genero]. */
    private fun grupoDe(b: Bloco): String? =
        if (b.tipo == Tipo.CANAL) b.grupo?.trim()?.takeIf { it.isNotEmpty() }
        else Night1Genero.categoria(b.grupo)

    private fun entry(nome: String, f: Fonte, b: Bloco, type: String?, tvgId: String?): M3uEntry =
        M3uEntry(
            name = nome,
            streamUrl = f.url,
            logo = b.logo,
            groupTitle = grupoDe(b),
            tvgId = tvgId,
            tvgChno = null,
            type = type,
            tvgType = null,
            catchup = null,
            catchupSource = null,
            catchupDays = null,
            headers = f.headers,
            drm = f.chave?.let { clearKey(it) },
            year = b.ano,
            manifestType = f.manifest,
            sourceLabel = f.label,
            plot = b.sinopse,
            collections = b.colecoes.toList(),
        )

    /** `chave=<kidHex>:<keyHex>` (ClearKey inline). Malformada = sem DRM, nunca inventa. */
    private fun clearKey(valor: String): tv.own.owntv.core.drm.DrmConfig? {
        val partes = valor.split(':')
        if (partes.size != 2) return null
        val kid = partes[0].trim().lowercase()
        val key = partes[1].trim().lowercase()
        val hex128 = Regex("[0-9a-f]{32}")
        if (!hex128.matches(kid) || !hex128.matches(key)) return null
        return tv.own.owntv.core.drm.DrmConfig(
            scheme = tv.own.owntv.core.drm.DrmConfig.Scheme.CLEARKEY,
            licenseUrl = "",
            clearKeys = mapOf(kid to key),
        )
    }
}
