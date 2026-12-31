package tv.own.owntv.core.resolvers.receita

import java.io.File
import java.nio.file.Files
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import tv.own.owntv.core.parser.Night1Parser

/**
 * Resolvedores baixáveis no Night TV (fase 3): as 21 receitas embutidas
 * parseiam, o índice baixa só o mudado com hash conferido, o piso
 * embutido segura, motorMinimo barra, restaurar volta ao piso e
 * endereço vazio não toca na rede. Rede falsa e contada.
 */
class ResolvedoresBaixaveisTest {

    private fun receitaJson(
        astro: String = "Capela",
        esquema: String = "teste",
        versao: Int = 2,
        motorMinimo: Int? = null,
    ): String {
        val motor = motorMinimo?.let { ", \"motorMinimo\": $it" } ?: ""
        return """
        {
          "astro": "$astro",
          "esquema": "$esquema",
          "versao": $versao$motor,
          "idRegex": "^[0-9]+$",
          "dominios": ["exemplo.invalid"],
          "pedido": {"modelo": "https://exemplo.invalid/{id}.json"},
          "extracao": {"tipo": "regex", "padrao": "(https://[^\\\"]+)"},
          "cacheSegundos": 0
        }
        """.trimIndent()
    }

    private fun indice(vararg fontes: Triple<String, String, String>): String = buildString {
        appendLine("formato: resolvedores1")
        appendLine("versao: 2026-12-31")
        appendLine("chave-futura: ignorada")
        for ((astro, esquemaVersao, json) in fontes) {
            val (esquema, versaoFonte) = esquemaVersao.split(":")
            appendLine(
                "fonte: $astro | esquema=$esquema | versao=$versaoFonte | " +
                    "arquivo=$esquema.json | " +
                    "sha256=${sha256Hex(json.toByteArray(Charsets.UTF_8))}",
            )
        }
    }

    private class RedeFalsa {
        val arquivos = mutableMapOf<String, ByteArray>()
        val pedidos = mutableListOf<String>()
        fun baixar(endereco: String): ByteArray {
            pedidos += endereco
            return arquivos[endereco] ?: throw java.io.IOException("HTTP 404")
        }
        fun publicar(base: String, indiceTexto: String, vararg receitas: Pair<String, String>) {
            arquivos[base + "indice.txt"] = indiceTexto.toByteArray(Charsets.UTF_8)
            for ((nome, json) in receitas) {
                arquivos[base + nome] = json.toByteArray(Charsets.UTF_8)
            }
        }
    }

    private fun pastaTemp(): File =
        Files.createTempDirectory("resolvedores-teste").toFile()

    private fun embutida(versao: Int = 1): Map<String, Receita> =
        mapOf("teste" to Receita.parse(receitaJson(versao = versao)))

    @Test
    fun `as 21 receitas embutidas parseiam com esquema unico`() {
        val candidatas = listOf(
            File("src/main/assets/receitas"),
            File("core/src/main/assets/receitas"),
        )
        val pasta = candidatas.firstOrNull { it.isDirectory }
            ?: error("pasta de receitas não achada de ${File(".").absolutePath}")
        val arquivos = pasta.listFiles { f -> f.extension == "json" }
            .orEmpty().sortedBy { it.name }
        assertEquals(21, arquivos.size)
        val receitas = arquivos.map { Receita.parse(it.readText()) }
        assertEquals(21, receitas.map { it.esquema }.distinct().size)
        assertTrue(receitas.all { it.dominios.isNotEmpty() })
        assertTrue(receitas.all { it.motorMinimo <= Receita.VERSAO_MOTOR })
        val tetos = receitas.associate { it.astro to it.tetoResolucaoMs }
        assertEquals(90_000, tetos["Canopus"])
        assertEquals(45_000, tetos["Capela"])
        assertEquals(45_000, tetos["Castor"])
        assertEquals(45_000, tetos["Régulo"])
    }

    @Test
    fun `parser do indice e linha resolvedores da lista`() {
        val json = receitaJson()
        val indice = parseIndiceResolvedores(indice(Triple("Capela", "teste:2", json)))
        assertEquals(1, indice.fontes.size)
        assertEquals("teste", indice.fontes[0].esquema)
        assertEquals(2, indice.fontes[0].versao)

        val daLista = Night1Parser.parseIndice(
            "formato: night1\nversao: 1\nresolvedores: https://exemplo.invalid/r\n",
        )
        assertEquals("https://exemplo.invalid/r", daLista.resolvedores)
        val semLinha = Night1Parser.parseIndice("formato: night1\nversao: 1\n")
        assertNull(semLinha.resolvedores)

        // Linha da lista sobrescreve o padrão; relativa resolve na base.
        assertEquals(
            "https://exemplo.invalid/r/indice.txt",
            resolverEnderecoResolvedores("r", "https://exemplo.invalid/lista/", "https://padrao.invalid"),
        )
        assertEquals(
            "https://padrao.invalid/indice.txt",
            resolverEnderecoResolvedores(null, "https://exemplo.invalid/lista/", "https://padrao.invalid"),
        )
        assertNull(resolverEnderecoResolvedores(null, "https://exemplo.invalid/", ""))
    }

    @Test
    fun `endereco vazio nao toca na rede e piso vale`() {
        val rede = RedeFalsa()
        val armazem = ArmazemResolvedores(pastaTemp(), baixar = rede::baixar)
        val resultado = armazem.atualizar("padrao", "")
        assertTrue(resultado.semEndereco)
        assertTrue(rede.pedidos.isEmpty())
        assertEquals(1, armazem.mesclar(embutida())["teste"]?.versao)
    }

    @Test
    fun `baixa so o mudado, hash errado nao entra, restaurar volta ao piso`() {
        val rede = RedeFalsa()
        val base = "https://exemplo.invalid/r/"
        val v2 = receitaJson(versao = 2)
        rede.publicar(base, indice(Triple("Capela", "teste:2", v2)), "teste.json" to v2)
        val armazem = ArmazemResolvedores(pastaTemp(), baixar = rede::baixar)

        val primeira = armazem.atualizar("padrao", base)
        assertEquals(listOf("Capela"), primeira.atualizadas)
        assertEquals(2, armazem.mesclar(embutida())["teste"]?.versao)

        // Segunda conferência: índice de novo, receita não baixa outra vez.
        rede.pedidos.clear()
        val segunda = armazem.atualizar("padrao", base)
        assertEquals(1, segunda.jaAtualizadas)
        assertEquals(listOf(base + "indice.txt"), rede.pedidos)

        // Hash que não confere: mantém a atual e avisa.
        val v3 = receitaJson(versao = 3)
        rede.publicar(base, indice(Triple("Capela", "teste:3", v3)), "teste.json" to v2)
        val terceira = armazem.atualizar("padrao", base)
        assertTrue(terceira.atualizadas.isEmpty())
        assertTrue(terceira.avisos.isNotEmpty())
        assertEquals(2, armazem.mesclar(embutida())["teste"]?.versao)

        // Restaurar: volta ao piso embutido.
        assertEquals(1, armazem.restaurar(embutida())["teste"]?.versao)
    }

    @Test
    fun `receita que exige motor mais novo nao entra`() {
        val rede = RedeFalsa()
        val base = "https://exemplo.invalid/r/"
        val futura = receitaJson(versao = 2, motorMinimo = Receita.VERSAO_MOTOR + 1)
        rede.publicar(base, indice(Triple("Capela", "teste:2", futura)), "teste.json" to futura)
        val armazem = ArmazemResolvedores(pastaTemp(), baixar = rede::baixar)
        val resultado = armazem.atualizar("padrao", base)
        assertTrue(resultado.atualizadas.isEmpty())
        assertTrue(resultado.avisos.single().contains("atualize o aplicativo"))
        assertEquals(1, armazem.mesclar(embutida())["teste"]?.versao)
    }

    @Test
    fun `esquema novo baixa na hora pelo endereco conhecido`() {
        val rede = RedeFalsa()
        val base = "https://exemplo.invalid/r/"
        val nova = receitaJson(astro = "Nova", esquema = "nova", versao = 1)
        rede.publicar(base, indice(Triple("Nova", "nova:1", nova)), "nova.json" to nova)
        val armazem = ArmazemResolvedores(pastaTemp(), baixar = rede::baixar)
        armazem.registrarEndereco("padrao", base + "indice.txt")
        val mapa = armazem.garantirReceita("nova", embutida())
        assertEquals("Nova", mapa["nova"]?.astro)
        assertFalse(armazem.garantirReceita("inexistente", embutida()).containsKey("inexistente"))
    }

    @Test
    fun `enderecos conhecidos vem do cache sem reler o meta`() {
        val pasta = pastaTemp()
        val armazem = ArmazemResolvedores(pasta, baixar = { throw java.io.IOException("sem rede") })
        assertTrue(armazem.enderecosConhecidos().isEmpty())
        armazem.registrarEndereco("padrao", "https://exemplo.invalid/r/indice.txt")
        assertEquals(
            "https://exemplo.invalid/r/indice.txt",
            armazem.enderecosConhecidos()["padrao"],
        )
        // Meta apagado depois do registro: o cache em memória segura,
        // que é o que o caminho de play lê sem tocar no disco.
        File(pasta, "meta.json").delete()
        assertEquals(
            "https://exemplo.invalid/r/indice.txt",
            armazem.enderecosConhecidos()["padrao"],
        )
    }
}
