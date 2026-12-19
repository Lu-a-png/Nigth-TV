package tv.own.owntv.core.parser

import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class Night1ParserTest {

    private fun parse(texto: String): List<M3uEntry> = runBlocking {
        val out = ArrayList<M3uEntry>()
        Night1Parser.parse(texto.byteInputStream(Charsets.UTF_8)) { out.add(it) }
        out
    }

    @Test
    fun `amostra real - canal com fontes reserva vira entradas agrupaveis`() {
        val entries = parse(
            """
            # Night TV - exemplo real do formato night1
            @canal
            nome: Globo RJ
            categoria: Globo
            logo: https://i.imgur.com/waZJG1M.png
            epg: Globorj.br
            fonte: https://net11.sattvgo.com.br/GLOBO_RIO/index.m3u8
            fonte: https://live.lixe.net/hls/g3/GLOBO%20RJ%20HD%20TV/index.m3u8
            fonte: https://live.lixe.net/hls/g3/GLOBO%20RJ%20HD%2B%20TV/index.m3u8
            @fim

            @canal
            nome: SBT Nova Mutum
            categoria: Canais Abertos e Regionais
            logo: https://s3minio.webativa.com.br/redeitv/sbt-nova-mutum.png
            fonte: https://video09.logicahost.com.br/sbtmutum/sbtmutum/playlist.m3u8
            fonte: https://iptv-nexus-xtream.bulutworks.workers.dev/play/784.m3u8
            @fim
            """.trimIndent(),
        )
        assertEquals(5, entries.size)
        val globo = entries.filter { it.name == "Globo RJ" }
        assertEquals(3, globo.size)
        assertTrue(globo.all { it.groupTitle == "Globo" && it.tvgId == "Globorj.br" && !it.isVod })
        assertEquals("https://i.imgur.com/waZJG1M.png", globo[0].logo)
        // Sem linha epg: nada inventado.
        assertNull(entries.first { it.name == "SBT Nova Mutum" }.tvgId)
    }

    @Test
    fun `sem logo nem epg, fonte com referer agente e chave`() {
        val entries = parse(
            """
            @canal
            nome: Canal Secreto
            categoria: Filmes
            fonte: https://exemplo.com/live.m3u8 | HD | referer=https://site.com | agente=MeuPlayer/1.0
            fonte: https://exemplo.com/drm.mpd | chave=0123456789abcdef0123456789abcdef:fedcba9876543210fedcba9876543210
            fonte: https://exemplo.com/quebrada.mpd | chave=nao-e-hex
            @fim
            """.trimIndent(),
        )
        assertEquals(3, entries.size)
        assertNull(entries[0].logo)
        assertNull(entries[0].tvgId)
        assertEquals("https://site.com", entries[0].headers["Referer"])
        assertEquals("MeuPlayer/1.0", entries[0].headers["User-Agent"])
        assertEquals(
            mapOf("0123456789abcdef0123456789abcdef" to "fedcba9876543210fedcba9876543210"),
            entries[1].drm?.clearKeys,
        )
        assertNull(entries[2].drm) // chave malformada = sem DRM, nunca inventa
    }

    @Test
    fun `filme separado de serie, episodio com duas fontes`() {
        val filmes = parse(
            """
            @filme
            titulo: Esqueceram de Mim
            ano: 1990
            genero: Família
            capa: https://exemplo.com/capa.jpg
            fonte: mega://87271?audio=dub | dub
            fonte: https://exemplo.com/filme.mp4 | leg
            @fim
            """.trimIndent(),
        )
        assertEquals(2, filmes.size)
        assertTrue(filmes.all { it.isVod && !it.isSeries && it.groupTitle == "Família" && it.year == 1990 })
        assertEquals("mega://87271?audio=dub", filmes[0].streamUrl)

        val series = parse(
            """
            @serie
            titulo: Nome da Série
            ano: 2024
            genero: Drama
            capa: https://exemplo.com/serie.jpg
            ep: 1x1 | https://exemplo.com/s01e01.mp4 | dub
            ep: 1x1 | mega://12345?audio=dub | dub
            ep: 1x2 | https://exemplo.com/s01e02.mp4 | dub
            ep: 2x10 | https://exemplo.com/s02e10.mp4 | leg
            @fim
            """.trimIndent(),
        )
        assertEquals(4, series.size)
        assertTrue(series.all { it.isSeries && it.groupTitle == "Drama" })
        assertEquals(
            listOf("Nome da Série S01E01", "Nome da Série S01E01", "Nome da Série S01E02", "Nome da Série S02E10"),
            series.map { it.name },
        )
    }

    @Test
    fun `rotulo da fonte - qualidade audio e extras com chave`() {
        val entries = parse(
            """
            @filme
            titulo: Filme Rotulado
            genero: Ação
            fonte: https://exemplo.com/filme.mp4 | 720p
            fonte: https://exemplo.com/filme2.mp4 | HD | leg
            fonte: https://exemplo.com/filme3.mp4 | dub | referer=https://site.com
            fonte: https://exemplo.com/filme4.mp4
            @fim
            @canal
            nome: Canal Rotulado
            categoria: Filmes
            fonte: https://exemplo.com/live.m3u8 | HD
            @fim
            @serie
            titulo: Serie Rotulada
            genero: Drama
            ep: 1x1 | https://exemplo.com/s01e01.mp4 | 1080p | dub
            @fim
            """.trimIndent(),
        )
        val filmes = entries.filter { it.name == "Filme Rotulado" }
        assertEquals(listOf("720p", "HD · leg", "dub", null), filmes.map { it.sourceLabel })
        // Extras com chave continuam extras, não viram rótulo.
        assertEquals("https://site.com", filmes[2].headers["Referer"])
        assertEquals("HD", entries.first { it.name == "Canal Rotulado" }.sourceLabel)
        assertEquals("1080p · dub", entries.first { it.isSeries }.sourceLabel)
    }

    @Test
    fun `rotulo derivado do audio do mega, sem inventar`() {
        val entries = parse(
            """
            @filme
            titulo: Filme Mega
            genero: Ação
            fonte: mega://123?audio=dub
            fonte: mega://456?audio=leg
            fonte: mega://789
            fonte: mega://101?audio=original
            fonte: mega://202?audio=leg | 720p
            fonte: https://exemplo.com/filme.mp4?audio=dub
            @fim
            @serie
            titulo: Serie Mega
            genero: Drama
            ep: 1x1 | mega://123?audio=dub
            @fim
            """.trimIndent(),
        )
        val filmes = entries.filter { it.name == "Filme Mega" }
        // Declarado no parâmetro vira rótulo; sem parâmetro ou áudio desconhecido, nada.
        // Rótulo explícito manda: o derivado não entra por cima nem ao lado.
        assertEquals(listOf("dub", "leg", null, null, "720p", null), filmes.map { it.sourceLabel })
        assertEquals("dub", entries.first { it.isSeries }.sourceLabel)
    }

    @Test
    fun `bloco sem nome ou sem fonte e ignorado, chave desconhecida tambem`() {
        val entries = parse(
            """
            @canal
            categoria: Sem Nome
            fonte: https://exemplo.com/a.m3u8
            @fim
            @canal
            nome: Sem Fonte
            @fim
            @canal
            nome: Com Futuro
            qualidade-maxima: 4K
            fonte: https://exemplo.com/b.m3u8
            @fim
            """.trimIndent(),
        )
        assertEquals(listOf("Com Futuro"), entries.map { it.name })
    }

    @Test
    fun `indice`() {
        val indice = Night1Parser.parseIndice(
            """
            formato: night1
            versao: 2026-12-19
            canais: 1224
            filmes: 32723
            series: 13837
            epg: https://exemplo.com/epg.xml
            """.trimIndent(),
        )
        assertEquals("night1", indice.formato)
        assertEquals(1224, indice.canais)
        assertEquals(32723, indice.filmes)
        assertEquals(13837, indice.series)
        assertEquals("https://exemplo.com/epg.xml", indice.epg)
        assertEquals(27, Night1Parser.LETRAS.size)
        assertEquals("23", Night1Parser.LETRAS.first())
    }

    @Test
    fun `base da pasta tolera indice colado query e fragmento`() {
        assertEquals("https://exemplo.com/lista/", Night1Parser.baseOf("https://exemplo.com/lista"))
        assertEquals("https://exemplo.com/lista/", Night1Parser.baseOf("https://exemplo.com/lista/"))
        assertEquals("https://exemplo.com/lista/", Night1Parser.baseOf("https://exemplo.com/lista/indice.txt"))
        assertEquals("https://exemplo.com/lista/", Night1Parser.baseOf("https://exemplo.com/lista/?v=2#topo"))
    }

    @Test
    fun `filme e serie com lista de generos caem numa categoria so`() {
        val entries = parse(
            """
            @filme
            titulo: A Agente Polonesa
            ano: 2025
            genero: História, Guerra, Thriller
            fonte: mega://1?audio=dub | dub
            @fim
            @filme
            titulo: Sem Genero Declarado
            fonte: mega://2?audio=dub | dub
            @fim
            @serie
            titulo: Serie Misteriosa
            genero: Drama, Mistério
            ep: 1x1 | mega://3?audio=dub | dub
            @fim
            @serie
            titulo: Serie Sem Genero
            ep: 1x1 | mega://4?audio=dub | dub
            @fim
            @canal
            nome: Canal Filmes e Series
            categoria: Filmes, Séries
            fonte: https://exemplo.com/live.m3u8
            @fim
            """.trimIndent(),
        )
        val porNome = entries.associateBy { it.name }
        // Prioridade, não a combinação: nada de categoria "História, Guerra, Thriller".
        assertEquals("Guerra", porNome["A Agente Polonesa"]?.groupTitle)
        assertEquals("Mistério", porNome["Serie Misteriosa S01E01"]?.groupTitle)
        // Sem gênero: pasta única, nunca categoria derivada de letra/título/ano.
        assertEquals(Night1Genero.SEM_CATEGORIA, porNome["Sem Genero Declarado"]?.groupTitle)
        assertEquals(Night1Genero.SEM_CATEGORIA, porNome["Serie Sem Genero S01E01"]?.groupTitle)
        // Categoria de canal é nome de pasta: vírgula não separa.
        assertEquals("Filmes, Séries", porNome["Canal Filmes e Series"]?.groupTitle)
    }

    @Test
    fun `sinopse declarada vai pro plot de filme e serie`() {
        val entries = parse(
            """
            @filme
            titulo: Pateta 2: Radicalmente Pateta
            ano: 2000
            sinopse: Max vai para a faculdade e Pateta decide voltar a estudar.
            fonte: https://exemplo.com/m3u8/1/master.txt | 720p
            @fim
            @serie
            titulo: Serie Exemplo
            descricao: Uma serie de exemplo.
            ep: 1x1 | mega://123?audio=dub
            @fim
            @filme
            titulo: Sem Sinopse
            fonte: https://exemplo.com/f.mp4
            @fim
            """.trimIndent(),
        )
        assertEquals(
            "Max vai para a faculdade e Pateta decide voltar a estudar.",
            entries.first { it.name.startsWith("Pateta 2") }.plot,
        )
        assertEquals("Uma serie de exemplo.", entries.first { it.isSeries }.plot)
        assertNull(entries.first { it.name == "Sem Sinopse" }.plot)
    }

    @Test
    fun `colecao repetivel vai pras collections sem mexer no genero`() {
        val entries = parse(
            """
            @filme
            titulo: 007 Contra Goldfinger
            ano: 1964
            genero: Ação
            colecao: 007
            colecao: Universo Bond
            colecao: 007
            fonte: mega://1?audio=dub
            fonte: mega://2?audio=leg
            @fim
            @serie
            titulo: Serie Universo
            colecao: Universo Marvel
            ep: 1x1 | mega://3?audio=dub
            @fim
            @filme
            titulo: Sem Colecao
            fonte: https://exemplo.com/f.mp4
            @fim
            """.trimIndent(),
        )
        val goldfinger = entries.filter { it.name.startsWith("007") }
        assertEquals(2, goldfinger.size)
        goldfinger.forEach {
            assertEquals(listOf("007", "Universo Bond"), it.collections)
            assertEquals("Ação", it.groupTitle)
        }
        assertEquals(listOf("Universo Marvel"), entries.first { it.isSeries }.collections)
        assertEquals(emptyList<String>(), entries.first { it.name == "Sem Colecao" }.collections)
    }
}
