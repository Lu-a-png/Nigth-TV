package tv.own.owntv.core.parser

import org.junit.Assert.assertEquals
import org.junit.Test

/**
 * A categoria única do filme/série Night1: o gênero mais específico declarado,
 * na prioridade do dono da lista — nunca a combinação inteira (uma pasta por
 * combinação, quase sempre com 1 título) e nunca gênero inventado.
 */
class Night1GeneroTest {

    @Test
    fun `combinacao real da lista publicada vira um genero so`() {
        // Amostras de night1-mega.pages.dev (2026-12-19).
        assertEquals("Guerra", Night1Genero.categoria("História, Guerra, Thriller"))
        assertEquals("Terror", Night1Genero.categoria("Terror, Thriller"))
        assertEquals("Suspense", Night1Genero.categoria("Ação, Thriller"))
        assertEquals("Crime", Night1Genero.categoria("Crime, Drama"))
        assertEquals("Mistério", Night1Genero.categoria("Drama, Mistério"))
        assertEquals("Mistério", Night1Genero.categoria("Crime, Mistério"))
    }

    @Test
    fun `animacao vence comedia porque e desenho`() {
        assertEquals("Animação", Night1Genero.categoria("Comédia, Animação"))
        assertEquals("Animação", Night1Genero.categoria("Animation, Comedy"))
        assertEquals("Animação", Night1Genero.categoria("animacao; familia"))
    }

    @Test
    fun `adulto no topo nunca vaza pra categoria comum`() {
        assertEquals("Adulto", Night1Genero.categoria("Drama, Adulto"))
        assertEquals("Adulto", Night1Genero.categoria("Erótico, Romance"))
        assertEquals("Adulto", Night1Genero.categoria("Comedy, XXX"))
        assertEquals("Adulto", Night1Genero.categoria("+18"))
    }

    @Test
    fun `sinonimos pt en e acento caixa normalizados`() {
        assertEquals("Ficção Científica", Night1Genero.categoria("Sci-Fi, Ação"))
        assertEquals("Ficção Científica", Night1Genero.categoria("ficcao cientifica"))
        assertEquals("Faroeste", Night1Genero.categoria("Western, Drama"))
        assertEquals("Suspense", Night1Genero.categoria("Thriller"))
        assertEquals("Crime", Night1Genero.categoria("Policial, Drama"))
        assertEquals("Documentário", Night1Genero.categoria("Documentary"))
    }

    @Test
    fun `genero unico usa ele mesmo e desconhecido nao e inventado`() {
        assertEquals("Família", Night1Genero.categoria("Família"))
        assertEquals("Novela", Night1Genero.categoria("Novela"))
        // Desconhecido acompanhado de conhecido perde; sozinho, fica o declarado.
        assertEquals("Drama", Night1Genero.categoria("Novela, Drama"))
        assertEquals("Novela", Night1Genero.categoria("Novela, Minissérie"))
    }

    @Test
    fun `sem genero cai na pasta unica`() {
        assertEquals(Night1Genero.SEM_CATEGORIA, Night1Genero.categoria(null))
        assertEquals(Night1Genero.SEM_CATEGORIA, Night1Genero.categoria(""))
        assertEquals(Night1Genero.SEM_CATEGORIA, Night1Genero.categoria(" , ; "))
    }

    @Test
    fun `prioridade completa na ordem do dono da lista`() {
        val ordem = listOf(
            "Adulto", "Terror", "Ficção Científica", "Fantasia", "Faroeste",
            "Guerra", "Animação", "Documentário", "Biografia", "História",
            "Musical", "Música", "Esporte", "Reality", "Game Show",
            "Talk Show", "Notícias", "Mistério", "Suspense", "Crime",
            "Romance", "Família", "Comédia", "Aventura", "Ação", "Drama",
        )
        // Declarados do menos pro mais prioritário: vence o último da string.
        assertEquals("Adulto", Night1Genero.categoria(ordem.reversed().joinToString(", ")))
        // Cada um vence todos os que vêm depois dele.
        ordem.forEachIndexed { i, genero ->
            val resto = ordem.drop(i + 1)
            if (resto.isNotEmpty()) {
                assertEquals(genero, Night1Genero.categoria((resto + genero).joinToString(", ")))
            }
        }
    }
}
